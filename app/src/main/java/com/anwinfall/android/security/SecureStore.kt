package com.anwinfall.android.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray

/**
 * Per-device encrypted storage backed by Android Keystore (AES-256).
 *
 * API keys are kept exclusively in EncryptedSharedPreferences and never written
 * to logs, backups, or plaintext XML.
 */
class SecureStore(context: Context) {
    private val appContext = context.applicationContext

    private val securePrefs: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            "anwin_fall_secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        null
    }

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("anwin_fall_settings", Context.MODE_PRIVATE)

    val isHardwareEncrypted: Boolean
        get() = securePrefs != null

    fun getApiKey(): String = securePrefs?.getString(KEY_API_KEY, "") ?: ""

    fun saveApiKey(key: String): Boolean {
        val target = securePrefs ?: return false
        val cleaned = key.trim()
        if (cleaned.isEmpty()) {
            target.edit().remove(KEY_API_KEY).apply()
        } else {
            target.edit().putString(KEY_API_KEY, cleaned).apply()
        }
        return true
    }

    fun clearApiKey() {
        securePrefs?.edit()?.remove(KEY_API_KEY)?.apply()
    }

    var model: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim().ifEmpty { DEFAULT_MODEL }).apply()

    var mode: String
        get() = prefs.getString(KEY_MODE, MODE_DRY_RUN) ?: MODE_DRY_RUN
        set(value) {
            if (value in VALID_MODES) prefs.edit().putString(KEY_MODE, value).apply()
        }

    var speakReplies: Boolean
        get() = prefs.getBoolean(KEY_SPEAK, true)
        set(value) = prefs.edit().putBoolean(KEY_SPEAK, value).apply()

    var useGeminiVoice: Boolean
        get() = prefs.getBoolean(KEY_USE_GEMINI_VOICE, true)
        set(value) = prefs.edit().putBoolean(KEY_USE_GEMINI_VOICE, value).apply()

    var geminiVoice: String
        get() {
            val v = prefs.getString(KEY_GEMINI_VOICE, DEFAULT_VOICE) ?: DEFAULT_VOICE
            return if (v.equals("Fola", ignoreCase = true) || v.isBlank()) DEFAULT_VOICE else v
        }
        set(value) = prefs.edit().putString(KEY_GEMINI_VOICE, value.trim().ifEmpty { DEFAULT_VOICE }).apply()

    var continuousVoice: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS_VOICE, true)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS_VOICE, value).apply()

    var guardSensitiveApps: Boolean
        get() = prefs.getBoolean(KEY_GUARD_SENSITIVE, true)
        set(value) = prefs.edit().putBoolean(KEY_GUARD_SENSITIVE, value).apply()

    var autoApproveSafe: Boolean
        get() = prefs.getBoolean(KEY_AUTO_APPROVE, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_APPROVE, value).apply()

    var sendScreenshots: Boolean
        get() = prefs.getBoolean(KEY_SEND_SCREENSHOTS, true)
        set(value) = prefs.edit().putBoolean(KEY_SEND_SCREENSHOTS, value).apply()

    var autoUpdate: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UPDATE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_UPDATE, value).apply()

    var overlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_OVERLAY, value).apply()

    var maxTurns: Int
        get() = prefs.getInt(KEY_MAX_TURNS, 15).coerceIn(1, 40)
        set(value) = prefs.edit().putInt(KEY_MAX_TURNS, value.coerceIn(1, 40)).apply()

    fun getMemories(): List<String> {
        val raw = prefs.getString(KEY_MEMORIES, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addMemory(note: String): Boolean {
        val cleaned = note.trim().take(240)
        if (cleaned.isEmpty()) return false
        if (SafetyGuard.looksLikeSecret(cleaned)) return false
        val current = getMemories().toMutableList()
        if (cleaned !in current) {
            current.add(cleaned)
            saveMemories(current.takeLast(50))
        }
        return true
    }

    fun removeMemory(note: String) {
        saveMemories(getMemories().filterNot { it == note })
    }

    fun clearMemories() {
        prefs.edit().putString(KEY_MEMORIES, "[]").apply()
    }

    private fun saveMemories(list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(KEY_MEMORIES, arr.toString()).apply()
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        val MODEL_PRESETS = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
        )

        const val DEFAULT_VOICE = "Kore"
        val VOICE_PRESETS = listOf("Kore", "Sulafat", "Puck", "Aoede", "Charon")

        const val MODE_DRY_RUN = "dry-run"
        const val MODE_GUIDE = "guide"
        const val MODE_CONTROL = "control"
        val VALID_MODES = setOf(MODE_DRY_RUN, MODE_GUIDE, MODE_CONTROL)

        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_MODEL = "model"
        private const val KEY_MODE = "mode"
        private const val KEY_SPEAK = "speak_replies"
        private const val KEY_USE_GEMINI_VOICE = "use_gemini_voice"
        private const val KEY_GEMINI_VOICE = "gemini_voice"
        private const val KEY_CONTINUOUS_VOICE = "continuous_voice"
        private const val KEY_GUARD_SENSITIVE = "guard_sensitive_apps"
        private const val KEY_AUTO_APPROVE = "auto_approve_safe"
        private const val KEY_SEND_SCREENSHOTS = "send_screenshots"
        private const val KEY_AUTO_UPDATE = "auto_update"
        private const val KEY_OVERLAY = "overlay_enabled"
        private const val KEY_MAX_TURNS = "max_turns"
        private const val KEY_MEMORIES = "memories_json"
    }
}
