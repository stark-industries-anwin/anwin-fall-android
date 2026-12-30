package com.anwinfall.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.anwinfall.android.MainActivity
import com.anwinfall.android.R
import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.security.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service hosting the compact draggable Anwin Fall floating pill
 * (with a direct × close button) and a persistent notification with Stop/Hide.
 *
 * Only reacts to status/mode changes (distinctUntilChanged) so high-frequency
 * mic RMS updates never spam NotificationManager or stall the UI thread.
 */
class OverlayHudService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var hudView: View? = null
    private var dotView: View? = null
    private var statusView: TextView? = null
    private var micBtn: TextView? = null
    private var stopBtn: TextView? = null

    @Volatile
    private var isStopping = false

    private data class HudSnapshot(
        val statusText: String,
        val statusTone: LogLevel,
        val isListening: Boolean,
        val isRunning: Boolean,
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForeground(NOTIF_ID, buildNotification("Ready"))
        if (!SecureStore(this).overlayEnabled) {
            isStopping = true
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (Settings.canDrawOverlays(this)) {
            attachFloatingPill()
        }
        observeState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_TASK -> AppState.triggerStopTask()
            ACTION_TOGGLE_MIC -> AppState.triggerToggleVoice()
            ACTION_HIDE -> {
                hideAndStop(notifyDismiss = true)
                return START_NOT_STICKY
            }
            else -> {
                if (!SecureStore(this).overlayEnabled) {
                    hideAndStop(notifyDismiss = false)
                    return START_NOT_STICKY
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun hideAndStop(notifyDismiss: Boolean) {
        if (isStopping) return
        isStopping = true
        hudView?.visibility = View.GONE
        detachFloatingPill()
        serviceScope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (notifyDismiss) {
            AppState.triggerDismissOverlay()
        }
        stopSelf()
    }

    override fun onDestroy() {
        isStopping = true
        serviceScope.cancel()
        detachFloatingPill()
        super.onDestroy()
    }

    private fun observeState() {
        serviceScope.launch {
            AppState.state
                .map { HudSnapshot(it.statusText, it.statusTone, it.isListening, it.isRunning) }
                .distinctUntilChanged()
                .collect { snap ->
                    if (isStopping) return@collect
                    val accent = when (snap.statusTone) {
                        LogLevel.OK -> Color.parseColor("#22C55E")
                        LogLevel.WARN -> Color.parseColor("#F59E0B")
                        LogLevel.ERR -> Color.parseColor("#EF4444")
                        LogLevel.SAY -> Color.parseColor("#38BDF8")
                        LogLevel.INFO -> Color.parseColor("#94A3B8")
                    }
                    dotView?.background = roundedShape(accent, 99f, 0, Color.TRANSPARENT)
                    statusView?.text = snap.statusText.take(12)
                    micBtn?.apply {
                        text = if (snap.isListening) "ON" else "Mic"
                        background = roundedShape(
                            if (snap.isListening) Color.parseColor("#22C55E") else Color.parseColor("#172033"),
                            14f,
                            0,
                            Color.TRANSPARENT
                        )
                        setTextColor(if (snap.isListening) Color.parseColor("#052E16") else Color.parseColor("#F1F5F9"))
                    }
                    stopBtn?.visibility = if (snap.isRunning || snap.isListening) View.VISIBLE else View.GONE
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIF_ID, buildNotification(snap.statusText))
                }
        }
    }

    private fun attachFloatingPill() {
        if (hudView != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(5), dp(6), dp(5))
            background = roundedShape(Color.parseColor("#E6111827"), dp(18).toFloat(), dp(1), Color.parseColor("#38BDF8"))
        }

        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
            background = roundedShape(Color.parseColor("#94A3B8"), 99f, 0, Color.TRANSPARENT)
        }
        val status = TextView(this).apply {
            text = "Idle"
            textSize = 11f
            setTextColor(Color.parseColor("#F1F5F9"))
            setPadding(0, 0, dp(7), 0)
        }
        val mic = TextView(this).apply {
            text = "Mic"
            textSize = 10f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setTextColor(Color.parseColor("#F1F5F9"))
            background = roundedShape(Color.parseColor("#172033"), dp(12).toFloat(), 0, Color.TRANSPARENT)
            setOnClickListener { AppState.triggerToggleVoice() }
        }
        val stop = TextView(this).apply {
            text = "Stop"
            textSize = 10f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setTextColor(Color.WHITE)
            background = roundedShape(Color.parseColor("#EF4444"), dp(12).toFloat(), 0, Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(4) }
            visibility = View.GONE
            setOnClickListener { AppState.triggerStopTask() }
        }
        val close = TextView(this).apply {
            text = "✕"
            textSize = 11f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setTextColor(Color.parseColor("#E2E8F0"))
            background = roundedShape(Color.parseColor("#1E293B"), dp(12).toFloat(), 0, Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(5) }
            contentDescription = "Remove overlay"
            setOnClickListener { hideAndStop(notifyDismiss = true) }
        }

        root.addView(dot)
        root.addView(status)
        root.addView(mic)
        root.addView(stop)
        root.addView(close)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = dp(12)
            y = dp(104)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (kotlin.math.abs(dx) > 6f || kotlin.math.abs(dy) > 6f) {
                        moved = true
                        params.x = (startX - dx).toInt()
                        params.y = (startY - dy).toInt()
                        try {
                            wm.updateViewLayout(root, params)
                        } catch (_: Exception) {
                            // Ignore transient detach during close.
                        }
                    }
                    moved
                }

                else -> false
            }
        }

        dotView = dot
        statusView = status
        micBtn = mic
        stopBtn = stop
        hudView = root
        try {
            wm.addView(root, params)
        } catch (_: Exception) {
            hudView = null
        }
    }

    private fun detachFloatingPill() {
        val view = hudView ?: return
        try {
            windowManager?.removeViewImmediate(view)
        } catch (_: Exception) {
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
                // View may already be detached.
            }
        }
        hudView = null
    }

    private fun roundedShape(fill: Int, radius: Float, strokeW: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius
            if (strokeW > 0) setStroke(strokeW, strokeColor)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Anwin Fall Assistant", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(status: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayHudService::class.java).setAction(ACTION_STOP_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val micIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, OverlayHudService::class.java).setAction(ACTION_TOGGLE_MIC),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hideIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, OverlayHudService::class.java).setAction(ACTION_HIDE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Anwin Fall")
            .setContentText(status)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Mic", micIntent)
            .addAction(0, "Stop", stopIntent)
            .addAction(0, "Hide HUD", hideIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "anwin_fall_hud"
        private const val NOTIF_ID = 4107
        const val ACTION_STOP_TASK = "com.anwinfall.android.STOP_TASK"
        const val ACTION_TOGGLE_MIC = "com.anwinfall.android.TOGGLE_MIC"
        const val ACTION_HIDE = "com.anwinfall.android.HIDE_HUD"

        fun start(context: Context) {
            val intent = Intent(context, OverlayHudService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayHudService::class.java))
        }
    }
}
