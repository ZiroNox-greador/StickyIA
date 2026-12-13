package com.sticky.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Voz: Text-To-Speech del sistema + SpeechRecognizer del sistema.
 * El micrófono SOLO se abre cuando el usuario lo pide (botón) y siempre se avisa
 * mediante onState (indicador rojo en la app, en la mascota y en la notificación).
 */
class VoiceIO(private val ctx: Context, private val prefs: Prefs) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var rec: SpeechRecognizer? = null

    var onResult: ((String) -> Unit)? = null
    var onState: ((Boolean) -> Unit)? = null
    var onFail: ((String) -> Unit)? = null

    var wantListening = false
        private set
    private var continuous = false
    private var active = false
    private var speaking = false

    // ---------- Hablar ----------
    fun initTts() {
        if (tts != null) return
        tts = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { main.post { speaking = true; pauseRec() } }
                    override fun onDone(utteranceId: String?) { main.post { speaking = false; resumeRec() } }
                    @Suppress("OVERRIDE_DEPRECATION")
                    override fun onError(utteranceId: String?) { main.post { speaking = false; resumeRec() } }
                })
                applySettings()
            }
        }
    }

    fun applySettings() {
        val t = tts ?: return
        if (!ttsReady) return
        try {
            t.language = Locale("es")
            val name = prefs.voiceName
            if (name.isNotBlank()) t.voices?.firstOrNull { it.name == name }?.let { t.voice = it }
            t.setPitch(prefs.pitch / 100f)
            t.setSpeechRate(prefs.rate / 100f)
        } catch (e: Exception) { }
    }

    fun speak(text: String) {
        val clean = text.replace(Regex("[^\\p{L}\\p{N}\\p{P}\\s]"), "").trim()
        if (clean.isEmpty() || !ttsReady) return
        applySettings()
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime())
    }

    fun stopSpeaking() { tts?.stop(); speaking = false }

    fun voices(): List<android.speech.tts.Voice> {
        return try {
            val all = tts?.voices?.toList() ?: emptyList()
            val es = all.filter { it.locale.language == "es" }
            (if (es.isNotEmpty()) es else all).sortedBy { it.name }
        } catch (e: Exception) { emptyList() }
    }

    // ---------- Escuchar ----------
    fun startListening(cont: Boolean) {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onFail?.invoke("Este celular no tiene reconocimiento de voz disponible.")
            return
        }
        continuous = cont
        wantListening = true
        stopSpeaking()
        onState?.invoke(true)
        beginRec()
    }

    fun stopListening() {
        wantListening = false
        active = false
        try { rec?.cancel() } catch (e: Exception) { }
        onState?.invoke(false)
    }

    private fun beginRec() {
        if (!wantListening || active) return
        if (rec == null) {
            rec = SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(listener) }
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-AR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        active = true
        try { rec?.startListening(i) } catch (e: Exception) {
            active = false
            stopListening()
            onFail?.invoke("No pude iniciar el micrófono.")
        }
    }

    private fun pauseRec() {
        if (active) { try { rec?.cancel() } catch (e: Exception) { }; active = false }
    }

    private fun resumeRec() {
        if (wantListening && continuous) main.postDelayed({ beginRec() }, 500)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            active = false
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!continuous) { wantListening = false; onState?.invoke(false) }
            if (!t.isNullOrBlank()) onResult?.invoke(t)
            if (continuous && wantListening && !speaking) main.postDelayed({ beginRec() }, 400)
        }

        override fun onError(error: Int) {
            active = false
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (continuous && wantListening) {
                        if (!speaking) main.postDelayed({ beginRec() }, 400)
                    } else { wantListening = false; onState?.invoke(false) }
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    if (wantListening) main.postDelayed({ beginRec() }, 800)
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    wantListening = false; onState?.invoke(false)
                    onFail?.invoke("Falta el permiso de micrófono.")
                }
                else -> {
                    wantListening = false; onState?.invoke(false)
                    onFail?.invoke("Error de reconocimiento de voz ($error).")
                }
            }
        }
    }
}
