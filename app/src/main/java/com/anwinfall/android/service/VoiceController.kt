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
import android.speech.tts.Voice
import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.security.SecureStore
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Hands-free toggle voice controller backed by SpeechRecognizer and natural
 * Gemini 3.8 TTS (falling back to the best on-device TTS voice when offline or rate-limited).
 * Throttles mic RMS updates so Compose stays smooth and pauses recognition while
 * speaking so the mic never triggers on Anwin Fall's own voice.
 */
class VoiceController(
    private val context: Context,
    private val store: SecureStore,
    private val onTranscript: (String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ttsPool = Executors.newSingleThreadExecutor()
    private val geminiSpeaker = GeminiVoiceSpeaker(context.applicationContext)

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var keepListening = false
    private var continuousMode = true
    private var lastRmsPushMs = 0L
    private var lastRmsVal = 0f
    private var consecutiveErrors = 0
    private var lastLoggedError = -1
    private var sessionGen = 0
    private var pendingRestart: Runnable? = null

    @Volatile
    private var agentBusy = false

    @Volatile
    private var ttsSpeaking = false

    @Volatile
    private var suppressUntilMs = 0L

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                val engine = tts ?: return@TextToSpeech
                val locale = Locale.getDefault()
                engine.language = locale
                engine.setSpeechRate(1.03f)
                engine.setPitch(1.0f)
                try {
                    val best = engine.voices
                        ?.filter { !it.isNetworkConnectionRequired && (it.locale.language == locale.language || it.locale.language == "en") }
                        ?.maxWithOrNull(
                            compareBy<Voice>(
                                { it.locale == locale },
                                { it.quality },
                                { it.latency <= Voice.LATENCY_NORMAL },
                            )
                        )
                    if (best != null) engine.voice = best
                } catch (_: Exception) {
                    // Keep default device voice.
                }
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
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

    fun resetTtsCooldowns() {
        geminiSpeaker.clearCooldowns()
    }

    private fun cancelPendingRestart() {
        pendingRestart?.let { mainHandler.removeCallbacks(it) }
        pendingRestart = null
    }

    private fun scheduleRestart(delayMs: Long, recreate: Boolean = false) {
        cancelPendingRestart()
        if (!keepListening || !continuousMode) return
        val runnable = Runnable {
            pendingRestart = null
            if (!keepListening) return@Runnable
            if (recreate) {
                destroyRecognizer()
            }
            beginSession()
        }
        pendingRestart = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    /** Pause mic cleanly while Gemini is thinking/acting so it never flickers or interrupts. */
    fun pauseForAgent() {
        agentBusy = true
        sessionGen++
        cancelPendingRestart()
        mainHandler.post {
            try {
                recognizer?.cancel()
            } catch (_: Exception) {
                // Ignore if already idle.
            }
            lastRmsVal = 0f
            AppState.update { it.copy(micRms = 0f) }
        }
    }

    /** Resume hands-free mic once Gemini finishes its turn (after TTS completes if speaking). */
    fun onAgentFinished() {
        agentBusy = false
        if (!keepListening || !continuousMode) return
        if (!ttsSpeaking && System.currentTimeMillis() >= suppressUntilMs) {
            AppState.setStatus("Listening...", LogLevel.OK)
            scheduleRestart(450L)
        }
    }

    private fun onSpeechFinished() {
        ttsSpeaking = false
        suppressUntilMs = System.currentTimeMillis() + 550L
        if (keepListening && continuousMode && !agentBusy) {
            AppState.setStatus("Listening...", LogLevel.OK)
            scheduleRestart(600L)
        }
    }

    fun isListening(): Boolean = keepListening

    fun start(continuous: Boolean) {
        continuousMode = continuous
        keepListening = true
        consecutiveErrors = 0
        lastLoggedError = -1
        agentBusy = AppState.state.value.isRunning
        AppState.update { it.copy(isListening = true) }
        if (!agentBusy && !ttsSpeaking) {
            AppState.setStatus("Listening...", LogLevel.OK)
        }
        AppState.log("Voice mic ON.", LogLevel.OK)
        if (!agentBusy && !ttsSpeaking) {
            scheduleRestart(80L)
        }
    }

    fun stop() {
        keepListening = false
        agentBusy = false
        ttsSpeaking = false
        sessionGen++
        cancelPendingRestart()
        geminiSpeaker.stop()
        lastRmsVal = 0f
        AppState.update { it.copy(isListening = false, micRms = 0f) }
        AppState.log("Voice mic OFF.", LogLevel.INFO)
        mainHandler.post { destroyRecognizer() }
    }

    private fun destroyRecognizer() {
        val rec = recognizer ?: return
        recognizer = null
        try {
            rec.stopListening()
        } catch (_: Exception) {
            // Already stopped.
        }
        try {
            rec.cancel()
        } catch (_: Exception) {
            // Already cancelled.
        }
        try {
            rec.destroy()
        } catch (_: Exception) {
            // Already destroyed.
        }
    }

    fun speak(message: String) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        ttsSpeaking = true
        suppressUntilMs = System.currentTimeMillis() + 1800L
        sessionGen++
        cancelPendingRestart()
        mainHandler.post {
            try {
                recognizer?.cancel()
            } catch (_: Exception) {
                // Ignore if already idle.
            }
            geminiSpeaker.stop()
            lastRmsVal = 0f
            AppState.update { it.copy(micRms = 0f) }
        }

        val apiKey = store.getApiKey().trim()
        val useCloud = store.useGeminiVoice && apiKey.isNotEmpty()
        if (useCloud) {
            val voice = store.geminiVoice
            ttsPool.execute {
                val played = geminiSpeaker.speakBlocking(clean, apiKey, voice) {
                    onSpeechFinished()
                }
                if (!played) {
                    speakOfflineFallback(clean)
                }
            }
        } else {
            speakOfflineFallback(clean)
        }
    }

    private fun speakOfflineFallback(clean: String) {
        if (!ttsReady) {
            onSpeechFinished()
            return
        }
        mainHandler.post {
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "anwin_reply")
        }
    }

    fun shutdown() {
        stop()
        ttsPool.shutdownNow()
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

    private fun ensureRecognizer(): SpeechRecognizer {
        recognizer?.let { return it }
        val rec = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (keepListening && !agentBusy && !ttsSpeaking) {
                    AppState.setStatus("Listening...", LogLevel.OK)
                }
            }

            override fun onBeginningOfSpeech() {
                consecutiveErrors = 0
                lastLoggedError = -1
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                lastRmsVal = 0f
                AppState.update { it.copy(micRms = 0f) }
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!keepListening || agentBusy || ttsSpeaking) return
                val now = System.currentTimeMillis()
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                if (now - lastRmsPushMs >= 160L && abs(normalized - lastRmsVal) >= 0.08f) {
                    lastRmsPushMs = now
                    lastRmsVal = normalized
                    AppState.update { it.copy(micRms = normalized) }
                }
            }

            override fun onError(error: Int) {
                val activeGen = sessionGen
                lastRmsVal = 0f
                AppState.update { it.copy(micRms = 0f) }
                if (!keepListening || agentBusy || ttsSpeaking) return
                if (activeGen != sessionGen) return

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    -> {
                        // Normal silence: reuse the exact same SpeechRecognizer with a gentle pause.
                        consecutiveErrors = 0
                        lastLoggedError = -1
                        if (continuousMode) scheduleRestart(400L, recreate = false) else stop()
                    }

                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        AppState.log("Microphone permission required.", LogLevel.WARN)
                        stop()
                    }

                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        consecutiveErrors++
                        val waitMs = (1600L * consecutiveErrors).coerceAtMost(4500L)
                        if (lastLoggedError != error) {
                            lastLoggedError = error
                            AppState.log("Mic busy; pausing briefly before retrying...", LogLevel.INFO)
                        }
                        if (continuousMode) scheduleRestart(waitMs, recreate = true) else stop()
                    }

                    SpeechRecognizer.ERROR_AUDIO -> {
                        consecutiveErrors++
                        if (consecutiveErrors >= 3) {
                            AppState.log("Microphone hardware busy or unavailable. Tap Talk to retry.", LogLevel.WARN)
                            stop()
                        } else if (continuousMode) {
                            scheduleRestart(1800L, recreate = true)
                        } else {
                            stop()
                        }
                    }

                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER,
                    SpeechRecognizer.ERROR_CLIENT,
                    -> {
                        consecutiveErrors++
                        val waitMs = when (consecutiveErrors) {
                            1 -> 1500L
                            2 -> 2500L
                            else -> 4500L
                        }
                        if (lastLoggedError != error) {
                            lastLoggedError = error
                            val label = when (error) {
                                SpeechRecognizer.ERROR_NETWORK,
                                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                                -> "Weak network for speech recognition; retrying..."
                                else -> "Speech service reset; retrying..."
                            }
                            AppState.log(label, LogLevel.INFO)
                        }
                        val mustRecreate = error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_SERVER
                        if (continuousMode) scheduleRestart(waitMs, recreate = mustRecreate) else stop()
                    }

                    else -> {
                        consecutiveErrors++
                        if (continuousMode) scheduleRestart(1500L, recreate = false) else stop()
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!keepListening || agentBusy || ttsSpeaking) return
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    AppState.setStatus(partial.take(16), LogLevel.SAY)
                }
            }

            override fun onResults(results: Bundle?) {
                consecutiveErrors = 0
                lastLoggedError = -1
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                val suppressed = ttsSpeaking || agentBusy || System.currentTimeMillis() < suppressUntilMs
                if (text.isNotEmpty()) {
                    val lower = text.lowercase()
                    if (lower == "stop" || lower == "stop listening" || lower == "cancel") {
                        AppState.triggerStopTask()
                        return
                    } else if (!suppressed && !AppState.state.value.isRunning) {
                        // Pause immediately while Gemini handles this command.
                        pauseForAgent()
                        onTranscript(text)
                        return
                    }
                }
                if (keepListening && continuousMode && !agentBusy && !ttsSpeaking) {
                    scheduleRestart(450L, recreate = false)
                } else if (!continuousMode) {
                    stop()
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        return rec
    }

    private fun beginSession() {
        if (!keepListening || agentBusy || ttsSpeaking) return
        if (System.currentTimeMillis() < suppressUntilMs) {
            scheduleRestart(350L, recreate = false)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            AppState.log("Speech recognition service unavailable on this device.", LogLevel.WARN)
            stop()
            return
        }
        sessionGen++
        val rec = try {
            ensureRecognizer()
        } catch (exc: Exception) {
            AppState.log("Could not initialize microphone: ${exc.message}", LogLevel.ERR)
            stop()
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        }
        try {
            rec.startListening(intent)
        } catch (exc: Exception) {
            consecutiveErrors++
            if (consecutiveErrors >= 3) {
                AppState.log("Could not start microphone: ${exc.message}", LogLevel.ERR)
                stop()
            } else {
                scheduleRestart(1500L, recreate = true)
            }
        }
    }
}
