package com.anwinfall.android

import com.anwinfall.android.agent.ActionParser
import com.anwinfall.android.agent.AgentAction
import com.anwinfall.android.agent.GeminiAgent
import com.anwinfall.android.security.SafetyGuard
import com.anwinfall.android.service.GeminiVoiceSpeaker
import com.anwinfall.android.update.GitHubAutoUpdater
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnwinFallUnitTest {

    @Test
    fun safetyGuardDetectsSensitivePackages() {
        assertTrue(SafetyGuard.isSensitivePackage("com.bitwarden.authenticator"))
        assertTrue(SafetyGuard.isSensitivePackage("com.phonepe.app"))
        assertTrue(SafetyGuard.isSensitivePackage("com.google.android.apps.walletnfcrel"))
        assertFalse(SafetyGuard.isSensitivePackage("com.android.chrome"))
    }

    @Test
    fun safetyGuardRedactsSecrets() {
        val raw = "Error using AIzaSyD1234567890abcdef and sk-1234567890abcdef"
        val clean = SafetyGuard.redactSecrets(raw, "my-secret-key-123")
        assertFalse(clean.contains("AIzaSy"))
        assertFalse(clean.contains("sk-123456"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun safetyGuardFlagsCriticalActions() {
        assertNotNull(SafetyGuard.criticalReason("tap", text = "Pay Now", thought = "complete payment"))
        assertNotNull(SafetyGuard.criticalReason("ask_confirm", text = "Send SMS?"))
        assertNull(SafetyGuard.criticalReason("open_app", text = "Settings", thought = "open app"))
    }

    @Test
    fun actionParserParsesFencedJsonAndClampsCoords() {
        val fenced = """
            ```json
            {"thought":"tap search","say":"Tapping search","action":"tap","args":{"x":1450,"y":-20}}
            ```
        """.trimIndent()
        val step = ActionParser.parse(fenced)
        assertEquals("Tapping search", step.say)
        val tap = step.action as AgentAction.Tap
        assertEquals(1000f, tap.x, 0.01f)
        assertEquals(0f, tap.y, 0.01f)
    }

    @Test
    fun actionParserAcceptsOpenAppAliases() {
        val s1 = ActionParser.parse("""{"thought":"open","say":"ok","action":"open_app","args":{"app":"Play Store"}}""")
        assertEquals("Play Store", (s1.action as AgentAction.OpenApp).name)

        val s2 = ActionParser.parse("""{"thought":"open","say":"ok","action":"open_app","args":{"package":"com.android.vending"}}""")
        assertEquals("com.android.vending", (s2.action as AgentAction.OpenApp).name)

        val s3 = ActionParser.parse("""{"thought":"open","say":"ok","action":"open_app","args":{"app_name":"YouTube"}}""")
        assertEquals("YouTube", (s3.action as AgentAction.OpenApp).name)
    }

    @Test
    fun geminiConfigHandlesGemini3AndLegacyModels() {
        val g3 = GeminiAgent.buildGenerationConfig("gemini-3.8-flash")
        assertFalse(g3.has("temperature"))
        assertEquals(1024, g3.getInt("maxOutputTokens"))
        assertEquals("low", g3.getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val g25 = GeminiAgent.buildGenerationConfig("gemini-2.5-flash")
        assertTrue(g25.has("temperature"))
        assertFalse(g25.has("thinkingConfig"))
        assertEquals(1024, g25.getInt("maxOutputTokens"))
    }

    @Test
    fun geminiExtractSkipsThoughtParts() {
        val json = JSONObject(
            """
            {
              "candidates": [{
                "finishReason": "STOP",
                "content": {
                  "parts": [
                    {"thought": true, "text": "thinking..."},
                    {"text": "{\"thought\":\"ok\",\"say\":\"Hi!\",\"action\":\"done\",\"args\":{\"summary\":\"hi\"}}"}
                  ]
                }
              }]
            }
            """.trimIndent()
        )
        val extracted = GeminiAgent.extractCandidateText(json)
        assertTrue(extracted.startsWith("{"))
        assertFalse(extracted.contains("thinking..."))
    }

    @Test
    fun geminiTtsExtractsAudioFromStepsRestFormat() {
        val rest = JSONObject(
            """
            {
              "steps": [
                {"type": "user_input", "content": [{"type": "text", "text": "hello"}]},
                {"type": "model_output", "content": [{"type": "audio", "data": "UklGRgAA"}]}
              ]
            }
            """.trimIndent()
        )
        assertEquals("UklGRgAA", GeminiVoiceSpeaker.extractAudioBase64(rest))

        val legacy = JSONObject("""{"output_audio":{"data":"QUJDRA=="}}""")
        assertEquals("QUJDRA==", GeminiVoiceSpeaker.extractAudioBase64(legacy))
    }

    @Test
    fun geminiSkipsScreenshotsForPureChatAndSimpleLaunch() {
        assertFalse(GeminiAgent.shouldSendScreenshot("Gemini Hawa can you hear me", 1, true))
        assertFalse(GeminiAgent.shouldSendScreenshot("Open Play Store", 1, true))
        assertTrue(GeminiAgent.shouldSendScreenshot("What is on my screen?", 1, true))
        assertTrue(GeminiAgent.shouldSendScreenshot("Tap the search button", 1, true))
        assertTrue(GeminiAgent.shouldSendScreenshot("Open Play Store", 2, true))
        assertFalse(GeminiAgent.shouldSendScreenshot("Tap search", 1, false))
    }

    @Test
    fun geminiFormatsErrorsCleanlyAndBuildsFallbackList() {
        val raw = """{"error":{"code":503,"message":"This model is currently experiencing high demand.","status":"UNAVAILABLE"}}"""
        val msg = GeminiAgent.extractErrorMessage(503, raw, "secret-key")
        assertTrue(msg.contains("HTTP 503 (UNAVAILABLE)"))
        assertTrue(msg.contains("experiencing high demand"))
        assertFalse(msg.contains("{"))

        val models = GeminiAgent.fallbackModels("gemini-3.5-flash-lite")
        assertEquals("gemini-3.5-flash-lite", models[0])
        assertEquals(3, models.size)
        assertEquals(models.size, models.distinct().size)
    }

    @Test
    fun geminiTtsParsesRetryAfterAndFormatsErrors() {
        val raw = """{"error":{"message":"Rate limit exceeded for model gemini-3.8-flash-lite-tts (limit: 10 requests per day on Free Tier). Please retry in 16h2m5s."}}"""
        val clean = GeminiVoiceSpeaker.formatTtsError(429, raw, "secret-key")
        assertTrue(clean.startsWith("HTTP 429:"))
        assertFalse(clean.contains("{"))
        assertEquals((16L * 3600L + 2L * 60L + 5L) * 1000L, GeminiVoiceSpeaker.parseRetryAfterMs(clean))
        assertEquals(60_000L, GeminiVoiceSpeaker.parseRetryAfterMs("Please retry in 12s."))
        assertEquals(30L * 60_000L, GeminiVoiceSpeaker.parseRetryAfterMs("limit exceeded per day on Free Tier"))
    }

    @Test
    fun updaterValidatesHttpsGitHubUrlsAndSha256() {
        assertTrue(
            GitHubAutoUpdater.isAllowedHttpsUrl(
                "https://github.com/stark-industries-anwin/anwin-fall-android/releases/download/android-latest/AnwinFall-Android.apk"
            )
        )
        assertFalse(GitHubAutoUpdater.isAllowedHttpsUrl("http://github.com/foo/bar.apk"))
        assertFalse(GitHubAutoUpdater.isAllowedHttpsUrl("https://evil.example.com/AnwinFall-Android.apk"))

        val digest = "0123456789abcdef".repeat(4)
        assertEquals(digest, GitHubAutoUpdater.parseSha256("${digest.uppercase()}  AnwinFall-Android.apk"))
        assertEquals("a1b2c3d4e5", GitHubAutoUpdater.extractCommitShaFromNotes("Automated build for commit a1b2c3d4e5."))
    }
}
