package com.anwinfall.android.security

/**
 * Pure-Kotlin safety & privacy policy shared by the AccessibilityService,
 * GeminiAgent, and unit tests.
 */
object SafetyGuard {
    private val SENSITIVE_PACKAGE_TOKENS = listOf(
        "bitwarden",
        "1password",
        "agilebits",
        "lastpass",
        "keepass",
        "dashlane",
        "nordpass",
        "enpass",
        "proton.android.pass",
        "authy",
        "authenticator",
        "walletnfcrel",
        "paisa.user",
        "phonepe",
        "paytm",
        "bhim",
        "cred.club",
        "banking",
        "yono",
        "icici",
        "hdfc",
        "axisbank",
        "kotak",
        "netbanking",
        "venmo",
        "paypal",
        "cashapp",
        "robinhood",
        "binance",
        "coinbase",
    )

    private val CRITICAL_ACTION_KEYWORDS = listOf(
        "pay",
        "payment",
        "upi",
        "send money",
        "transfer",
        "checkout",
        "place order",
        "buy now",
        "purchase",
        "confirm order",
        "uninstall",
        "factory reset",
        "erase all",
        "delete account",
        "delete permanently",
        "password",
        "passcode",
        "biometric",
        "fingerprint",
        "security",
        "send sms",
        "send message",
        "send email",
        "call ",
        "dial ",
    )

    private val GEMINI_KEY_RE = Regex("""AIza[0-9A-Za-z_\-]{12,}""")
    private val OPENAI_KEY_RE = Regex("""\bsk-[0-9A-Za-z_\-]{12,}""")
    private val BEARER_RE = Regex("""(?i)Bearer\s+[0-9A-Za-z._\-]{12,}""")

    fun isSensitivePackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase() ?: return false
        if (pkg.isEmpty()) return false
        return SENSITIVE_PACKAGE_TOKENS.any { token -> pkg.contains(token) }
    }

    fun looksLikeSecret(text: String): Boolean {
        return GEMINI_KEY_RE.containsMatchIn(text) ||
            OPENAI_KEY_RE.containsMatchIn(text) ||
            BEARER_RE.containsMatchIn(text)
    }

    fun redactSecrets(text: String, activeApiKey: String = ""): String {
        var out = text
        val key = activeApiKey.trim()
        if (key.length >= 8) {
            out = out.replace(key, "[REDACTED]")
        }
        out = GEMINI_KEY_RE.replace(out, "[REDACTED]")
        out = OPENAI_KEY_RE.replace(out, "[REDACTED]")
        out = BEARER_RE.replace(out, "Bearer [REDACTED]")
        return out
    }

    /**
     * Return a human-readable confirmation reason when an action looks sensitive
     * (payments, passwords, uninstalls, messaging, calls), or null if ordinary.
     */
    fun criticalReason(action: String, text: String = "", thought: String = "", uiContext: String = ""): String? {
        if (action == "ask_confirm") {
            return text.ifBlank { thought.ifBlank { "Please confirm this action." } }
        }
        val combined = "$action $text $thought".lowercase()
        val matched = CRITICAL_ACTION_KEYWORDS.firstOrNull { kw -> combined.contains(kw) }
        if (matched != null) {
            return "Sensitive action detected ($matched): ${thought.ifBlank { "$action $text" }.take(140)}"
        }
        if (action == "tap" && uiContext.lowercase().let { it.contains("pay now") || it.contains("uninstall") || it.contains("place order") }) {
            return "This tap may perform a critical action."
        }
        return null
    }
}
