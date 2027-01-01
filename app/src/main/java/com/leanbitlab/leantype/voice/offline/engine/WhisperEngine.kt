// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.engine

import android.os.ParcelFileDescriptor
import android.util.Log
import com.leanbitlab.leantype.voice.IVoiceCallback
import com.leanbitlab.leantype.voice.VoiceConstants
import com.leanbitlab.leantype.voice.VoiceSessionConfig
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** Runs the installed model: Whisper, or TinyASR if the file is a model of that */
class WhisperEngine {

    private var contextPtr: Long = 0L
    /** what [contextPtr] belongs to */
    private var isTinyAsr = false
    private var loadedModelPath: String? = null
    /** Per session: a finishing old session must not clear the flags of the one that followed it. */
    private class SessionFlags(running: Boolean) {
        val running = AtomicBoolean(running)
        val cancelled = AtomicBoolean(false)
    }
    @Volatile private var current = SessionFlags(running = false)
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
            val tinyAsr = TinyAsrNative.isModel(modelFile)
            val ptr = if (tinyAsr) TinyAsrNative.init(modelFile.absolutePath, File(modelFile.parentFile, TinyAsrNative.VAD_FILE).absolutePath)
                else WhisperNative.init(modelFile.absolutePath)
            if (ptr != 0L) {
                contextPtr = ptr
                isTinyAsr = tinyAsr
                loadedModelPath = modelFile.absolutePath
                Log.i(TAG, "Model loaded successfully (${modelFile.name}, TinyASR: $tinyAsr)")
                true
            } else {
                Log.e(TAG, "Native init returned 0 for: ${modelFile.absolutePath}")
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
                if (isTinyAsr) TinyAsrNative.free(contextPtr) else WhisperNative.free(contextPtr)
            } catch (e: Exception) {
                Log.e(TAG, "Error freeing whisper context", e)
            } finally {
                contextPtr = 0L
                loadedModelPath = null
            }
        }
    }

    /** Returns at once: the model is loaded on the audio thread, and the pipe is read meanwhile so no speech is lost. */
    fun startSession(
        modelFile: File,
        audioInput: ParcelFileDescriptor,
        callback: IVoiceCallback,
        config: VoiceSessionConfig?
    ) {
        val flags = SessionFlags(running = true)
        current = flags
        var language = normalizeLanguageTag(config?.languageTag)
        val numThreads = if (config != null && config.cpuThreads > 0) {
            // not more threads than cores
            config.cpuThreads.coerceAtMost(maxOf(1, Runtime.getRuntime().availableProcessors()))
        } else {
            minOf(4, maxOf(1, Runtime.getRuntime().availableProcessors()))
        }
        val customPrompt = config?.customPrompt?.takeIf { it.isNotBlank() }

        // text while speaking, only with TinyASR: Whisper needs the whole recording
        val chunks = if (config?.mode == VoiceConstants.MODE_FAST) LinkedBlockingQueue<ByteArray>() else null

        var totalReadBytes = 0L
        // only the reader closes the pipe: closed elsewhere, its next read could hit the pipe of a later session
        val audio = FutureTask {
            val inputStream = FileInputStream(audioInput.fileDescriptor)
            try {
                Log.i(TAG, "Dispatching callback.onSessionStarted")
                callback.onSessionStarted()
                // trimmed in the same expression, so the read buffers can be freed before transcription
                trimLeadingAndTrailingSilence(toSamples(readAudio(inputStream, flags) { buffer, size ->
                    totalReadBytes += size
                    chunks?.add(buffer.copyOf(size))
                }))
            } finally {
                chunks?.add(END_OF_AUDIO)
                try { inputStream.close() } catch (_: Exception) {}
                try { audioInput.close() } catch (_: Exception) {}
            }
        }
        Thread(audio, "WhisperReadThread").apply { isDaemon = true }.start()

        audioExecutor.execute {
            try {
                if (flags.cancelled.get()) return@execute
                if (!loadModel(modelFile)) {
                    if (!flags.cancelled.get()) {
                        callback.onError(VoiceConstants.VOICE_ERROR_MODEL_INVALID, "Failed to initialize the voice model")
                    }
                    return@execute
                }
                if (flags.cancelled.get()) return@execute
                if (isTinyAsr) {
                    val available = TinyAsrNative.languagesOf(contextPtr)
                    val match = TinyAsrNative.matchLanguage(config?.languageTag, available)
                    if (match == null) {
                        callback.onError(VoiceConstants.VOICE_ERROR_MODEL_INVALID, unsupportedLanguageMessage(available))
                        return@execute
                    }
                    language = match
                    if (chunks != null) {
                        val text = TinyAsrNative.recognizeLive(
                            contextPtr, language, numThreads, customPrompt, { nextSamples(chunks, flags) }
                        ) { if (!flags.cancelled.get()) callback.onPartial(it) }
                        audio.get() // throws if reading failed
                        if (!flags.cancelled.get()) callback.onFinal(text)
                        return@execute
                    }
                }
                val utterance = audio.get()

                // Process full speech utterance on EOF
                Log.i(TAG, "Processing utterance on EOF (samples=${utterance.size}, isCancelled=${flags.cancelled.get()})")
                if (!flags.cancelled.get() && totalReadBytes > 0) {
                    Log.i(TAG, "EOF flush: transcribing ${utterance.size} samples (%.2f sec)".format(utterance.size / 16000.0))
                    val text = transcribeAndEmit(flags, utterance, language, numThreads, customPrompt, callback)
                    Log.i(TAG, "EOF result: ${text.length} chars")
                } else if (!flags.cancelled.get()) {
                    Log.i(TAG, "EOF with empty buffer, emitting empty final")
                    try {
                        callback.onFinal("")
                    } catch (e: Exception) {
                        Log.w(TAG, "Remote exception during empty onFinal", e)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Whisper audio loop error", e)
                if (!flags.cancelled.get()) {
                    try {
                        callback.onError(VoiceConstants.VOICE_ERROR_AUDIO_START_FAILED, e.message ?: "Audio processing error")
                    } catch (_: Exception) {}
                }
            } finally {
                flags.running.set(false)
                if (!flags.cancelled.get()) {
                    try {
                        Log.i(TAG, "Emitting onSessionEnded")
                        callback.onSessionEnded()
                    } catch (e: Exception) {
                        Log.w(TAG, "Remote exception during onSessionEnded", e)
                    }
                }
                Log.i(TAG, "Whisper session finished. Total read: $totalReadBytes bytes (cancelled=${flags.cancelled.get()})")
            }
        }
    }

    /** Drains the host pipe until it closes or the session stops. Raw bytes: boxed samples need far more memory. */
    private fun readAudio(input: FileInputStream, flags: SessionFlags, onRead: (ByteArray, Int) -> Unit): ByteArray {
        val audio = ByteArrayOutputStream()
        val byteBuffer = ByteArray(FRAME_SIZE_BYTES)
        while (flags.running.get()) {
            val bytesRead = input.read(byteBuffer)
            if (bytesRead <= 0) {
                Log.i(TAG, "EOF reached on audio input stream ($bytesRead)")
                break
            }
            onRead(byteBuffer, bytesRead)
            // bounded, so an endless stream can't use up the memory
            audio.write(byteBuffer, 0, minOf(bytesRead, MAX_BUFFERED_BYTES - audio.size()))
        }
        return audio.toByteArray()
    }

    /** Waits for audio and returns all there is, so recognition catches up after a slow step. Null at the end or if cancelled. */
    private fun nextSamples(chunks: LinkedBlockingQueue<ByteArray>, flags: SessionFlags): FloatArray? {
        var first: ByteArray?
        do {
            if (flags.cancelled.get()) return null
            first = chunks.poll(200, TimeUnit.MILLISECONDS)
        } while (first == null)
        val bytes = ByteArrayOutputStream()
        var chunk: ByteArray? = first
        while (chunk != null && chunk !== END_OF_AUDIO) {
            bytes.write(chunk)
            // a read can end in the middle of a sample
            chunk = if (bytes.size() % 2 == 0) chunks.poll() else chunks.take()
        }
        if (chunk === END_OF_AUDIO) {
            if (bytes.size() == 0) return null
            chunks.add(END_OF_AUDIO) // for the next call
        }
        val samples = toSamples(bytes.toByteArray())
        return FloatArray(samples.size) { samples[it] / 32768.0f }
    }

    private fun transcribeAndEmit(
        flags: SessionFlags,
        pcm: ShortArray,
        language: String,
        threads: Int,
        prompt: String?,
        callback: IVoiceCallback
    ): String {
        if (flags.cancelled.get() || contextPtr == 0L) return ""

        if (pcm.isEmpty()) {
            Log.w(TAG, "Peak RMS gate triggered! Audio discarded as silence after trimming")
            if (!flags.cancelled.get()) {
                try { callback.onFinal("") } catch (_: Exception) {}
            }
            return ""
        }

        val floatPcm = FloatArray(pcm.size) { pcm[it] / 32768.0f }
        return try {
            val rawText = if (isTinyAsr) {
                TinyAsrNative.recognize(contextPtr, floatPcm, language, threads, prompt)
            } else {
                val frames = AudioWindow.framesFor(pcm.size, SAMPLE_RATE, language)
                AudioWindow.recognize(frames, flags.cancelled::get) {
                    Log.i(TAG, "Transcribing with a window of $it frames (0: full)")
                    WhisperNative.transcribe(contextPtr, floatPcm, language, threads, prompt, it)
                }
            }
            Log.i(TAG, "JNI transcribe returned ${rawText.length} chars")
            val finalText = rawText.trim()
            if (!flags.cancelled.get()) {
                Log.i(TAG, "Emitting onFinal: ${finalText.length} chars")
                callback.onFinal(finalText)
            }
            finalText
        } catch (e: Exception) {
            Log.e(TAG, "Whisper transcription failed", e)
            ""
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

    fun cancelSession() {
        current.cancelled.set(true)
        current.running.set(false)
        if (WhisperNative.isNativeLoaded()) {
            WhisperNative.abortTranscribe()
            TinyAsrNative.abortTranscribe()
        }
    }

    companion object {
        private const val TAG = "WhisperEngine"
        private const val SAMPLE_RATE = 16000
        private val END_OF_AUDIO = ByteArray(0)
        private const val FRAME_SIZE_BYTES = 960 // 30ms @ 16kHz 16-bit mono
        private const val SILENCE_RMS = 0.001f // Sensitive peak threshold to reliably detect short words
        /** 30 minutes of 16-bit audio (about 58 MB), the keyboard's longest fixed setting; more is not buffered */
        internal const val MAX_BUFFERED_BYTES = SAMPLE_RATE * 2 * 60 * 30

        /** Shown by the keyboard as it is */
        internal fun unsupportedLanguageMessage(available: List<String>): String {
            val names = available.map { Locale.forLanguageTag(it.replace('_', '-')).getDisplayLanguage(Locale.ENGLISH) }.distinct().joinToString()
            return "This voice model only knows $names. Choose one of them as the voice language, or another model."
        }

        // g_lang in whisper.cpp
        private val WHISPER_LANGUAGES = ("en zh de es ru ko fr ja pt tr pl ca nl ar sv it id hi fi vi he uk el ms cs ro " +
            "da hu ta no th ur hr bg lt la mi ml cy sk te fa lv bn sr az sl kn et mk br eu is hy ne mn bs kk sq sw gl mr " +
            "pa si km sn yo so af oc ka be tg sd gu am yi lo uz fo ht ps tk nn mt sa lb my bo tl mg as tt haw ln ha ba " +
            "jw su yue").split(' ').toSet()
        private val LANGUAGE_ALIASES =
            mapOf("nb" to "no", "fil" to "tl", "jv" to "jw", "iw" to "he", "in" to "id", "ji" to "yi")

        /** The Whisper code for a language tag, "auto" (detect it) if Whisper does not know the language */
        internal fun normalizeLanguageTag(tag: String?): String {
            val code = tag.orEmpty().trim().lowercase().substringBefore('-').trim()
            return (LANGUAGE_ALIASES[code] ?: code).takeIf { it in WHISPER_LANGUAGES } ?: "auto"
        }

        /** 16-bit little endian PCM to samples; a trailing half sample is dropped */
        internal fun toSamples(bytes: ByteArray): ShortArray {
            val samples = ShortArray(bytes.size / 2)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            return samples
        }
    }
}
