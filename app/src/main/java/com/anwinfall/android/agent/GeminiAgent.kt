package com.anwinfall.android.agent

import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.data.PendingConfirmation
import com.anwinfall.android.security.SafetyGuard
import com.anwinfall.android.security.SecureStore
import com.anwinfall.android.service.AnwinAccessibilityService
import com.anwinfall.android.service.ScreenSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Multi-turn Gemini voice-and-screen agent for Android.
 *
 * API keys are transmitted strictly in the `x-goog-api-key` HTTP header (never
 * in the URL) and redacted from every log message.
 */
class GeminiAgent(
    private val store: SecureStore,
    private val onSpeak: (String) -> Unit,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(22, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var activeJob: Job? = null

    fun attachJob(job: Job) {
        activeJob = job
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        AppState.state.value.pendingConfirmation?.deferred?.complete(false)
        AppState.update { it.copy(isRunning = false, pendingConfirmation = null) }
        AppState.setStatus("Stopped", LogLevel.WARN)
    }

    suspend fun runGoal(goal: String) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return

        val apiKey = store.getApiKey().trim()
        if (apiKey.isEmpty()) {
            AppState.update { it.copy(hasApiKey = false) }
            AppState.log("Missing Gemini API key. Add it in the Voice & AI tab.", LogLevel.WARN)
            AppState.setStatus("Key needed", LogLevel.WARN)
            return
        }

        val mode = store.mode
        val model = store.model
        val maxTurns = store.maxTurns
        val history = mutableListOf<String>()

        AppState.update { it.copy(isRunning = true) }
        AppState.setStatus("Thinking...", LogLevel.SAY)
        AppState.log("Goal ($mode): $cleanGoal", LogLevel.INFO)

        try {
            for (turn in 1..maxTurns) {
                currentCoroutineContext().ensureActive()
                val svc = AnwinAccessibilityService.active
                val needShot = shouldSendScreenshot(cleanGoal, turn, store.sendScreenshots)
                val snap = if (svc != null && (needShot || turn >= 2)) {
                    svc.readScreen(withScreenshot = needShot)
                } else {
                    ScreenSnapshot(
                        foregroundPackage = "unknown",
                        blockedSensitive = false,
                        uiSummary = if (svc == null) {
                            "(Accessibility Service is not enabled; only planning and replies are available.)"
                        } else {
                            "(Screenshot skipped for fast response on this turn.)"
                        },
                        screenshotBase64Jpeg = null,
                    )
                }
                val installedApps = if (needShot || looksLikeAppLaunch(cleanGoal)) {
                    svc?.listInstalledAppLabels(200).orEmpty()
                } else {
                    emptyList()
                }

                val rawReply = callGeminiWithFallback(apiKey, model, cleanGoal, mode, snap, installedApps, history)
                val step = try {
                    ActionParser.parse(rawReply)
                } catch (_: Exception) {
                    val safeSnippet = SafetyGuard.redactSecrets(rawReply.take(180), apiKey)
                    AppState.log("Could not parse model reply: $safeSnippet", LogLevel.WARN)
                    history.add("Turn $turn: invalid JSON returned.")
                    continue
                }

                if (step.say.isNotEmpty()) {
                    val safeSay = SafetyGuard.redactSecrets(step.say, apiKey)
                    AppState.log("Anwin: $safeSay", LogLevel.SAY)
                    if (store.speakReplies) onSpeak(safeSay)
                }

                if (step.action is AgentAction.Done) {
                    AppState.log("Done: ${step.action.summary}", LogLevel.OK)
                    AppState.setStatus("Done", LogLevel.OK)
                    return
                }
                if (step.action is AgentAction.Fail) {
                    AppState.log("Stopped: ${step.action.reason}", LogLevel.WARN)
                    AppState.setStatus("Idle", LogLevel.WARN)
                    return
                }
                if (step.action is AgentAction.Remember) {
                    val saved = store.addMemory(step.action.note)
                    if (saved) {
                        AppState.update { it.copy(memoryCount = store.getMemories().size) }
                        AppState.log("Saved memory: ${step.action.note}", LogLevel.OK)
                    } else {
                        AppState.log("Refused saving sensitive/empty note to memory.", LogLevel.WARN)
                    }
                    history.add("Turn $turn: remembered note.")
                    continue
                }

                // Dry-run & Guide modes never dispatch real taps, swipes, or typing.
                if (mode == SecureStore.MODE_DRY_RUN) {
                    AppState.log(
                        "[Plan mode] Would run: ${step.rawActionName} ${step.rawTextArg}. Tap 'Control' above to actually run it.",
                        LogLevel.WARN
                    )
                    AppState.setStatus("Plan only", LogLevel.WARN)
                    return
                }
                if (mode == SecureStore.MODE_GUIDE) {
                    val hint = step.thought.ifBlank { "${step.rawActionName} ${step.rawTextArg}" }
                    AppState.log("[Guide] Next step: $hint", LogLevel.INFO)
                    AppState.setStatus("Guided", LogLevel.OK)
                    return
                }

                // Control mode: enforce password/banking guard and critical confirmations.
                if (snap.blockedSensitive) {
                    AppState.log("Blocked action on sensitive app (${snap.foregroundPackage}).", LogLevel.WARN)
                    AppState.setStatus("Protected", LogLevel.WARN)
                    return
                }

                if (step.action is AgentAction.OpenApp && step.action.name.isBlank()) {
                    AppState.log("Model did not specify which app to open; retrying...", LogLevel.WARN)
                    history.add("Turn $turn: open_app failed because args.name was empty. Provide args.name like {\"name\":\"Play Store\"}.")
                    continue
                }

                val critical = SafetyGuard.criticalReason(
                    action = step.rawActionName,
                    text = step.rawTextArg,
                    thought = step.thought,
                    uiContext = snap.uiSummary,
                )
                if (critical != null || !store.autoApproveSafe) {
                    val title = if (critical != null) "Confirm Sensitive Action" else "Allow Action?"
                    val reason = critical ?: "Perform '${step.rawActionName}' ${step.rawTextArg}".trim()
                    val approved = askUserConfirm(title, reason)
                    if (!approved) {
                        AppState.log("User cancelled action: ${step.rawActionName}", LogLevel.WARN)
                        AppState.setStatus("Cancelled", LogLevel.WARN)
                        return
                    }
                }

                if (step.action is AgentAction.AskConfirm) {
                    history.add("Turn $turn: user confirmed '${step.action.reason}'.")
                    continue
                }

                if (svc == null) {
                    AppState.log("Enable Accessibility Service in Safety tab to control the phone.", LogLevel.WARN)
                    AppState.setStatus("Needs Access", LogLevel.WARN)
                    return
                }

                AppState.setStatus("Acting...", LogLevel.OK)
                val ok = executeAction(svc, step.action)
                val outcome = if (ok) "ok" else "failed"
                AppState.log("Action ${step.rawActionName} (${step.rawTextArg}) -> $outcome", if (ok) LogLevel.OK else LogLevel.WARN)
                history.add("Turn $turn: ${step.rawActionName}(${step.rawTextArg}) -> $outcome")
                delay(320L)
            }
            AppState.log("Reached max turns ($maxTurns).", LogLevel.WARN)
            AppState.setStatus("Max turns", LogLevel.WARN)
        } catch (_: CancellationException) {
            AppState.log("Task stopped by user.", LogLevel.WARN)
            AppState.setStatus("Stopped", LogLevel.WARN)
        } catch (exc: Exception) {
            val safeErr = SafetyGuard.redactSecrets(exc.message ?: exc.javaClass.simpleName, apiKey)
            AppState.log("Error: $safeErr", LogLevel.ERR)
            AppState.setStatus("Error", LogLevel.ERR)
        } finally {
            AppState.update { it.copy(isRunning = false, pendingConfirmation = null) }
            activeJob = null
        }
    }

    private suspend fun executeAction(svc: AnwinAccessibilityService, action: AgentAction): Boolean = when (action) {
        is AgentAction.Tap -> svc.tapAt(action.x, action.y)
        is AgentAction.Swipe -> svc.swipeLine(action.x1, action.y1, action.x2, action.y2, action.durationMs)
        is AgentAction.Scroll -> if (action.direction == "up") {
            svc.swipeLine(500f, 300f, 500f, 780f, 320L)
        } else {
            svc.swipeLine(500f, 780f, 500f, 280f, 320L)
        }
        is AgentAction.TypeText -> svc.enterText(action.text)
        is AgentAction.Press -> svc.globalKey(action.key)
        is AgentAction.OpenApp -> {
            val opened = svc.openApp(action.name)
            if (opened != null) {
                AppState.log("Opened app: $opened", LogLevel.OK)
                true
            } else {
                AppState.log("App not found or blocked: '${action.name}'", LogLevel.WARN)
                false
            }
        }
        is AgentAction.Wait -> {
            delay(action.ms)
            true
        }
        else -> true
    }

    private suspend fun askUserConfirm(title: String, reason: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        AppState.update {
            it.copy(pendingConfirmation = PendingConfirmation(title, reason, deferred))
        }
        return try {
            deferred.await()
        } finally {
            AppState.update { it.copy(pendingConfirmation = null) }
        }
    }

    private class TransientApiException(message: String) : IllegalStateException(message)

    private suspend fun callGeminiWithFallback(
        apiKey: String,
        primaryModel: String,
        goal: String,
        mode: String,
        snap: ScreenSnapshot,
        installedApps: List<String>,
        history: List<String>,
    ): String {
        val candidates = fallbackModels(primaryModel)
        var lastError: Exception? = null
        for ((index, candidateModel) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                return callGemini(apiKey, candidateModel, goal, mode, snap, installedApps, history)
            } catch (exc: TransientApiException) {
                lastError = exc
                if (index < candidates.lastIndex) {
                    val nextModel = candidates[index + 1]
                    AppState.log("$candidateModel is busy; trying $nextModel...", LogLevel.WARN)
                    delay(250L)
                }
            } catch (exc: java.io.IOException) {
                lastError = exc
                if (index < candidates.lastIndex) {
                    val nextModel = candidates[index + 1]
                    AppState.log("$candidateModel timed out; trying $nextModel...", LogLevel.WARN)
                    delay(250L)
                }
            }
        }
        throw lastError ?: IllegalStateException("All Gemini models are temporarily unavailable.")
    }

    private suspend fun callGemini(
        apiKey: String,
        model: String,
        goal: String,
        mode: String,
        snap: ScreenSnapshot,
        installedApps: List<String>,
        history: List<String>,
    ): String = withContext(Dispatchers.IO) {
        val memories = store.getMemories()
        val memBlock = if (memories.isEmpty()) "(none)" else memories.joinToString("\n") { "- $it" }
        val histBlock = if (history.isEmpty()) "(first turn)" else history.takeLast(8).joinToString("\n")

        val sysPrompt = buildString {
            appendLine("You are Anwin Fall, a fast, warm, natural Android voice & screen assistant (powered by Gemini).")
            appendLine("Respond ONLY with one valid JSON object matching:")
            appendLine("""{"thought":"short reason","say":"natural spoken reply","action":"ACTION_NAME","args":{...}}""")
            appendLine("Exact args for each action:")
            appendLine("""- open_app: {"name":"Play Store"}  (ALWAYS call open_app when asked to open/launch an app; never claim it is not installed before calling open_app and seeing it fail.)""")
            appendLine("""- tap: {"x":500,"y":500}  (normalized integer coords 0..1000)""")
            appendLine("""- swipe: {"x1":500,"y1":800,"x2":500,"y2":200,"duration_ms":350}""")
            appendLine("""- scroll: {"direction":"down"} or {"direction":"up"}""")
            appendLine("""- type: {"text":"hello"}""")
            appendLine("""- press: {"key":"back|home|recents|notifications|quick_settings"}""")
            appendLine("""- wait: {"ms":600}""")
            appendLine("""- remember: {"note":"user preference"}""")
            appendLine("""- ask_confirm: {"reason":"why user confirmation is needed"}""")
            appendLine("""- done: {"summary":"brief result"}""")
            appendLine("""- fail: {"reason":"why it could not be completed"}""")
            appendLine("Conversation rules:")
            appendLine("- For greetings, questions, advice, or 'what is on my screen', answer warmly in 1 short sentence in 'say' and set action='done'.")
            appendLine("- Keep 'say' brief and conversational so voice playback starts fast.")
            appendLine("- When the requested app is opened and no further step was asked, reply with action='done' on the next turn.")
            appendLine("- Never ask for or store passwords/OTPs. Use ask_confirm before payments, calls, SMS, uninstalls, or security changes.")
            appendLine("Mode=$mode")
            appendLine("Saved memories:\n$memBlock")
        }

        val userText = buildString {
            appendLine("USER GOAL: $goal")
            if (installedApps.isNotEmpty()) {
                appendLine("INSTALLED_APPS: ${installedApps.joinToString(", ")}")
            }
            if (history.isNotEmpty()) {
                appendLine("PREVIOUS STEPS:\n$histBlock")
            }
            appendLine("CURRENT SCREEN:\n${snap.uiSummary}")
        }

        val parts = JSONArray().put(JSONObject().put("text", userText))
        if (snap.screenshotBase64Jpeg != null) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", snap.screenshotBase64Jpeg)
                )
            )
        }

        val payload = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", buildGenerationConfig(safeModelName(model)))

        val safeModel = safeModelName(model)
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent"
        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = extractErrorMessage(resp.code, body, apiKey)
                if (resp.code in TRANSIENT_HTTP_CODES) {
                    throw TransientApiException(msg)
                }
                throw IllegalStateException(msg)
            }
            extractCandidateText(JSONObject(body))
        }
    }

    companion object {
        private val TRANSIENT_HTTP_CODES = setOf(429, 500, 502, 503, 504)
        private val VISUAL_OR_ACTION_CUES = listOf(
            "screen", "see", "look", "read", "what is this", "what's this", "where",
            "tap", "click", "press", "scroll", "swipe", "type", "write", "find",
            "search", "buy", "order", "send", "call", "message", "sms", "play",
            "settings", "turn on", "turn off", "enable", "disable", "show me", "share",
            "install", "uninstall", "back", "home", "notification", "button",
        )

        internal fun safeModelName(model: String): String =
            model.replace(Regex("[^A-Za-z0-9._\\-]"), "")

        internal fun looksLikeAppLaunch(goal: String): Boolean {
            val lower = goal.trim().lowercase()
            return lower.startsWith("open ") || lower.startsWith("launch ") || lower.startsWith("start ")
        }

        /**
         * Avoid capturing and uploading a screenshot over mobile data when the user is
         * just greeting, chatting, or launching an app on turn 1.
         */
        internal fun shouldSendScreenshot(goal: String, turn: Int, enabled: Boolean): Boolean {
            if (!enabled) return false
            if (turn >= 2) return true
            val lower = goal.trim().lowercase()
            if (looksLikeAppLaunch(lower) && !lower.contains(" and ") && !lower.contains(" then ")) {
                return false
            }
            return VISUAL_OR_ACTION_CUES.any { cue -> lower.contains(cue) }
        }

        internal fun fallbackModels(primaryModel: String): List<String> {
            val clean = safeModelName(primaryModel).ifEmpty { SecureStore.DEFAULT_MODEL }
            return listOf(clean, "gemini-2.5-flash", "gemini-3.8-flash", "gemini-3.5-flash-lite")
                .distinct()
                .take(3)
        }

        internal fun extractErrorMessage(code: Int, rawBody: String, apiKey: String): String {
            val parsed = try {
                val err = JSONObject(rawBody).optJSONObject("error")
                val status = err?.optString("status", "").orEmpty().trim()
                val msg = err?.optString("message", "").orEmpty().replace(Regex("\\s+"), " ").trim()
                if (msg.isNotEmpty()) {
                    val tag = if (status.isNotEmpty()) " ($status)" else ""
                    "Gemini HTTP $code$tag: ${msg.take(180)}"
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
            val clean = parsed ?: "Gemini HTTP $code: ${rawBody.replace(Regex("\\s+"), " ").take(160)}"
            return SafetyGuard.redactSecrets(clean, apiKey)
        }

        /**
         * Build a generationConfig compatible with both Gemini 2.x and Gemini 3+/4+ models.
         * Gemini 3.8 Flash defaults to medium thinking and rejects/deprecates temperature, so
         * we omit temperature and set thinkingLevel=low with generous maxOutputTokens to keep
         * voice/screen turns fast and prevent truncated JSON.
         */
        internal fun buildGenerationConfig(model: String): JSONObject {
            val lower = model.lowercase()
            val isGemini3OrNewer = lower.startsWith("gemini-3") || lower.startsWith("gemini-4")
            return JSONObject().apply {
                put("maxOutputTokens", 1024)
                put("responseMimeType", "application/json")
                if (isGemini3OrNewer) {
                    put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
                } else {
                    put("temperature", 0.3)
                }
            }
        }

        /**
         * Extract non-thought text from candidates[0].content.parts, skipping internal
         * reasoning parts (`"thought": true`) emitted by thinking models.
         */
        internal fun extractCandidateText(root: JSONObject): String {
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("No candidates in Gemini response.")
            val first = candidates.optJSONObject(0)
                ?: throw IllegalStateException("Empty candidates in Gemini response.")
            val finishReason = first.optString("finishReason", "")
            val parts = first.optJSONObject("content")?.optJSONArray("parts")
            val combined = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        if (part.optBoolean("thought", false)) continue
                        val text = part.optString("text", "")
                        if (text.isNotBlank()) {
                            append(text)
                        }
                    }
                }
            }.trim()
            if (combined.isNotEmpty()) return combined
            if (finishReason == "MAX_TOKENS") {
                throw IllegalStateException("Gemini ran out of tokens before replying (MAX_TOKENS).")
            }
            if (finishReason.isNotBlank() && finishReason != "STOP") {
                throw IllegalStateException("Gemini returned no text (finishReason=$finishReason).")
            }
            throw IllegalStateException("Empty Gemini response.")
        }
    }
}
