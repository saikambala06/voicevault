package com.voicevault.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Listens through the phone's own speech service and reports what it hears. Use from the main thread. */
class VoiceInput(private val context: Context) {
    sealed interface State {
        data object Idle : State

        /** [level] is how loud the voice is, from 0 to 1. */
        data class Listening(val text: String = "", val level: Float = 0f) : State

        /** Every way the sentence may have been meant, best first. */
        data class Heard(val alternatives: List<String>) : State
        data class Problem(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var recognizer: SpeechRecognizer? = null

    fun start(language: String) {
        stopListening()
        _state.value = State.Listening()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            it.startListening(recognizeIntent(language))
        }
    }

    /** The user is done talking. The result follows shortly. */
    fun finish() {
        recognizer?.stopListening()
    }

    fun cancel() {
        stopListening()
        _state.value = State.Idle
    }

    private fun stopListening() {
        recognizer?.destroy()
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = listening { copy(level = 0f) }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onRmsChanged(rmsdB: Float) = listening { copy(level = ((rmsdB + 2) / 12).coerceIn(0f, 1f)) }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults.sentences().firstOrNull() ?: return
            listening { copy(text = text) }
        }

        override fun onResults(results: Bundle?) {
            val heard = results.sentences()
            _state.value = if (heard.isEmpty()) State.Problem(NOTHING_HEARD) else State.Heard(heard)
            stopListening()
        }

        override fun onError(error: Int) {
            // Some speech services end with an error even though they already understood the words.
            val understood = (_state.value as? State.Listening)?.text.orEmpty()
            val harmless = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_CLIENT
            _state.value = if (understood.isNotEmpty() && harmless) State.Heard(listOf(understood)) else State.Problem(explain(error))
            stopListening()
        }
    }

    private inline fun listening(change: State.Listening.() -> State.Listening) {
        val now = _state.value
        if (now is State.Listening) _state.value = now.change()
    }

    companion object {
        private const val NOTHING_HEARD = "I didn't catch that. Tap the mic and try again."

        fun isAvailable(context: Context) = SpeechRecognizer.isRecognitionAvailable(context)

        fun recognizeIntent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (language.isNotEmpty()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            }
        }

        private fun Bundle?.sentences(): List<String> =
            this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        internal fun explain(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER, 11 /* ERROR_SERVER_DISCONNECTED */ ->
                "Speech recognition needs an internet connection. Check it and try again."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow the microphone for VoiceVault and for the Google app, then try again."
            SpeechRecognizer.ERROR_AUDIO -> "The microphone is not working or another app is using it."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 10 /* ERROR_TOO_MANY_REQUESTS */ -> "Speech recognition is busy. Try again in a moment."
            12, 13 /* ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE */ -> "This phone can't listen in that language yet. Choose another one."
            else -> NOTHING_HEARD
        }
    }
}

/** Languages offered for speaking. The names are written the way their speakers read them. */
private val SPEECH_LOCALES = listOf(
    "en-IN", "en-US", "en-GB", "te-IN", "hi-IN", "ta-IN", "kn-IN", "ml-IN", "mr-IN", "bn-IN", "gu-IN", "ur-IN", "pa-IN", "as-IN", "or-IN",
    "es-ES", "es-MX", "pt-BR", "pt-PT", "fr-FR", "de-DE", "it-IT", "nl-NL", "ru-RU", "uk-UA", "pl-PL", "cs-CZ", "sk-SK", "el-GR",
    "ar-SA", "fa-IR", "he-IL", "tr-TR", "id-ID", "ms-MY", "th-TH", "vi-VN", "fil-PH", "ja-JP", "ko-KR", "zh-CN", "zh-TW", "zh-HK",
    "sw-KE", "af-ZA", "zu-ZA", "ne-NP", "si-LK", "ro-RO", "hu-HU", "hr-HR", "sr-RS", "bg-BG", "da-DK", "sv-SE", "no-NO", "fi-FI",
)

/** Languages requested from Android's installed speech service. Availability depends on the device. */
val VOICE_LANGUAGES: List<Pair<String, String>> = listOf("" to "Phone language") + SPEECH_LOCALES.map { tag ->
    tag to Locale.forLanguageTag(tag).getDisplayName(Locale.forLanguageTag(tag))
}
