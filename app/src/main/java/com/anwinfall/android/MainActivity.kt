package com.anwinfall.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.anwinfall.android.agent.GeminiAgent
import com.anwinfall.android.data.AppState
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.data.StagedUpdate
import com.anwinfall.android.security.SecureStore
import com.anwinfall.android.service.AnwinAccessibilityService
import com.anwinfall.android.service.OverlayHudService
import com.anwinfall.android.service.VoiceController
import com.anwinfall.android.ui.AnwinFallScreen
import com.anwinfall.android.ui.AnwinFallTheme
import com.anwinfall.android.ui.ScreenCallbacks
import com.anwinfall.android.update.GitHubAutoUpdater
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var store: SecureStore
    private lateinit var voice: VoiceController
    private lateinit var agent: GeminiAgent
    private var pendingInstallAfterPerm: StagedUpdate? = null

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micOk = results[Manifest.permission.RECORD_AUDIO] == true
        if (micOk) {
            AppState.log("Microphone permission granted.", LogLevel.OK)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = (application as AnwinFallApp).store
        voice = VoiceController(this, store) { spoken ->
            runGoal(spoken)
        }
        agent = GeminiAgent(store) { reply ->
            voice.speak(reply)
        }

        AppState.bindCallbacks(
            onToggleVoice = { toggleVoice() },
            onStopTask = { stopAll() },
            onDismissOverlay = {
                store.overlayEnabled = false
                AppState.update { it.copy(overlayEnabled = false) }
                OverlayHudService.stop(this)
                AppState.log("Overlay controller removed (re-enable in Voice & AI).", LogLevel.INFO)
            },
        )

        if (store.overlayEnabled && Settings.canDrawOverlays(this)) {
            OverlayHudService.start(this)
        } else {
            OverlayHudService.stop(this)
        }

        if (store.autoUpdate) {
            checkUpdates(manual = false)
        }

        setContent {
            AnwinFallTheme {
                val ui by AppState.state.collectAsState()
                AnwinFallScreen(
                    ui = ui,
                    store = store,
                    callbacks = ScreenCallbacks(
                        onRunGoal = ::runGoal,
                        onStop = ::stopAll,
                        onToggleVoice = ::toggleVoice,
                        onClearLogs = { AppState.clearLogs() },
                        onSaveApiKey = { key ->
                            val saved = store.saveApiKey(key)
                            voice.resetTtsCooldowns()
                            AppState.update { it.copy(hasApiKey = store.getApiKey().isNotBlank()) }
                            if (saved) {
                                AppState.log("API key saved securely in Android Keystore.", LogLevel.OK)
                            } else {
                                AppState.log("Hardware Keystore unavailable; key was not saved.", LogLevel.WARN)
                            }
                        },
                        onClearApiKey = {
                            store.clearApiKey()
                            voice.resetTtsCooldowns()
                            AppState.update { it.copy(hasApiKey = false) }
                            AppState.log("API key removed.", LogLevel.INFO)
                        },
                        onSetModel = { m ->
                            store.model = m
                            AppState.update { it.copy(activeModel = store.model) }
                        },
                        onSetMode = { mode ->
                            store.mode = mode
                            AppState.update { it.copy(activeMode = store.mode) }
                            AppState.log("Mode switched to $mode.", LogLevel.INFO)
                        },
                        onSetSpeak = { store.speakReplies = it },
                        onSetUseGeminiVoice = { store.useGeminiVoice = it },
                        onSetGeminiVoice = { store.geminiVoice = it },
                        onSetContinuousVoice = { store.continuousVoice = it },
                        onSetGuardSensitive = { store.guardSensitiveApps = it },
                        onSetAutoApprove = { store.autoApproveSafe = it },
                        onSetSendScreenshots = { store.sendScreenshots = it },
                        onSetAutoUpdate = { store.autoUpdate = it },
                        onSetOverlay = { enabled ->
                            store.overlayEnabled = enabled
                            AppState.update { it.copy(overlayEnabled = enabled) }
                            if (enabled) OverlayHudService.start(this) else OverlayHudService.stop(this)
                        },
                        onOpenAccessibilitySettings = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenOverlaySettings = {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        },
                        onRequestMicPermission = ::requestRuntimePermissions,
                        onAddMemory = { note ->
                            val ok = store.addMemory(note)
                            AppState.update { it.copy(memoryCount = store.getMemories().size) }
                            AppState.log(
                                if (ok) "Memory saved." else "Refused empty or secret-like memory note.",
                                if (ok) LogLevel.OK else LogLevel.WARN
                            )
                        },
                        onRemoveMemory = { note ->
                            store.removeMemory(note)
                            AppState.update { it.copy(memoryCount = store.getMemories().size) }
                        },
                        onClearMemories = {
                            store.clearMemories()
                            AppState.update { it.copy(memoryCount = 0) }
                            AppState.log("Cleared persistent memories.", LogLevel.INFO)
                        },
                        onCheckUpdates = { checkUpdates(manual = true) },
                        onInstallUpdate = ::installUpdate,
                        onDismissUpdate = { AppState.update { it.copy(stagedUpdate = null) } },
                    ),
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppState.update {
            it.copy(
                accessibilityConnected = AnwinAccessibilityService.active != null,
                overlayGranted = Settings.canDrawOverlays(this),
                overlayEnabled = store.overlayEnabled,
                hasApiKey = store.getApiKey().isNotBlank(),
                activeModel = store.model,
                activeMode = store.mode,
                memoryCount = store.getMemories().size,
            )
        }
        if (!store.overlayEnabled) {
            OverlayHudService.stop(this)
        }
        val queued = pendingInstallAfterPerm
        if (queued != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && packageManager.canRequestPackageInstalls()) {
            pendingInstallAfterPerm = null
            installUpdate(queued)
        }
    }

    override fun onDestroy() {
        voice.shutdown()
        agent.cancel()
        super.onDestroy()
    }

    private fun runGoal(goal: String) {
        if (AppState.state.value.isRunning) {
            AppState.log("A task is already running. Tap Stop first.", LogLevel.WARN)
            return
        }
        voice.pauseForAgent()
        val job = lifecycleScope.launch {
            try {
                agent.runGoal(goal)
            } finally {
                voice.onAgentFinished()
            }
        }
        agent.attachJob(job)
    }

    private fun stopAll() {
        voice.stop()
        agent.cancel()
    }

    private fun toggleVoice() {
        if (voice.isListening()) {
            voice.stop()
            if (!AppState.state.value.isRunning) AppState.setStatus("Idle", LogLevel.INFO)
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            requestRuntimePermissions()
            AppState.log("Grant Microphone permission, then tap Talk again.", LogLevel.WARN)
            return
        }
        voice.start(continuous = store.continuousVoice)
    }

    private fun requestRuntimePermissions() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permLauncher.launch(wanted.toTypedArray())
    }

    private fun checkUpdates(manual: Boolean) {
        AppState.update { it.copy(updateStatus = "Checking GitHub...") }
        lifecycleScope.launch {
            try {
                val update = GitHubAutoUpdater.checkAndDownload(this@MainActivity)
                if (update != null) {
                    AppState.update {
                        it.copy(
                            stagedUpdate = update,
                            updateStatus = "Update ready: ${update.version}",
                        )
                    }
                    AppState.log("Downloaded verified update ${update.version}. Tap Install in the banner.", LogLevel.OK)
                } else {
                    AppState.update { it.copy(updateStatus = "Up to date") }
                    if (manual) AppState.log("Anwin Fall Android is up to date.", LogLevel.OK)
                }
            } catch (exc: Exception) {
                AppState.update { it.copy(updateStatus = "Check failed") }
                if (manual) AppState.log("Update check failed: ${exc.message}", LogLevel.WARN)
            }
        }
    }

    private fun installUpdate(update: StagedUpdate) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingInstallAfterPerm = update
            Toast.makeText(
                this,
                "Allow 'Install from this source', then press Back to install.",
                Toast.LENGTH_LONG
            ).show()
            AppState.log("Enable 'Install from this source' for Anwin Fall, then press Back.", LogLevel.WARN)
        }
        try {
            GitHubAutoUpdater.launchInstaller(this, update)
        } catch (exc: Exception) {
            Toast.makeText(this, "Install failed: ${exc.message}", Toast.LENGTH_LONG).show()
            AppState.log("Could not launch installer: ${exc.message}", LogLevel.ERR)
        }
    }
}
