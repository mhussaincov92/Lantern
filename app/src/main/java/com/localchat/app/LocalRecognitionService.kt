package com.localchat.app

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

// The permission and Settings key exist in Android's platform contract but
// are not exposed as public SDK constants at this compileSdk level.
private const val BIND_SPEECH_RECOGNITION_PERMISSION = "android.permission.BIND_SPEECH_RECOGNITION"
private const val VOICE_RECOGNITION_SERVICE_SETTING = "voice_recognition_service"

/**
 * Compatibility bridge for the RecognitionService required by the legacy
 * VoiceInteractionService contract (Android 11 and earlier).
 *
 * Lantern does not implement its own speech model. It forwards recognition
 * requests to an installed recognizer outside this package, and refuses to
 * bind back to itself if Android has selected this bridge as the voice
 * interaction recognizer.
 */

class LocalRecognitionService : RecognitionService() {
    private val activeRecognizers = LinkedHashMap<Callback, SpeechRecognizer>()

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        val delegate = resolveExternalRecognizer()
        if (delegate == null) {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }

        val recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(this, delegate)
        }.getOrElse {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }

        activeRecognizers[listener] = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                if (isCurrent(listener, recognizer)) listener.readyForSpeech(params)
            }

            override fun onBeginningOfSpeech() {
                if (isCurrent(listener, recognizer)) listener.beginningOfSpeech()
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (isCurrent(listener, recognizer)) listener.rmsChanged(rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                if (isCurrent(listener, recognizer) && buffer != null) {
                    listener.bufferReceived(buffer)
                }
            }

            override fun onEndOfSpeech() {
                if (isCurrent(listener, recognizer)) listener.endOfSpeech()
            }

            override fun onError(error: Int) {
                if (release(listener, recognizer)) listener.error(error)
            }

            override fun onResults(results: android.os.Bundle?) {
                deliverFinalRecognitionResult(
                    result = results,
                    release = { release(listener, recognizer) },
                    onResult = { listener.results(it) },
                    onEmptyResult = { listener.error(SpeechRecognizer.ERROR_NO_MATCH) }
                )
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (isCurrent(listener, recognizer) && partialResults != null) {
                    listener.partialResults(partialResults)
                }
            }

            override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
        })

        runCatching { recognizer.startListening(recognizerIntent) }
            .onFailure {
                if (release(listener, recognizer)) {
                    listener.error(SpeechRecognizer.ERROR_CLIENT)
                }
            }
    }

    override fun onStopListening(listener: Callback) {
        val recognizer = activeRecognizers[listener]
        if (recognizer == null) {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
        } else {
            runCatching { recognizer.stopListening() }
                .onFailure {
                    if (release(listener, recognizer)) {
                        listener.error(SpeechRecognizer.ERROR_CLIENT)
                    }
                }
        }
    }

    override fun onCancel(listener: Callback) {
        val recognizer = activeRecognizers.remove(listener) ?: return
        runCatching { recognizer.cancel() }
        runCatching { recognizer.destroy() }
    }

    override fun onDestroy() {
        val recognizers = activeRecognizers.values.toList()
        activeRecognizers.clear()
        recognizers.forEach { recognizer ->
            runCatching { recognizer.cancel() }
            runCatching { recognizer.destroy() }
        }
        super.onDestroy()
    }

    private fun isCurrent(listener: Callback, recognizer: SpeechRecognizer): Boolean =
        activeRecognizers[listener] === recognizer

    private fun release(listener: Callback, recognizer: SpeechRecognizer): Boolean {
        if (!isCurrent(listener, recognizer)) return false
        activeRecognizers.remove(listener)
        runCatching { recognizer.destroy() }
        return true
    }

    private fun resolveExternalRecognizer(): ComponentName? {
        val intent = Intent(SERVICE_INTERFACE)
        val candidates = packageManager.queryIntentServices(intent, 0)
            .mapNotNull { resolveInfo ->
                val info = resolveInfo.serviceInfo ?: return@mapNotNull null
                val canBind = info.permission.isNullOrBlank() ||
                    packageManager.checkPermission(info.permission, packageName) ==
                        PackageManager.PERMISSION_GRANTED
                if (!RecognitionServiceDelegatePolicy.isBindableExternalRecognizer(
                        ownPackageName = packageName,
                        candidatePackageName = info.packageName,
                        exported = info.exported,
                        canHoldRequiredPermission = canBind
                    )
                ) {
                    return@mapNotNull null
                }
                ComponentName(info.packageName, info.name)
            }

        val configured = ComponentName.unflattenFromString(
            Settings.Secure.getString(
                contentResolver,
                VOICE_RECOGNITION_SERVICE_SETTING
            )
        )
        return RecognitionServiceDelegatePolicy.choose(
            ownPackageName = packageName,
            preferred = configured,
            candidates = candidates
        )
    }
}
