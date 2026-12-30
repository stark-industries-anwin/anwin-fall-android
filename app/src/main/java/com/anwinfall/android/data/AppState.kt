package com.anwinfall.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel { INFO, OK, WARN, ERR, SAY }

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val message: String,
    val level: LogLevel,
)

data class PendingConfirmation(
    val title: String,
    val reason: String,
    val deferred: CompletableDeferred<Boolean>,
)

data class StagedUpdate(
    val version: String,
    val sha256: String,
    val notes: String,
    val apkPath: String,
)

data class UiState(
    val statusText: String = "Idle",
    val statusTone: LogLevel = LogLevel.INFO,
    val isRunning: Boolean = false,
    val isListening: Boolean = false,
    val micRms: Float = 0f,
    val activeModel: String = "gemini-2.5-flash",
    val activeMode: String = "dry-run",
    val hasApiKey: Boolean = false,
    val hardwareEncrypted: Boolean = true,
    val accessibilityConnected: Boolean = false,
    val overlayGranted: Boolean = false,
    val overlayEnabled: Boolean = true,
    val memoryCount: Int = 0,
    val logs: List<LogEntry> = emptyList(),
    val pendingConfirmation: PendingConfirmation? = null,
    val stagedUpdate: StagedUpdate? = null,
    val updateStatus: String = "Up to date",
)

object AppState {
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var onToggleVoiceCallback: (() -> Unit)? = null
    private var onStopTaskCallback: (() -> Unit)? = null
    private var onDismissOverlayCallback: (() -> Unit)? = null

    fun bindCallbacks(
        onToggleVoice: () -> Unit,
        onStopTask: () -> Unit,
        onDismissOverlay: () -> Unit = {},
    ) {
        onToggleVoiceCallback = onToggleVoice
        onStopTaskCallback = onStopTask
        onDismissOverlayCallback = onDismissOverlay
    }

    fun triggerToggleVoice() {
        onToggleVoiceCallback?.invoke()
    }

    fun triggerStopTask() {
        onStopTaskCallback?.invoke()
    }

    fun triggerDismissOverlay() {
        onDismissOverlayCallback?.invoke()
    }

    fun update(transform: (UiState) -> UiState) {
        _state.update(transform)
    }

    fun setStatus(text: String, tone: LogLevel = LogLevel.INFO) {
        _state.update { it.copy(statusText = text, statusTone = tone) }
    }

    private val nextLogId = AtomicLong(1L)

    fun log(message: String, level: LogLevel = LogLevel.INFO) {
        val entry = LogEntry(
            id = nextLogId.getAndIncrement(),
            timestamp = timeFmt.format(Date()),
            message = message,
            level = level
        )
        _state.update { current ->
            current.copy(logs = (current.logs + entry).takeLast(250))
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }
}
