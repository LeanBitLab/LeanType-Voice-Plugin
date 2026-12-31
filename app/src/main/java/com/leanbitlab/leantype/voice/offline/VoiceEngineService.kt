// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.leanbitlab.leantype.voice.IVoiceCallback
import com.leanbitlab.leantype.voice.IVoiceEngine
import com.leanbitlab.leantype.voice.ModelImportRequest
import com.leanbitlab.leantype.voice.ModelState
import com.leanbitlab.leantype.voice.VoiceConstants
import com.leanbitlab.leantype.voice.VoiceEngineInfo
import com.leanbitlab.leantype.voice.VoiceSessionConfig
import com.leanbitlab.leantype.voice.offline.engine.CpuSupport
import com.leanbitlab.leantype.voice.offline.engine.WhisperEngine
import com.leanbitlab.leantype.voice.offline.engine.WhisperNative
import com.leanbitlab.leantype.voice.offline.model.ModelManager
import com.leanbitlab.leantype.voice.offline.security.CallerCheck

class VoiceEngineService : Service() {

    private lateinit var modelManager: ModelManager
    @Volatile private var isSessionActive = false

    private fun enforceHost() = CallerCheck.enforceHost(packageManager)

    private val binder = object : IVoiceEngine.Stub() {

        override fun getInfo(): VoiceEngineInfo {
            enforceHost()
            return VoiceEngineInfo(
                contractVersion = VoiceConstants.VOICE_CONTRACT_VERSION,
                pluginId = "com.leanbitlab.leantype.voice.offline",
                displayName = "LeanType Voice Plugin",
                supportsVosk = false,
                supportsWhisper = true,
                supportsHybrid = false
            )
        }

        override fun getModelState(engineType: String?): ModelState {
            enforceHost()
            val type = engineType ?: VoiceConstants.ENGINE_WHISPER
            return modelManager.getModelState(type)
        }

        override fun importModel(request: ModelImportRequest?) {
            enforceHost()
            if (request != null) modelManager.queueImport(request)
        }

        override fun unloadModel(engineType: String?) {
            enforceHost()
            whisperEngine.releaseContext()
        }

        override fun deleteModel(engineType: String?) {
            enforceHost()
            val type = engineType ?: VoiceConstants.ENGINE_WHISPER
            whisperEngine.releaseContext()
            modelManager.deleteModel(type)
        }

        override fun startSession(
            config: VoiceSessionConfig?,
            audioInput: ParcelFileDescriptor?,
            callback: IVoiceCallback?
        ) {
            enforceHost()
            if (audioInput == null || callback == null) return

            if (isSessionActive) {
                whisperEngine.cancelSession()
                isSessionActive = false
            }

            Log.i(TAG, "Starting Whisper session")

            val wrappedCallback = object : IVoiceCallback.Stub() {
                override fun onSessionStarted() {
                    callback.onSessionStarted()
                }

                override fun onPartial(partialText: String?) {
                    callback.onPartial(partialText)
                }

                override fun onFinal(finalText: String?) {
                    isSessionActive = false
                    callback.onFinal(finalText)
                }

                override fun onError(code: Int, message: String?) {
                    isSessionActive = false
                    callback.onError(code, message)
                }

                override fun onSessionEnded() {
                    isSessionActive = false
                    callback.onSessionEnded()
                }
            }

            if (!WhisperNative.isCpuSupported) {
                try { audioInput.close() } catch (_: Exception) {}
                callback.onError(VoiceConstants.VOICE_ERROR_UNSUPPORTED_CPU, CpuSupport.UNSUPPORTED_MESSAGE)
                return
            }

            val modelFile = modelManager.modelFor(config?.languageTag)
            if (modelFile == null) {
                try { audioInput.close() } catch (_: Exception) {}
                val languages = modelManager.packLanguages()
                if (languages.isEmpty()) callback.onError(VoiceConstants.VOICE_ERROR_MODEL_MISSING, "Voice model not ready")
                else callback.onError(VoiceConstants.VOICE_ERROR_MODEL_INVALID, WhisperEngine.unsupportedLanguageMessage(languages))
                return
            }

            isSessionActive = true
            whisperEngine.startSession(modelFile, audioInput, wrappedCallback, config)
        }

        override fun stopSession() {
            enforceHost()
            isSessionActive = false
        }

        override fun cancelSession() {
            enforceHost()
            whisperEngine.cancelSession()
            isSessionActive = false
        }

        override fun release() {
            enforceHost()
            whisperEngine.releaseContext()
            isSessionActive = false
        }
    }

    override fun onCreate() {
        super.onCreate()
        modelManager = ModelManager(applicationContext) { whisperEngine.releaseContext() }
        modelManager.queueStaleImportCleanup()
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onDestroy() {
        super.onDestroy()
        whisperEngine.releaseContext()
    }

    companion object {
        private const val TAG = "VoiceEngineService"
        // one per process: a restarted service must not load the model a second time while the first load still runs
        private val whisperEngine = WhisperEngine()
    }
}
