package com.anwinfall.android

import com.anwinfall.android.agent.ActionParser
import com.anwinfall.android.agent.AgentAction
import com.anwinfall.android.security.SafetyGuard
import com.anwinfall.android.update.GitHubAutoUpdater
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
