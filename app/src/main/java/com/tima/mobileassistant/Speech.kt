package com.tima.mobileassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

data class SpeechService(val component: ComponentName, val label: String)

/** Installed speech services, best guess first. Our own stub is left out. */
fun speechServices(context: Context): List<SpeechService> {
    val pm = context.packageManager
    val preferred = listOf("com.google.android.tts", "com.google.android.googlequicksearchbox")
    return pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        .map { it.serviceInfo }
        .filter { it.packageName != context.packageName }
        .map { SpeechService(ComponentName(it.packageName, it.name), it.applicationInfo.loadLabel(pm).toString()) }
        .sortedBy { s -> preferred.indexOf(s.component.packageName).let { if (it < 0) preferred.size else it } }
}

fun chosenSpeechService(context: Context): SpeechService? {
    val all = speechServices(context)
    val saved = Prefs(context).speechService
    return all.find { it.component.flattenToString() == saved } ?: all.firstOrNull()
}

/** One recognition at a time, always through an explicitly named service. Main thread only. */
class Speech(private val context: Context, private val events: Events) {
    interface Events {
        fun onListening()
        /** What was heard so far. */
        fun onText(text: String)
        /** The end of speech: every reading of it, best first, never empty. */
        fun onFinal(alternatives: List<String>)
        /** Voice level, 0..1. */
        fun onLevel(level: Float)
        fun onSpeechError(message: String)
    }

    private var recognizer: SpeechRecognizer? = null
    private val groq = GroqSpeech(events)
    private val handler = Handler(Looper.getMainLooper())

    /** [names] are words to expect, so that people's names are recognised better. */
    fun start(language: String, names: List<String>, groqKey: String? = null) {
        stop()
        if (!groqKey.isNullOrBlank()) return groq.start(groqKey, language, names)
        val service = chosenSpeechService(context)
            ?: return events.onSpeechError("No speech recognition service is installed")
        val current = SpeechRecognizer.createSpeechRecognizer(context, service.component)
        recognizer = current
        current.setRecognitionListener(object : RecognitionListener {
            private var heard = ""

            // Ignore late callbacks from a recognizer that has been replaced or stopped.
            private fun ifCurrent(block: () -> Unit) { if (recognizer === current) block() }
            private fun Bundle?.texts() =
                this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }

            override fun onReadyForSpeech(params: Bundle?) = ifCurrent {
                giveUpAfter(20_000, service)
                events.onListening()
            }
            override fun onPartialResults(partial: Bundle?) = ifCurrent {
                partial.texts().firstOrNull()?.let {
                    giveUpAfter(20_000, service)
                    heard = it
                    events.onText(it)
                }
            }
            override fun onResults(results: Bundle?) = ifCurrent {
                // Google's service on the S25 can end with no final text after correct partial text.
                val texts = results.texts().ifEmpty { listOf(heard).filter { it.isNotEmpty() } }
                stop()
                if (texts.isEmpty()) events.onSpeechError(describe(SpeechRecognizer.ERROR_NO_MATCH))
                else events.onFinal(texts)
            }
            override fun onError(error: Int) = ifCurrent {
                stop()
                events.onSpeechError(describe(error))
            }
            override fun onBeginningOfSpeech() = Unit
            // Services report roughly -2 (silence) to 10 (loud).
            override fun onRmsChanged(rmsdB: Float) = ifCurrent { events.onLevel(((rmsdB + 2) / 12).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        giveUpAfter(8_000, service)
        current.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(names))
        )
    }

    /** Some services never answer, or go quiet halfway, so don't wait forever. */
    private fun giveUpAfter(millis: Long, service: SpeechService) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            stop()
            events.onSpeechError("${service.label} didn't answer. Pick another speech service in the app")
        }, millis)
    }

    fun stop() {
        groq.stop()
        handler.removeCallbacksAndMessages(null)
        val old = recognizer
        recognizer = null
        old?.destroy()
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't hear anything"
        SpeechRecognizer.ERROR_NO_MATCH -> "Couldn't make out any words"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech service has no network"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The speech service was refused the microphone. Check its permissions or pick another"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "This speech service doesn't support the language"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "The language isn't downloaded in this speech service"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service is busy"
        else -> "Speech service failed"
    } + " (code $error)"
}
