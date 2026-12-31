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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Natural Gemini 3.8 TTS voice speaker using the official v1beta Interactions API.
 *
 * Tries `gemini-3.8-flash-lite-tts` first and falls back to `gemini-3.8-flash-tts`
 * if the lite model hits its Free Tier quota. Remembers HTTP 429 cooldown windows so
 * replies switch instantaneously to the best on-device voice with zero lag or log spam.
 */
class GeminiVoiceSpeaker(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val modelCooldownUntilMs = ConcurrentHashMap<String, Long>()

    @Volatile
    private var loggedAllCoolingDown = false

    @Volatile
    private var activePlayer: MediaPlayer? = null

    fun clearCooldowns() {
        modelCooldownUntilMs.clear()
        loggedAllCoolingDown = false
    }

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
        val now = System.currentTimeMillis()
        val availableModels = TTS_MODELS.filter { (modelCooldownUntilMs[it] ?: 0L) <= now }
        if (availableModels.isEmpty()) {
            if (!loggedAllCoolingDown) {
                loggedAllCoolingDown = true
                AppState.log("Using device voice while Gemini TTS quota resets.", LogLevel.INFO)
            }
            return null
        }
        loggedAllCoolingDown = false

        for (model in availableModels) {
            val payload = JSONObject()
                .put("model", model)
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

            try {
                var retryNextModel = false
                val audioBytes = client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val cleanErr = formatTtsError(resp.code, body, apiKey)
                        if (resp.code == 429) {
                            val retryMs = parseRetryAfterMs(cleanErr)
                            modelCooldownUntilMs[model] = System.currentTimeMillis() + retryMs
                            val label = formatDurationShort(retryMs)
                            val hasNext = availableModels.last() != model
                            AppState.log(
                                if (hasNext) {
                                    "Gemini TTS ($model) quota reached (retry in ~$label); trying backup voice..."
                                } else {
                                    "Gemini TTS quota reached (retry in ~$label); switching to device voice."
                                },
                                LogLevel.WARN
                            )
                            retryNextModel = true
                            return@use null
                        }
                        AppState.log("Gemini voice error (using device voice): $cleanErr", LogLevel.WARN)
                        return@use null
                    }
                    val root = JSONObject(body)
                    val b64 = extractAudioBase64(root)
                    if (b64 == null) {
                        AppState.log("Gemini voice returned no audio block (using device voice).", LogLevel.WARN)
                        return@use null
                    }
                    modelCooldownUntilMs.remove(model)
                    Base64.decode(b64, Base64.DEFAULT)
                }
                if (audioBytes != null) return audioBytes
                if (!retryNextModel) return null
            } catch (exc: Exception) {
                AppState.log(
                    "Gemini voice unavailable (using device voice): ${SafetyGuard.redactSecrets(exc.message ?: exc.javaClass.simpleName, apiKey)}",
                    LogLevel.WARN
                )
                return null
            }
        }
        return null
    }

    private fun formatDurationShort(ms: Long): String {
        val totalMin = (ms / 60_000L).coerceAtLeast(1L)
        return if (totalMin >= 60L) {
            val h = totalMin / 60L
            val m = totalMin % 60L
            if (m > 0L) "${h}h ${m}m" else "${h}h"
        } else {
            "${totalMin}m"
        }
    }

    companion object {
        private const val TTS_URL = "https://generativelanguage.googleapis.com/v1beta/interactions"
        private val TTS_MODELS = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts")
        private val RETRY_RE = Regex("retry in\\s+(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+(?:\\.\\d+)?)s)?", RegexOption.IGNORE_CASE)

        internal fun formatTtsError(code: Int, rawBody: String, apiKey: String): String {
            val parsed = try {
                val msg = JSONObject(rawBody).optJSONObject("error")?.optString("message", "").orEmpty()
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (msg.isNotEmpty()) "HTTP $code: ${msg.take(180)}" else null
            } catch (_: Exception) {
                null
            }
            val clean = parsed ?: "HTTP $code: ${rawBody.replace(Regex("\\s+"), " ").take(140)}"
            return SafetyGuard.redactSecrets(clean, apiKey)
        }

        internal fun parseRetryAfterMs(message: String): Long {
            val match = RETRY_RE.find(message)
            if (match != null) {
                val hours = match.groupValues[1].toLongOrNull() ?: 0L
                val minutes = match.groupValues[2].toLongOrNull() ?: 0L
                val seconds = match.groupValues[3].toDoubleOrNull()?.toLong() ?: 0L
                val totalMs = ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L
                if (totalMs > 0L) {
                    return totalMs.coerceIn(60_000L, 24L * 3600_000L)
                }
            }
            val low = message.lowercase()
            return if (low.contains("per day") || low.contains("free tier")) {
                30L * 60_000L
            } else {
                60_000L
            }
        }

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
