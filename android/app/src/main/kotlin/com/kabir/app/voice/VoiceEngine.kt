package com.kabir.app.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

interface VoiceListener {
    fun onPartial(text: String)
    fun onFinal(text: String)
    fun onLevel(level: Float)
    fun onError(message: String)
}

/** Push-to-talk recognition. On-device first, falling back to the system recognizer. Main thread only. */
class SpeechInput(private val context: Context, private val listener: VoiceListener) {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        release()
        listener.onError("Listening timed out. Tap the mic and try again.")
    }

    fun start(language: String) = begin(language, preferOnDevice = true)

    private fun begin(language: String, preferOnDevice: Boolean) {
        release()
        val onDevice = preferOnDevice && Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(context)) {
            listener.onError("This phone has no speech recognition service. Please type instead.")
            return
        }
        val engine = if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) {
                best(partialResults)?.let(listener::onPartial)
            }
            override fun onResults(results: Bundle?) {
                val text = best(results)
                release()
                if (text == null) listener.onError("I didn't catch that.") else listener.onFinal(text)
            }
            override fun onError(error: Int) {
                // Any on-device failure other than silence gets one retry with the standard recognizer.
                val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (onDevice && !silence) begin(language, preferOnDevice = false)
                else {
                    release()
                    listener.onError(explain(error))
                }
            }
            override fun onRmsChanged(rmsdB: Float) = listener.onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        recognizer = engine
        handler.postDelayed(timeout, 20_000)
        engine.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
        )
    }

    private fun best(bundle: Bundle?) =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    private fun explain(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything clear. Tap the mic and try again."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs internet right now."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "I need Microphone permission to listen."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The recognizer is busy. Try again in a moment."
        SpeechRecognizer.ERROR_AUDIO -> "There was a problem with the microphone."
        else -> "Speech recognition failed (code $error)."
    }

    fun release() {
        handler.removeCallbacks(timeout)
        recognizer?.destroy()
        recognizer = null
    }
}

class SpeechOutput(
    context: Context,
    private val onSpeaking: (Boolean) -> Unit,
    private val onWord: () -> Unit,
) {
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context) { status -> ready = status == TextToSpeech.SUCCESS }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = onSpeaking(true)
            // Android exposes word boundaries rather than audio levels; the visual pulses on each.
            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) = onWord()
            override fun onDone(utteranceId: String?) = onSpeaking(false)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = onSpeaking(false)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = onSpeaking(false)
        })
    }

    /** Installed English and Hindi voices that work without a download. */
    fun voices(): List<String> = runCatching {
        tts.voices.orEmpty()
            .filter { it.locale.language in setOf("en", "hi") && !it.isNetworkConnectionRequired }
            .filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .map { it.name }.sorted()
    }.getOrDefault(emptyList())

    fun speak(text: String, rate: Float, voiceName: String) {
        if (!ready || text.isBlank()) return
        val hindi = text.any { it in 'ऀ'..'ॿ' }
        val locale = if (hindi) Locale.forLanguageTag("hi-IN") else Locale.forLanguageTag("en-IN")
        if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) tts.language = locale
        // A chosen voice is used only for text in its own language.
        runCatching { tts.voices?.firstOrNull { it.name == voiceName && it.locale.language == locale.language } }
            .getOrNull()?.let { tts.voice = it }
        tts.setSpeechRate(rate)
        tts.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, "kabir")
    }

    fun stop() {
        tts.stop()
        onSpeaking(false)
    }

    fun shutdown() = tts.shutdown()
}
