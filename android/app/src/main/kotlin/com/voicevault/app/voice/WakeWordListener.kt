package com.voicevault.app.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Listens for "vault", "hey vault", "ok vault" and the older "hey VoiceVault" while the
 * signed-in app is visible and the user has enabled the wake word. Android's on-device speech
 * service is preferred. The normal phone service is a fallback on devices without on-device
 * recognition; either service may consume battery. This is deliberately not a background
 * service and stops whenever the UI pauses or another voice sheet opens.
 */
class WakeWordListener(context: Context, private val onWake: (String) -> Unit) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var enabled = false
    private var failures = 0

    fun start() {
        if (enabled) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) return
        enabled = true
        failures = 0
        listen()
    }

    fun stop() {
        enabled = false
        main.removeCallbacksAndMessages(null)
        recognizer?.let { runCatching { it.cancel(); it.destroy() } }
        recognizer = null
    }

    private fun listen() {
        if (!enabled || recognizer != null) return
        try {
            recognizer = if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }.also { engine ->
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                    override fun onPartialResults(partialResults: android.os.Bundle?) = Unit

                    override fun onResults(results: android.os.Bundle?) {
                        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val command = heard.firstNotNullOfOrNull(WakePhrases::commandAfter)
                        release(engine)
                        failures = 0
                        if (command != null) {
                            enabled = false
                            onWake(command)
                        } else restartSoon(350)
                    }

                    override fun onError(error: Int) {
                        release(engine)
                        failures = (failures + 1).coerceAtMost(5)
                        restartSoon((500L shl (failures - 1)).coerceAtMost(8_000).toInt())
                    }
                })
                engine.startListening(wakeIntent())
            }
        } catch (error: Exception) {
            Log.w(TAG, "Wake-word recognition could not start", error)
            recognizer?.let(::release)
            restartSoon(5_000)
        }
    }

    private fun release(engine: SpeechRecognizer) {
        if (recognizer === engine) recognizer = null
        runCatching { engine.destroy() }
    }

    private fun restartSoon(waitMs: Int) {
        if (enabled) main.postDelayed({ listen() }, waitMs.toLong())
    }

    private fun wakeIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 900L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
    }

    private companion object {
        const val TAG = "VoiceVaultWake"
    }
}
