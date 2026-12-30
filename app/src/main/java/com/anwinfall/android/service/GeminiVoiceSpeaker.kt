package com.anwinfall.android.service

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.security.SafetyGuard
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Natural Gemini 3.8 TTS voice speaker using the official v1beta Interactions API.
 *
 * Plays the returned 24 kHz WAV directly via Android MediaPlayer so Anwin Fall
 * sounds like real Gemini instead of robotic offline TTS. Falls back to offline
 * TTS gracefully if the network or quota fails.
 */
class GeminiVoiceSpeaker(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var activePlayer: MediaPlayer? = null

    fun stop() {
        val player = activePlayer
        activePlayer = null
        try {
            player?.stop()
        } catch (_: Exception) {
            // Player may already be stopped.
        }
        try {
            player?.release()
        } catch (_: Exception) {
            // Player may already be released.
        }
    }

    /**
     * Synthesize and play [text] using Gemini TTS. Returns true if playback started,
     * false so caller can fall back to Android offline TTS.
     */
    fun speakBlocking(
        text: String,
        apiKey: String,
        voice: String,
        onDone: () -> Unit,
    ): Boolean {
        val cleanText = text.trim()
        val key = apiKey.trim()
        if (cleanText.isEmpty() || key.isEmpty()) return false

        val wavBytes = synthesizeWav(cleanText, key, voice.ifBlank { "Kore" }) ?: return false
        val outFile = File(context.cacheDir, "anwin_tts_reply.wav")
        return try {
            outFile.writeBytes(wavBytes)
            stop()
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(outFile.absolutePath)
                setOnCompletionListener { mp ->
                    if (activePlayer === mp) activePlayer = null
                    try {
                        mp.release()
                    } catch (_: Exception) {
                        // Already released.
                    }
                    onDone()
                }
                setOnErrorListener { mp, _, _ ->
                    if (activePlayer === mp) activePlayer = null
                    try {
                        mp.release()
                    } catch (_: Exception) {
                        // Already released.
                    }
                    onDone()
                    true
                }
                prepare()
                start()
            }
            activePlayer = player
            true
        } catch (exc: Exception) {
            stop()
            AppState.log(
                "Gemini voice playback failed, using device voice: ${SafetyGuard.redactSecrets(exc.message ?: exc.javaClass.simpleName, key)}",
                LogLevel.WARN
            )
            false
        }
    }

    private fun synthesizeWav(text: String, apiKey: String, voice: String): ByteArray? {
        val payload = JSONObject()
            .put("model", TTS_MODEL)
            .put(
                "input",
                JSONArray().put(
                    JSONObject()
                        .put("type", "user_input")
                        .put(
                            "content",
                            JSONArray().put(
                                JSONObject()
                                    .put("type", "text")
                                    .put("text", text)
                                    .put(
                                        "annotations",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("type", "speech_metadata")
                                                .put("style", "warm, natural, concise, friendly voice assistant")
                                        )
                                    )
                            )
                        )
                )
            )
            .put("response_format", JSONObject().put("type", "audio"))
            .put(
                "generation_config",
                JSONObject().put(
                    "speech_config",
                    JSONArray().put(JSONObject().put("voice", voice))
                )
            )

        val req = Request.Builder()
            .url(TTS_URL)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return try {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    AppState.log(
                        "Gemini voice HTTP ${resp.code} (falling back to device voice): ${SafetyGuard.redactSecrets(body.take(140), apiKey)}",
                        LogLevel.WARN
                    )
                    return null
                }
                val root = JSONObject(body)
                val b64 = extractAudioBase64(root)
                if (b64 == null) {
                    AppState.log("Gemini voice returned no audio block (falling back to device voice).", LogLevel.WARN)
                    return null
                }
                Base64.decode(b64, Base64.DEFAULT)
            }
        } catch (exc: Exception) {
            AppState.log(
                "Gemini voice unavailable (falling back): ${SafetyGuard.redactSecrets(exc.message ?: exc.javaClass.simpleName, apiKey)}",
                LogLevel.WARN
            )
            null
        }
    }

    companion object {
        private const val TTS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
        private const val TTS_MODEL = "gemini-3.8-flash-lite-tts"

        /**
         * Extract base64-encoded WAV audio from a Gemini Interactions REST response.
         * Raw REST responses place audio in `steps[].content[].data` (step type `model_output`,
         * content type `audio`); fall back to `output_audio.data` and `outputs[]` for compatibility.
         */
        internal fun extractAudioBase64(root: JSONObject): String? {
            val steps = root.optJSONArray("steps")
            if (steps != null) {
                var lastAudio: String? = null
                for (i in 0 until steps.length()) {
                    val step = steps.optJSONObject(i) ?: continue
                    if (step.optString("type") != "model_output") continue
                    val content = step.optJSONArray("content") ?: continue
                    for (j in 0 until content.length()) {
                        val part = content.optJSONObject(j) ?: continue
                        if (part.optString("type") == "audio") {
                            part.optString("data").takeIf { it.isNotBlank() }?.let { lastAudio = it }
                        }
                    }
                }
                if (lastAudio != null) return lastAudio
            }
            root.optJSONObject("output_audio")?.optString("data")?.takeIf { it.isNotBlank() }?.let { return it }
            val outputs = root.optJSONArray("outputs")
            if (outputs != null) {
                for (i in 0 until outputs.length()) {
                    val item = outputs.optJSONObject(i) ?: continue
                    if (item.optString("type") == "audio") {
                        item.optString("data").takeIf { it.isNotBlank() }?.let { return it }
                    }
                    val content = item.optJSONArray("content") ?: continue
                    for (j in 0 until content.length()) {
                        val part = content.optJSONObject(j) ?: continue
                        if (part.optString("type") == "audio") {
                            part.optString("data").takeIf { it.isNotBlank() }?.let { return it }
                        }
                    }
                }
            }
            return null
        }
    }
}
