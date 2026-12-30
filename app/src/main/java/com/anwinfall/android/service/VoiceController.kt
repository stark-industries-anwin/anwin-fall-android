package com.anwinfall.android.service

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
import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import java.util.Locale

/**
 * Hands-free toggle voice controller backed by Android SpeechRecognizer & TextToSpeech.
 * Tap once to wake and listen continuously; tap again to turn off.
 */
class VoiceController(
    private val context: Context,
    private val onTranscript: (String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var keepListening = false
    private var continuousMode = true
    @Volatile
    private var ttsSpeaking = false
    @Volatile
    private var suppressUntilMs = 0L

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        ttsSpeaking = true
                    }

                    override fun onDone(utteranceId: String?) {
                        onSpeechFinished()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        onSpeechFinished()
                    }
                })
            }
        }
    }

    private fun onSpeechFinished() {
        ttsSpeaking = false
        suppressUntilMs = System.currentTimeMillis() + 700L
        if (keepListening && continuousMode) {
            mainHandler.postDelayed({ beginSession() }, 750L)
        }
    }

    fun isListening(): Boolean = keepListening

    fun start(continuous: Boolean) {
        continuousMode = continuous
        keepListening = true
        AppState.update { it.copy(isListening = true) }
        AppState.setStatus("Listening...", LogLevel.OK)
        AppState.log("Voice mic ON.", LogLevel.OK)
        mainHandler.post { beginSession() }
    }

    fun stop() {
        keepListening = false
        AppState.update { it.copy(isListening = false, micRms = 0f) }
        AppState.log("Voice mic OFF.", LogLevel.INFO)
        mainHandler.post { destroyRecognizer() }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
            // Recognizer may already be released.
        }
        recognizer = null
    }

    fun speak(message: String) {
        val clean = message.trim()
        if (!ttsReady || clean.isEmpty()) return
        ttsSpeaking = true
        suppressUntilMs = System.currentTimeMillis() + 2000L
        mainHandler.post {
            // Pause the mic while Anwin Fall speaks so it never hears its own reply.
            destroyRecognizer()
            AppState.update { it.copy(micRms = 0f) }
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "anwin_reply")
        }
    }

    fun shutdown() {
        stop()
        mainHandler.post {
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
                // TTS may already be shut down.
            }
            tts = null
            ttsReady = false
        }
    }

    private fun beginSession() {
        if (!keepListening) return
        if (ttsSpeaking || System.currentTimeMillis() < suppressUntilMs) {
            mainHandler.postDelayed({ beginSession() }, 400L)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            AppState.log("Speech recognition service unavailable on this device.", LogLevel.WARN)
            stop()
            return
        }
        destroyRecognizer()
        val rec = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                AppState.update { it.copy(micRms = 0f) }
            }

            override fun onRmsChanged(rmsdB: Float) {
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                AppState.update { it.copy(micRms = normalized) }
            }

            override fun onError(error: Int) {
                AppState.update { it.copy(micRms = 0f) }
                if (keepListening && continuousMode) {
                    mainHandler.postDelayed({ beginSession() }, 600L)
                } else {
                    stop()
                }
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                val suppressed = ttsSpeaking || System.currentTimeMillis() < suppressUntilMs
                if (text.isNotEmpty()) {
                    val lower = text.lowercase()
                    if (lower == "stop" || lower == "stop listening" || lower == "cancel") {
                        AppState.triggerStopTask()
                    } else if (!suppressed && !AppState.state.value.isRunning) {
                        onTranscript(text)
                    }
                }
                if (keepListening && continuousMode) {
                    mainHandler.postDelayed({ beginSession() }, 600L)
                } else {
                    stop()
                }
            }

            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            rec.startListening(intent)
        } catch (exc: Exception) {
            AppState.log("Could not start microphone: ${exc.message}", LogLevel.ERR)
            stop()
        }
    }
}
