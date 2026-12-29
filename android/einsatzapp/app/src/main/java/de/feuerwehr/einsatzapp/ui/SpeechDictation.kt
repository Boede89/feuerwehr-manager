package de.feuerwehr.einsatzapp.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class SpeechDictation(
    context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onListening: (Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var listening = false

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(appContext)

    fun start() {
        if (listening) {
            stop()
            return
        }
        if (!isAvailable()) {
            onError("Spracheingabe ist auf diesem Tablet nicht verfügbar.")
            return
        }
        val speechRecognizer = recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        listening = true
        onListening(true)
        speechRecognizer.startListening(recognizerIntent())
    }

    fun stop() {
        listening = false
        onListening(false)
        recognizer?.stopListening()
    }

    fun destroy() {
        listening = false
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
    }

    private fun recognizerIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.GERMANY.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.GERMANY.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Kurzbericht sprechen")
        }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            listening = false
            onListening(false)
        }

        override fun onError(error: Int) {
            listening = false
            onListening(false)
            onError(errorMessage(error))
        }

        override fun onResults(results: Bundle?) {
            listening = false
            onListening(false)
            val spoken = firstResult(results)
            if (spoken.isNullOrBlank()) {
                onError("Es wurde nichts erkannt. Bitte erneut versuchen.")
            } else {
                onFinal(spoken)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            firstResult(partialResults)?.let(onPartial)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun firstResult(results: Bundle?): String? =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Mikrofonfehler. Bitte erneut versuchen."
        SpeechRecognizer.ERROR_CLIENT -> "Spracheingabe wurde abgebrochen."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofonzugriff fehlt."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Für die Spracheingabe wird eine Netzverbindung benötigt."
        SpeechRecognizer.ERROR_NO_MATCH -> "Es wurde nichts erkannt. Bitte erneut versuchen."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Spracheingabe ist gerade beschäftigt."
        SpeechRecognizer.ERROR_SERVER -> "Spracherkennung ist gerade nicht erreichbar."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Es wurde nichts gehört. Bitte erneut versuchen."
        else -> "Spracheingabe fehlgeschlagen. Bitte erneut versuchen."
    }
}

fun appendSpokenText(existing: String, spoken: String): String {
    val piece = spoken.trim()
    if (piece.isEmpty()) return existing
    if (existing.isBlank()) return piece
    return existing.trimEnd() + " " + piece
}
