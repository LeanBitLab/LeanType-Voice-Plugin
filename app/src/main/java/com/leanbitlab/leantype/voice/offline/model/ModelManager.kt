// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.model

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import com.leanbitlab.leantype.voice.ModelImportRequest
import com.leanbitlab.leantype.voice.ModelState
import com.leanbitlab.leantype.voice.VoiceConstants
import com.leanbitlab.leantype.voice.offline.engine.WhisperNative
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class ModelManager(
    private val context: Context,
    private val onPreDeleteModel: ((engineType: String) -> Unit)? = null
) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    fun getModelState(engineType: String): ModelState {
        if (!isKnownEngine(engineType)) return ModelState(engineType, ModelState.STATE_MISSING, "Unsupported engine")

        // read before the pending count, which goes up first: a new number never comes with an old state
        val imports = importCount.get()
        val targetFile = File(modelsDir, engineType)
        val (state, message) = when {
            pendingImports.get() > 0 -> ModelState.STATE_LOADING to "Importing model"
            lastImportFailed -> ModelState.STATE_ERROR to "Model import failed"
            !targetFile.exists() -> ModelState.STATE_MISSING to "Model not imported"
            isWhisperHeaderValid(targetFile) -> ModelState.STATE_READY to "Model loaded"
            else -> ModelState.STATE_ERROR to "Not a valid Whisper ASR model"
        }
        // the keyboard reads the number to tell the result of its import from the state before it
        return ModelState(engineType, state, "$message, imports=$imports")
    }

    /** Imports in the background, [getModelState] tells the result */
    fun queueImport(request: ModelImportRequest) {
        pendingImports.incrementAndGet()
        lastImportFailed = false
        importCount.incrementAndGet()
        modelExecutor.execute {
            var imported = false
            try {
                imported = importModelSafely(request)
            } catch (e: Exception) {
                Log.e(TAG, "Background import failed", e)
            } finally {
                lastImportFailed = !imported
                pendingImports.decrementAndGet()
            }
        }
    }

    /** Removes what imports left behind when the process was killed; queued, so never the file of a running one */
    fun queueStaleImportCleanup() {
        modelExecutor.execute { deleteStaleImports(modelsDir) }
    }

    fun isModelReady(engineType: String): Boolean {
        if (!isKnownEngine(engineType)) return false
        val targetFile = File(modelsDir, engineType)
        if (!targetFile.exists()) return false

        return if (engineType == VoiceConstants.ENGINE_WHISPER) {
            isWhisperHeaderValid(targetFile)
        } else {
            false
        }
    }

    fun getModelDir(engineType: String): File {
        return File(modelsDir, engineType)
    }

    fun importModelSafely(request: ModelImportRequest): Boolean {
        val targetEngine = request.engineType
        if (targetEngine != VoiceConstants.ENGINE_WHISPER) {
            Log.e(TAG, "Unsupported engine type for import: $targetEngine")
            return false
        }

        val tmpFile = File(modelsDir, "${targetEngine}_${System.currentTimeMillis()}.tmp")

        try {
            Log.i(TAG, "Starting Whisper model import, size: ${request.sizeBytes} bytes")
            ParcelFileDescriptor.AutoCloseInputStream(request.file).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                }
            }

            val sha256 = request.sha256
            if (sha256 != null && !verifySha256(tmpFile, sha256)) {
                Log.e(TAG, "SHA256 verification failed for $targetEngine")
                tmpFile.delete()
                return false
            }

            // frees the memory of the old model for the test load below
            onPreDeleteModel?.invoke(targetEngine)

            if (!validateWhisperModelOnImport(tmpFile)) {
                Log.e(TAG, "Imported file is not a valid Whisper model")
                tmpFile.delete()
                return false
            }

            val finalFile = File(modelsDir, targetEngine)
            finalFile.deleteRecursively()
            val success = tmpFile.renameTo(finalFile)
            if (!success) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
            // again: a dictation during the test load has loaded the old model, and the path stays the same
            onPreDeleteModel?.invoke(targetEngine)
            Log.i(TAG, "Whisper model installed successfully: ${finalFile.absolutePath}")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import Whisper model", e)
            tmpFile.delete()
            return false
        }
    }

    fun deleteModel(engineType: String): Boolean {
        // the name comes over IPC and becomes a path: anything else, like "..", must not reach the file system
        if (!isKnownEngine(engineType)) return false
        lastImportFailed = false
        onPreDeleteModel?.invoke(engineType)
        val targetDir = File(modelsDir, engineType)
        return targetDir.deleteRecursively()
    }

    private fun isWhisperHeaderValid(file: File): Boolean {
        if (!file.exists() || file.length() < 1024) return false

        // Fast magic header check (no JNI, no full model load)
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(4)
                val read = fis.read(header)
                if (read < 4) return false
                val isGguf = header[0] == 0x47.toByte() && header[1] == 0x47.toByte() &&
                        header[2] == 0x55.toByte() && header[3] == 0x46.toByte()
                val magic = String(header, Charsets.US_ASCII)
                val isGgml = magic == "ggml" || magic == "lmgg" || magic == "ggmf" || file.name.startsWith("ggml-")
                isGguf || isGgml
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking whisper file header", e)
            false
        }
    }

    private fun validateWhisperModelOnImport(file: File): Boolean {
        if (!isWhisperHeaderValid(file)) {
            Log.w(TAG, "File header validation failed for: ${file.name}")
            return false
        }

        // Run full native test load once upon import
        if (WhisperNative.isNativeLoaded()) {
            return try {
                val ptr = WhisperNative.init(file.absolutePath)
                if (ptr != 0L) {
                    WhisperNative.free(ptr)
                    true
                } else {
                    Log.w(TAG, "WhisperNative.init test load failed for: ${file.name}")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception during WhisperNative import validation", e)
                false
            }
        }
        return true
    }

    private fun verifySha256(file: File, expectedHash: String): Boolean {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    digest.update(buffer, 0, read)
                }
            }
            val hashBytes = digest.digest()
            val hexString = hashBytes.joinToString("") { "%02x".format(it) }
            hexString.equals(expectedHash, ignoreCase = true)
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private const val TAG = "ModelManager"

        // one per process, as the service may be restarted during an import
        private val modelExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "ModelImportThread").apply { isDaemon = true }
        }
        private val importCount = AtomicInteger()
        private val pendingImports = AtomicInteger()
        @Volatile private var lastImportFailed = false

        internal fun deleteStaleImports(dir: File) {
            dir.listFiles { file -> file.name.startsWith("${VoiceConstants.ENGINE_WHISPER}_") && file.name.endsWith(".tmp") }
                ?.forEach { it.delete() }
        }

        internal fun isKnownEngine(engineType: String): Boolean = engineType == VoiceConstants.ENGINE_WHISPER
    }
}
