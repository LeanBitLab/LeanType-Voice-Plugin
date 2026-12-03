// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.engine

import android.os.ParcelFileDescriptor
import android.util.Log
import com.leanbitlab.leantype.voice.IVoiceCallback
import com.leanbitlab.leantype.voice.VoiceConstants
import com.leanbitlab.leantype.voice.VoiceSessionConfig
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class WhisperEngine {

    private var contextPtr: Long = 0L
    private var loadedModelPath: String? = null
    /** Each session has its own flags: a new session must not undo the cancel of an earlier one */
    private class Session {
        val running = AtomicBoolean(true)
        val cancelled = AtomicBoolean(false)
    }
    @Volatile private var currentSession: Session? = null
    /** The session whose audio whisper.cpp is computing right now */
    @Volatile private var transcribingSession: Session? = null
    /** Marking a session as transcribing and aborting it happen under this lock, so a late abort can't hit the next one */
    private val abortLock = Any()
    private val audioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WhisperAudioThread").apply { isDaemon = true }
    }

    fun isModelLoaded(): Boolean = contextPtr != 0L

    fun loadModel(modelFile: File): Boolean {
        if (!WhisperNative.isNativeLoaded()) {
            Log.e(TAG, "Native whisper library is not loaded")
            return false
        }
        if (!modelFile.exists() || !modelFile.isFile) {
            Log.e(TAG, "Model file does not exist: ${modelFile.absolutePath}")
            return false
        }

        if (contextPtr != 0L && loadedModelPath == modelFile.absolutePath) {
            return true
        }

        releaseContextSync()

        return try {
            val ptr = WhisperNative.init(modelFile.absolutePath)
            if (ptr != 0L) {
                contextPtr = ptr
                loadedModelPath = modelFile.absolutePath
                Log.i(TAG, "Whisper model loaded successfully: ${modelFile.name}")
                true
            } else {
                Log.e(TAG, "WhisperNative.init returned 0 for: ${modelFile.absolutePath}")
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception loading Whisper model", e)
            false
        }
    }

    fun releaseContext() {
        audioExecutor.execute {
            releaseContextSync()
        }
    }

    private fun releaseContextSync() {
        if (contextPtr != 0L) {
            try {
                Log.i(TAG, "Releasing whisper context: $contextPtr")
                WhisperNative.free(contextPtr)
            } catch (e: Exception) {
                Log.e(TAG, "Error freeing whisper context", e)
            } finally {
                contextPtr = 0L
                loadedModelPath = null
            }
        }
    }

    fun transcribeSync(samples: List<Short>, language: String?): String {
        if (contextPtr == 0L || samples.isEmpty()) return ""
        val rawPcm = ShortArray(samples.size) { samples[it] }
        val pcm = trimLeadingAndTrailingSilence(rawPcm)
        if (pcm.isEmpty()) {
            Log.d(TAG, "transcribeSync: Audio discarded as silence after trimming")
            return ""
        }

        val floatPcm = FloatArray(pcm.size) { pcm[it] / 32768.0f }
        val numThreads = minOf(4, maxOf(1, Runtime.getRuntime().availableProcessors()))
        val lang = normalizeLanguageTag(language)
        WhisperNative.resetAbort()
        return try {
            val raw = WhisperNative.transcribe(contextPtr, floatPcm, lang, numThreads)
            raw.trim()
        } catch (e: Exception) {
            Log.e(TAG, "transcribeSync failed", e)
            ""
        }
    }

    fun startSession(
        audioInput: ParcelFileDescriptor,
        callback: IVoiceCallback,
        config: VoiceSessionConfig?
    ) {
        if (contextPtr == 0L) {
            try { audioInput.close() } catch (_: Exception) {}
            callback.onError(VoiceConstants.VOICE_ERROR_MODEL_MISSING, "Whisper model not loaded")
            return
        }

        val session = Session()
        currentSession = session
        val language = normalizeLanguageTag(config?.languageTag)
        val numThreads = if (config != null && config.cpuThreads > 0) {
            // not more threads than cores
            config.cpuThreads.coerceAtMost(maxOf(1, Runtime.getRuntime().availableProcessors()))
        } else {
            minOf(4, maxOf(1, Runtime.getRuntime().availableProcessors()))
        }
        val customPrompt = config?.customPrompt?.takeIf { it.isNotBlank() }

        audioExecutor.execute {
            var inputStream: FileInputStream? = null
            val utteranceBuffer = ArrayList<Short>()
            var totalReadBytes = 0L

            try {
                Log.i(TAG, "Dispatching callback.onSessionStarted")
                callback.onSessionStarted()
                inputStream = FileInputStream(audioInput.fileDescriptor)
                val byteBuffer = ByteArray(FRAME_SIZE_BYTES)
                val shortBuffer = ShortArray(FRAME_SIZE_BYTES / 2)

                // Continuous non-blocking read loop: drains entire audio stream from host pipe
                while (session.running.get()) {
                    val bytesRead = inputStream.read(byteBuffer)
                    if (bytesRead <= 0) {
                        Log.i(TAG, "EOF reached on audio input stream ($bytesRead). Total read bytes: $totalReadBytes")
                        break
                    }

                    totalReadBytes += bytesRead
                    ByteBuffer.wrap(byteBuffer, 0, bytesRead)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .get(shortBuffer, 0, bytesRead / 2)

                    // bounded, so an endless stream can't use up the memory
                    val room = MAX_BUFFERED_SAMPLES - utteranceBuffer.size
                    for (i in 0 until minOf(bytesRead / 2, room)) {
                        utteranceBuffer.add(shortBuffer[i])
                    }
                }

                // Process full speech utterance on EOF
                Log.i(TAG, "Processing utterance on EOF (samples=${utteranceBuffer.size}, isCancelled=${session.cancelled.get()})")
                if (!session.cancelled.get() && utteranceBuffer.isNotEmpty()) {
                    Log.i(TAG, "EOF flush: transcribing ${utteranceBuffer.size} samples (%.2f sec)".format(utteranceBuffer.size / 16000.0))
                    val text = transcribeAndEmit(session, utteranceBuffer, language, numThreads, customPrompt, callback)
                    Log.i(TAG, "EOF result: ${text.length} chars")
                    utteranceBuffer.clear()
                } else if (!session.cancelled.get()) {
                    Log.i(TAG, "EOF with empty buffer, emitting empty final")
                    try {
                        callback.onFinal("")
                    } catch (e: Exception) {
                        Log.w(TAG, "Remote exception during empty onFinal", e)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Whisper audio loop error", e)
                if (!session.cancelled.get()) {
                    try {
                        callback.onError(VoiceConstants.VOICE_ERROR_AUDIO_START_FAILED, e.message ?: "Audio processing error")
                    } catch (_: Exception) {}
                }
            } finally {
                session.running.set(false)
                if (!session.cancelled.get()) {
                    try {
                        Log.i(TAG, "Emitting onSessionEnded")
                        callback.onSessionEnded()
                    } catch (e: Exception) {
                        Log.w(TAG, "Remote exception during onSessionEnded", e)
                    }
                }
                try { inputStream?.close() } catch (_: Exception) {}
                try { audioInput.close() } catch (_: Exception) {}
                Log.i(TAG, "Whisper session finished. Total read: $totalReadBytes bytes (cancelled=${session.cancelled.get()})")
            }
        }
    }

    private fun transcribeAndEmit(
        session: Session,
        samples: List<Short>,
        language: String?,
        threads: Int,
        prompt: String?,
        callback: IVoiceCallback
    ): String {
        if (session.cancelled.get() || contextPtr == 0L || samples.isEmpty()) return ""

        val rawPcm = ShortArray(samples.size) { samples[it] }
        val pcm = trimLeadingAndTrailingSilence(rawPcm)

        if (pcm.isEmpty()) {
            Log.w(TAG, "Peak RMS gate triggered! Audio discarded as silence after trimming")
            if (!session.cancelled.get()) {
                try { callback.onFinal("") } catch (_: Exception) {}
            }
            return ""
        }

        val floatPcm = FloatArray(pcm.size) { pcm[it] / 32768.0f }
        // reset first, then mark the session, then check: a cancel in between is never lost
        synchronized(abortLock) {
            WhisperNative.resetAbort()
            transcribingSession = session
        }
        if (session.cancelled.get()) {
            synchronized(abortLock) { transcribingSession = null }
            return ""
        }
        return try {
            val rawText = WhisperNative.transcribe(contextPtr, floatPcm, language, threads, prompt)
            Log.i(TAG, "JNI transcribe returned ${rawText.length} chars")
            val finalText = rawText.trim()
            if (!session.cancelled.get()) {
                Log.i(TAG, "Emitting onFinal: ${finalText.length} chars")
                callback.onFinal(finalText)
            }
            finalText
        } catch (e: Exception) {
            Log.e(TAG, "Whisper transcription failed", e)
            ""
        } finally {
            synchronized(abortLock) { transcribingSession = null }
        }
    }

    internal fun trimLeadingAndTrailingSilence(pcm: ShortArray, sampleRate: Int = SAMPLE_RATE): ShortArray {
        if (pcm.isEmpty()) return pcm
        val windowSize = (sampleRate * 0.03).toInt() // 30ms = 480 samples at 16kHz
        if (pcm.size <= windowSize * 2) return pcm

        val peakRms = calculatePeakWindowRms(pcm, windowSize)
        if (peakRms < SILENCE_RMS) {
            Log.w(TAG, "Utterance peak RMS ($peakRms) below silence threshold ($SILENCE_RMS)")
            return ShortArray(0)
        }

        // Sensitive speech threshold adaptively scaled to peak RMS, bounded between 0.003 and 0.010
        val speechThreshold = maxOf(0.003, minOf(0.010, peakRms * 0.12))
        var firstSpeechSample = -1
        var lastSpeechSample = -1

        var i = 0
        while (i < pcm.size) {
            val end = minOf(i + windowSize, pcm.size)
            val count = end - i
            var sumSq = 0.0
            for (j in i until end) {
                val norm = pcm[j] / 32768.0
                sumSq += norm * norm
            }
            val frameRms = sqrt(sumSq / count)
            if (frameRms >= speechThreshold) {
                if (firstSpeechSample == -1) {
                    firstSpeechSample = i
                }
                lastSpeechSample = end
            }
            i += windowSize
        }

        if (firstSpeechSample == -1 || lastSpeechSample == -1) {
            return pcm
        }

        // 300ms safety padding on both ends ensures quiet consonants and vocal onsets/tails are preserved
        val paddingSamples = (sampleRate * 0.30).toInt()
        val start = maxOf(0, firstSpeechSample - paddingSamples)
        val end = minOf(pcm.size, lastSpeechSample + paddingSamples)

        Log.i(TAG, "trimSilence: trimmed from ${pcm.size} samples (%.2fs) to ${end - start} samples (%.2fs)"
            .format(pcm.size.toDouble() / sampleRate, (end - start).toDouble() / sampleRate))

        return pcm.copyOfRange(start, end)
    }

    private fun calculatePeakWindowRms(pcm: ShortArray, windowSize: Int = 1600): Double {
        if (pcm.isEmpty()) return 0.0
        var maxRms = 0.0
        var i = 0
        while (i < pcm.size) {
            val end = minOf(i + windowSize, pcm.size)
            val count = end - i
            var sumSq = 0.0
            for (j in i until end) {
                val norm = pcm[j] / 32768.0
                sumSq += norm * norm
            }
            val windowRms = sqrt(sumSq / count)
            if (windowRms > maxRms) {
                maxRms = windowRms
            }
            i += windowSize
        }
        return maxRms
    }

    /**
     * Cancels the current session. A recognition already running for it stops after the current encoder
     * pass or decoding step (whisper.cpp checks the abort flag there).
     */
    fun cancelSession() {
        val session = currentSession ?: return
        session.cancelled.set(true)
        session.running.set(false)
        synchronized(abortLock) {
            if (transcribingSession === session) WhisperNative.abort()
        }
    }

    private fun normalizeLanguageTag(tag: String?): String? {
        if (tag.isNullOrBlank()) return "auto"
        val trimmed = tag.trim().lowercase()
        if (trimmed == "auto") return "auto"
        val code = trimmed.substringBefore('-').trim()
        return if (code.length == 2 || code.length == 3) code else "auto"
    }

    companion object {
        private const val TAG = "WhisperEngine"
        private const val SAMPLE_RATE = 16000
        private const val FRAME_SIZE_BYTES = 960 // 30ms @ 16kHz 16-bit mono
        private const val SILENCE_RMS = 0.001f // Sensitive peak threshold to reliably detect short words
        /**
         * 10 minutes of audio, the keyboard's longest fixed setting; more is not buffered. The buffer holds boxed
         * samples (about 20 bytes each), so this is already about 200 MB
         */
        private const val MAX_BUFFERED_SAMPLES = SAMPLE_RATE * 60 * 10
    }
}
