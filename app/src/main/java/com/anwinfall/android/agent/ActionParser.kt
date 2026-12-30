package com.anwinfall.android.agent

import org.json.JSONObject

sealed class AgentAction {
    data class Tap(val x: Float, val y: Float) : AgentAction()
    data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durationMs: Long = 350L) : AgentAction()
    data class Scroll(val direction: String) : AgentAction()
    data class TypeText(val text: String) : AgentAction()
    data class Press(val key: String) : AgentAction()
    data class OpenApp(val name: String) : AgentAction()
    data class Wait(val ms: Long) : AgentAction()
    data class Remember(val note: String) : AgentAction()
    data class AskConfirm(val reason: String) : AgentAction()
    data class Done(val summary: String) : AgentAction()
    data class Fail(val reason: String) : AgentAction()
}

data class AgentStep(
    val thought: String,
    val say: String,
    val action: AgentAction,
    val rawActionName: String,
    val rawTextArg: String,
)

/**
 * Extracts and validates structured JSON action commands returned by Gemini.
 * Handles markdown code fences gracefully and clamps normalized coordinates to [0, 1000].
 */
object ActionParser {
    private val FENCE_RE = Regex("""```(?:json)?\s*(\{[\s\S]*?\})\s*```""", RegexOption.IGNORE_CASE)

    fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        FENCE_RE.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1)
        }
        return trimmed
    }

    fun parse(raw: String): AgentStep {
        val jsonText = extractJsonObject(raw)
        val obj = JSONObject(jsonText)
        val thought = obj.optString("thought", "").trim()
        val say = obj.optString("say", "").trim()
        val actionName = obj.optString("action", "").trim().lowercase()
        val args = obj.optJSONObject("args") ?: JSONObject()

        fun norm(key: String): Float = args.optDouble(key, 500.0).toFloat().coerceIn(0f, 1000f)
        fun firstText(vararg keys: String): String {
            for (k in keys) {
                val v = args.optString(k, "").trim()
                if (v.isNotEmpty()) return v
            }
            return ""
        }

        val (action, rawArg) = when (actionName) {
            "tap" -> AgentAction.Tap(norm("x"), norm("y")) to "${norm("x").toInt()},${norm("y").toInt()}"
            "swipe" -> AgentAction.Swipe(
                norm("x1"),
                norm("y1"),
                norm("x2"),
                norm("y2"),
                args.optLong("duration_ms", 350L).coerceIn(100L, 2000L)
            ) to "swipe"
            "scroll" -> {
                val dir = firstText("direction", "dir").ifEmpty { "down" }.lowercase()
                AgentAction.Scroll(if (dir == "up") "up" else "down") to dir
            }
            "type" -> {
                val text = firstText("text", "value", "content", "query")
                AgentAction.TypeText(text) to text
            }
            "press" -> {
                val key = firstText("key", "button", "name").ifEmpty { "back" }.lowercase()
                AgentAction.Press(key) to key
            }
            "open_app" -> {
                val name = firstText("name", "app", "app_name", "package", "package_name", "target", "query", "title")
                    .ifEmpty { obj.optString("app", "").trim() }
                AgentAction.OpenApp(name) to name
            }
            "wait" -> {
                val ms = args.optLong("ms", 800L).coerceIn(200L, 5000L)
                AgentAction.Wait(ms) to "${ms}ms"
            }
            "remember" -> {
                val note = firstText("note", "text", "memory")
                AgentAction.Remember(note) to note
            }
            "ask_confirm" -> {
                val reason = firstText("reason", "message", "text").ifEmpty { thought.ifBlank { "Confirm action?" } }
                AgentAction.AskConfirm(reason) to reason
            }
            "done" -> {
                val summary = firstText("summary", "message", "text").ifEmpty { say.ifBlank { "Completed." } }
                AgentAction.Done(summary) to summary
            }
            "fail" -> {
                val reason = firstText("reason", "message", "text").ifEmpty { say.ifBlank { "Could not complete the task." } }
                AgentAction.Fail(reason) to reason
            }
            else -> throw IllegalArgumentException("Unknown action: '$actionName'")
        }

        return AgentStep(
            thought = thought,
            say = say,
            action = action,
            rawActionName = actionName,
            rawTextArg = rawArg,
        )
    }
}
