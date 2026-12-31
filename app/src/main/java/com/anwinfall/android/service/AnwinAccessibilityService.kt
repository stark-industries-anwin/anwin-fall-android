package com.anwinfall.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.security.SafetyGuard
import com.anwinfall.android.security.SecureStore
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume

data class ScreenSnapshot(
    val foregroundPackage: String,
    val blockedSensitive: Boolean,
    val uiSummary: String,
    val screenshotBase64Jpeg: String?,
)

/**
 * Accessibility bridge enabling guarded screen reading, API 30+ screenshots,
 * touch gestures, non-password text entry, global navigation, and app launch.
 */
class AnwinAccessibilityService : AccessibilityService() {
    private val shotPool = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SecureStore

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = SecureStore(this)
        active = this
        AppState.update { it.copy(accessibilityConnected = true) }
        AppState.log("Accessibility ready.", LogLevel.OK)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Window state is read on demand when an assistant turn runs.
    }

    override fun onInterrupt() {
        AppState.log("Accessibility interrupted.", LogLevel.WARN)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (active === this) active = null
        AppState.update { it.copy(accessibilityConnected = false) }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (active === this) active = null
        AppState.update { it.copy(accessibilityConnected = false) }
        super.onDestroy()
    }

    suspend fun readScreen(withScreenshot: Boolean): ScreenSnapshot =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val root = rootInActiveWindow
            val pkg = root?.packageName?.toString().orEmpty()
            val guardOn = ::prefs.isInitialized && prefs.guardSensitiveApps
            if (guardOn && SafetyGuard.isSensitivePackage(pkg)) {
                return@withContext ScreenSnapshot(
                    foregroundPackage = pkg,
                    blockedSensitive = true,
                    uiSummary = "APP=$pkg [HIDDEN by password/banking guard]",
                    screenshotBase64Jpeg = null,
                )
            }

            val dm = resources.displayMetrics
            val builder = StringBuilder()
            builder.append("APP=").append(pkg.ifEmpty { "unknown" }).append('\n')
            builder.append("DISPLAY=").append(dm.widthPixels).append('x').append(dm.heightPixels).append('\n')
            if (root != null) {
                val counter = IntArray(1)
                collectNodes(root, 0, dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1), counter, builder)
            } else {
                builder.append("(empty accessibility window)\n")
            }

            val image = if (withScreenshot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                grabJpegBase64()
            } else {
                null
            }
            ScreenSnapshot(
                foregroundPackage = pkg,
                blockedSensitive = false,
                uiSummary = builder.toString().take(5500),
                screenshotBase64Jpeg = image,
            )
        }

    fun listInstalledAppLabels(limit: Int = 200): List<String> {
        val now = System.currentTimeMillis()
        if (cachedApps.isNotEmpty() && now - cachedAppsAtMs < 60_000L) {
            return cachedApps.take(limit)
        }
        return try {
            val pm = packageManager
            val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val entries = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, 0)
            }
            val names = entries
                .map { it.loadLabel(pm).toString().trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
            cachedApps = names
            cachedAppsAtMs = now
            names.take(limit)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private var cachedApps: List<String> = emptyList()
    private var cachedAppsAtMs: Long = 0L

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        depth: Int,
        screenW: Int,
        screenH: Int,
        seen: IntArray,
        out: StringBuilder,
    ) {
        if (node == null || depth > 10 || seen[0] >= 70) return
        val secret = node.isPassword
        val label = if (secret) "[HIDDEN]" else node.text?.toString()?.trim().orEmpty()
        val desc = if (secret) "" else node.contentDescription?.toString()?.trim().orEmpty()
        val keep = node.isClickable || node.isEditable || node.isScrollable || label.isNotEmpty() || desc.isNotEmpty()
        if (keep) {
            seen[0]++
            val box = Rect()
            node.getBoundsInScreen(box)
            val nx = ((box.centerX() * 1000f) / screenW).toInt().coerceIn(0, 1000)
            val ny = ((box.centerY() * 1000f) / screenH).toInt().coerceIn(0, 1000)
            val kind = node.className?.toString()?.substringAfterLast('.') ?: "Node"
            out.append("* ").append(kind).append(" (").append(nx).append(',').append(ny).append(')')
            if (node.isClickable) out.append(" tap")
            if (node.isEditable) out.append(" input")
            if (node.isScrollable) out.append(" scroll")
            if (label.isNotEmpty()) out.append(" text=\"").append(label.replace("\n", " ").take(60)).append('"')
            if (desc.isNotEmpty() && desc != label) out.append(" desc=\"").append(desc.replace("\n", " ").take(48)).append('"')
            out.append('\n')
        }
        for (idx in 0 until node.childCount) {
            if (seen[0] >= 70) return
            collectNodes(node.getChild(idx), depth + 1, screenW, screenH, seen, out)
        }
    }

    private suspend fun grabJpegBase64(): String? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                shotPool,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val encoded = try {
                            val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                            val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            result.hardwareBuffer.close()
                            if (copy == null) null else encodeBitmap(copy)
                        } catch (_: Exception) {
                            null
                        }
                        if (cont.isActive) cont.resume(encoded)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    private fun encodeBitmap(raw: Bitmap): String {
        val longest = maxOf(raw.width, raw.height)
        val scaled = if (longest > 512) {
            val scale = 512f / longest
            Bitmap.createScaledBitmap(
                raw,
                (raw.width * scale).toInt().coerceAtLeast(1),
                (raw.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            raw
        }
        val stream = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 50, stream)
        if (scaled !== raw) scaled.recycle()
        raw.recycle()
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }

    private fun mapCoord(nx: Float, ny: Float): Pair<Float, Float> {
        val dm = resources.displayMetrics
        return (nx / 1000f).coerceIn(0.01f, 0.99f) * dm.widthPixels to
            (ny / 1000f).coerceIn(0.01f, 0.99f) * dm.heightPixels
    }

    suspend fun tapAt(nx: Float, ny: Float): Boolean = runGesture(
        Path().apply {
            val (px, py) = mapCoord(nx, ny)
            moveTo(px, py)
        },
        65L,
    )

    suspend fun swipeLine(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean = runGesture(
        Path().apply {
            val (sx, sy) = mapCoord(x1, y1)
            val (ex, ey) = mapCoord(x2, y2)
            moveTo(sx, sy)
            lineTo(ex, ey)
        },
        ms.coerceIn(120L, 1800L),
    )

    private suspend fun runGesture(path: Path, duration: Long): Boolean = suspendCancellableCoroutine { cont ->
        val desc = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()
        val accepted = dispatchGesture(
            desc,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null,
        )
        if (!accepted && cont.isActive) cont.resume(false)
    }

    fun enterText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
        if (target.isPassword) {
            AppState.log("Password field protected; text entry blocked.", LogLevel.WARN)
            return false
        }
        val payload = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, payload)
    }

    private fun findEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && !node.isPassword) return node
        for (i in 0 until node.childCount) {
            findEditable(node.getChild(i))?.let { return it }
        }
        return null
    }

    fun globalKey(key: String): Boolean = when (key.lowercase()) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents", "apps" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        else -> false
    }

    fun openApp(nameOrPkg: String): String? {
        val raw = nameOrPkg.trim().lowercase()
        if (raw.isEmpty()) return null
        val compact = raw.replace(Regex("[^a-z0-9]"), "")
        val aliasPkg = when (compact) {
            "playstore", "googleplay", "googleplaystore" -> "com.android.vending"
            "youtube" -> "com.google.android.youtube"
            "chrome", "googlechrome" -> "com.android.chrome"
            "gmail" -> "com.google.android.gm"
            "maps", "googlemaps" -> "com.google.android.apps.maps"
            "whatsapp" -> "com.whatsapp"
            "facebook", "fb" -> "com.facebook.katana"
            "facebooklite", "fblite" -> "com.facebook.lite"
            "instagram", "insta" -> "com.instagram.android"
            "telegram" -> "org.telegram.messenger"
            "snapchat" -> "com.snapchat.android"
            "spotify" -> "com.spotify.music"
            "twitter", "x" -> "com.twitter.android"
            "netflix" -> "com.netflix.mediaclient"
            "amazon" -> "in.amazon.mShop.android.shopping"
            "flipkart" -> "com.flipkart.android"
            "swiggy" -> "in.swiggy.android"
            "zomato" -> "com.application.zomato"
            "uber" -> "com.ubercab"
            "settings" -> "com.android.settings"
            else -> null
        }
        val pm = packageManager
        val probe = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val entries = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(probe, 0)
        }
        val candidates = entries.map { info ->
            val label = info.loadLabel(pm).toString().trim()
            val labelLow = label.lowercase()
            val labelCompact = labelLow.replace(Regex("[^a-z0-9]"), "")
            val pkgLow = info.activityInfo.packageName.lowercase()
            Triple(info, label, Triple(labelLow, labelCompact, pkgLow))
        }
        val picked = (aliasPkg?.let { target -> candidates.firstOrNull { it.third.third == target } })
            ?: candidates.firstOrNull { it.third.first == raw || it.third.third == raw || it.third.second == compact }
            ?: candidates.firstOrNull { it.third.first.contains(raw) || it.third.second.contains(compact) || it.third.third.contains(raw) }
            ?: candidates.firstOrNull { it.third.second.length >= 4 && compact.contains(it.third.second) }
            ?: return null

        val pkg = picked.first.activityInfo.packageName
        if (::prefs.isInitialized && prefs.guardSensitiveApps && SafetyGuard.isSensitivePackage(pkg)) {
            AppState.log("Sensitive app launch blocked: $pkg", LogLevel.WARN)
            return null
        }
        val launch = pm.getLaunchIntentForPackage(pkg)?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) } ?: return null
        startActivity(launch)
        return picked.second
    }

    companion object {
        @Volatile
        var active: AnwinAccessibilityService? = null
            private set
    }
}
