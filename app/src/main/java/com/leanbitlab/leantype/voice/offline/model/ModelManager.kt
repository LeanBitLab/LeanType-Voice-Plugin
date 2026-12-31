// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.model

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import com.leanbitlab.leantype.voice.ModelImportRequest
import com.leanbitlab.leantype.voice.ModelState
import com.leanbitlab.leantype.voice.VoiceConstants
import com.leanbitlab.leantype.voice.offline.engine.TinyAsrNative
import com.leanbitlab.leantype.voice.offline.engine.WhisperNative
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

class ModelManager(
    private val context: Context,
    private val onPreDeleteModel: ((engineType: String) -> Unit)? = null
) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    fun getModelState(engineType: String): ModelState {
        if (!isKnownEngine(engineType)) return ModelState(engineType, ModelState.STATE_MISSING, "Unsupported engine")

        // read before the pending imports, which are added first: a new number never comes with an old state
        val imports = importCount.get()
        val targetFile = File(modelsDir, engineType)
        val (state, message) = when {
            engineType in pendingImports -> ModelState.STATE_LOADING to "Importing model"
            engineType in failedImports -> ModelState.STATE_ERROR to "Model import failed"
            !targetFile.exists() -> ModelState.STATE_MISSING to "Model not imported"
            isHeaderValid(targetFile) -> ModelState.STATE_READY to "Model loaded"
            else -> ModelState.STATE_ERROR to "Not a valid voice model"
        }
        // the keyboard reads the number to tell the result of its import from the state before it
        return ModelState(engineType, state, "$message, imports=$imports")
    }

    /** Imports in the background, [getModelState] tells the result */
    fun queueImport(request: ModelImportRequest) {
        val engineType = request.engineType
        pendingImports.add(engineType)
        failedImports.remove(engineType)
        importCount.incrementAndGet()
        modelExecutor.execute {
            var imported = false
            try {
                imported = importModelSafely(request)
            } catch (e: Exception) {
                Log.e(TAG, "Background import failed", e)
            } finally {
                if (!imported) failedImports.add(engineType)
                pendingImports.remove(engineType) // one of them, there may be more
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

        return isHeaderValid(targetFile)
    }

    /** The languages of the models that have their own name, by model */
    private fun installedPacks(): Map<String, List<String>> =
        modelsDir.list().orEmpty().filter { it.startsWith(PACK_PREFIX) && isModelReady(it) }.sorted().associateWith(::packLanguages)

    /** The model to use for [languageTag]: one that is made for the language, else the main one. Null if there is none. */
    fun modelFor(languageTag: String?): File? {
        val name = choosePack(languageTag, installedPacks())
            ?: VoiceConstants.ENGINE_WHISPER.takeIf { isModelReady(it) }
            ?: return null
        return getModelDir(name)
    }

    /** All languages of the models that have their own name */
    fun packLanguages(): List<String> = installedPacks().values.flatten().distinct()

    fun getModelDir(engineType: String): File {
        return File(modelsDir, engineType)
    }

    fun importModelSafely(request: ModelImportRequest): Boolean {
        val targetEngine = request.engineType
        if (!isKnownEngine(targetEngine)) {
            Log.e(TAG, "Unsupported engine type for import: $targetEngine")
            return false
        }

        val tmpFile = File(modelsDir, "${targetEngine}_${System.currentTimeMillis()}.tmp")

        try {
            Log.i(TAG, "Starting model import, size: ${request.sizeBytes} bytes")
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

            // TinyASR models are offered as .gz
            unpackIfGzip(tmpFile)

            // frees the memory of the old model for the test load below
            onPreDeleteModel?.invoke(targetEngine)

            if (targetEngine != VoiceConstants.ENGINE_WHISPER && !TinyAsrNative.isModel(tmpFile) || !validateModelOnImport(tmpFile)) {
                Log.e(TAG, "Imported file is not a valid voice model")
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
            Log.i(TAG, "Model installed successfully: ${finalFile.absolutePath}")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import model", e)
            tmpFile.delete()
            return false
        }
    }

    fun deleteModel(engineType: String): Boolean {
        // the name comes over IPC and becomes a path: anything else, like "..", must not reach the file system
        if (!isKnownEngine(engineType)) return false
        failedImports.remove(engineType)
        onPreDeleteModel?.invoke(engineType)
        val deleted = File(modelsDir, engineType).deleteRecursively()
        // shared by all TinyASR models
        if (modelsDir.listFiles().orEmpty().none { isKnownEngine(it.name) && TinyAsrNative.isModel(it) })
            File(modelsDir, TinyAsrNative.VAD_FILE).delete()
        return deleted
    }

    private fun isHeaderValid(file: File): Boolean {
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
                isGguf || isGgml || magic.startsWith("TZF")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking whisper file header", e)
            false
        }
    }

    private fun validateModelOnImport(file: File): Boolean {
        if (!isHeaderValid(file)) {
            Log.w(TAG, "File header validation failed for: ${file.name}")
            return false
        }

        // Run full native test load once upon import
        if (WhisperNative.isNativeLoaded()) {
            return try {
                val tinyAsr = TinyAsrNative.isModel(file)
                val ptr = if (tinyAsr) TinyAsrNative.init(file.absolutePath, writeVadModel().absolutePath)
                    else WhisperNative.init(file.absolutePath)
                if (ptr != 0L) {
                    if (tinyAsr) TinyAsrNative.free(ptr) else WhisperNative.free(ptr)
                    true
                } else {
                    Log.w(TAG, "Test load failed for: ${file.name}")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception during import validation", e)
                false
            }
        }
        return true
    }

    /** TinyASR reads it from a file, next to its own model */
    private fun writeVadModel(): File = File(modelsDir, TinyAsrNative.VAD_FILE).also { file ->
        context.assets.open(TinyAsrNative.VAD_FILE).use { input -> file.outputStream().use { input.copyTo(it) } }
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
        private val pendingImports = ConcurrentLinkedQueue<String>()
        private val failedImports = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()) // newKeySet needs Android 7
        private const val PACK_PREFIX = "tinyasr-"
        private val packName = Regex("tinyasr(-[a-z]{2,3})+")

        internal fun deleteStaleImports(dir: File) {
            dir.listFiles { file -> file.name.endsWith(".tmp") && isKnownEngine(file.name.substringBefore('_')) }
                ?.forEach { it.delete() }
        }

        /** Replaces a gzip file by its content; anything else stays as it is */
        internal fun unpackIfGzip(file: File) {
            val header = ByteArray(2)
            val isGzip = file.inputStream().use { it.read(header) } == 2 && header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte()
            if (!isGzip) return
            // a name that deleteStaleImports finds
            val unpacked = File(file.parentFile, "${file.name.removeSuffix(".tmp")}_unpacked.tmp")
            try {
                GZIPInputStream(file.inputStream()).use { input -> unpacked.outputStream().use { input.copyTo(it) } }
                if (!file.delete() || !unpacked.renameTo(file)) throw IOException("Could not replace the packed file")
            } finally {
                unpacked.delete()
            }
        }

        internal fun isKnownEngine(engineType: String): Boolean = engineType == VoiceConstants.ENGINE_WHISPER || packName.matches(engineType)

        internal fun packLanguages(name: String): List<String> = name.removePrefix(PACK_PREFIX).split('-')

        /** The one of [packs] that has the language and the fewest others, null if none has it or it is to be detected */
        internal fun choosePack(languageTag: String?, packs: Map<String, List<String>>): String? {
            if (languageTag.isNullOrBlank() || languageTag.equals("auto", true)) return null
            return packs.filterValues { TinyAsrNative.matchLanguage(languageTag, it) != null }.minByOrNull { it.value.size }?.key
        }
    }
}
