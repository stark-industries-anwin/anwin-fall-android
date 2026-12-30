package com.anwinfall.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anwinfall.android.BuildConfig
import com.anwinfall.android.R
import com.anwinfall.android.data.LogLevel
import com.anwinfall.android.data.StagedUpdate
import com.anwinfall.android.data.UiState
import com.anwinfall.android.security.SecureStore

data class ScreenCallbacks(
    val onRunGoal: (String) -> Unit,
    val onStop: () -> Unit,
    val onToggleVoice: () -> Unit,
    val onClearLogs: () -> Unit,
    val onSaveApiKey: (String) -> Unit,
    val onClearApiKey: () -> Unit,
    val onSetModel: (String) -> Unit,
    val onSetMode: (String) -> Unit,
    val onSetSpeak: (Boolean) -> Unit,
    val onSetUseGeminiVoice: (Boolean) -> Unit,
    val onSetGeminiVoice: (String) -> Unit,
    val onSetContinuousVoice: (Boolean) -> Unit,
    val onSetGuardSensitive: (Boolean) -> Unit,
    val onSetAutoApprove: (Boolean) -> Unit,
    val onSetSendScreenshots: (Boolean) -> Unit,
    val onSetAutoUpdate: (Boolean) -> Unit,
    val onSetOverlay: (Boolean) -> Unit,
    val onOpenAccessibilitySettings: () -> Unit,
    val onOpenOverlaySettings: () -> Unit,
    val onRequestMicPermission: () -> Unit,
    val onAddMemory: (String) -> Unit,
    val onRemoveMemory: (String) -> Unit,
    val onClearMemories: () -> Unit,
    val onCheckUpdates: () -> Unit,
    val onInstallUpdate: (StagedUpdate) -> Unit,
    val onDismissUpdate: () -> Unit,
)

@Composable
fun AnwinFallScreen(
    ui: UiState,
    store: SecureStore,
    callbacks: ScreenCallbacks,
) {
    var tabIndex by remember { mutableIntStateOf(0) }
    var promptText by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf(store.getApiKey()) }
    var keyVisible by remember { mutableStateOf(false) }
    var modelInput by remember { mutableStateOf(store.model) }
    var speakEnabled by remember { mutableStateOf(store.speakReplies) }
    var useGeminiVoice by remember { mutableStateOf(store.useGeminiVoice) }
    var geminiVoice by remember { mutableStateOf(store.geminiVoice) }
    var continuousEnabled by remember { mutableStateOf(store.continuousVoice) }
    var guardEnabled by remember { mutableStateOf(store.guardSensitiveApps) }
    var autoApprove by remember { mutableStateOf(store.autoApproveSafe) }
    var sendShots by remember { mutableStateOf(store.sendScreenshots) }
    var autoUpdate by remember { mutableStateOf(store.autoUpdate) }
    var memories by remember { mutableStateOf(store.getMemories()) }
    var newMemory by remember { mutableStateOf("") }
    var promptedUpdateVersion by remember { mutableStateOf<String?>(null) }

    // One-time popup prompt when a new verified update finishes downloading.
    ui.stagedUpdate?.let { upd ->
        if (promptedUpdateVersion != upd.version) {
            AlertDialog(
                onDismissRequest = { promptedUpdateVersion = upd.version },
                containerColor = StudioColors.Card,
                title = { Text("Update Ready (${upd.version})", color = StudioColors.Text, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "A new verified version of Anwin Fall was downloaded from GitHub.\n\n" +
                            "Your settings, API key, and memories will be preserved.\n" +
                            "Install now?",
                        color = StudioColors.Muted,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            promptedUpdateVersion = upd.version
                            callbacks.onInstallUpdate(upd)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                    ) { Text("Install Now") }
                },
                dismissButton = {
                    OutlinedButton(onClick = { promptedUpdateVersion = upd.version }) {
                        Text("Later", color = StudioColors.Text)
                    }
                },
            )
        }
    }

    // Confirmation dialog for sensitive/unapproved actions.
    ui.pendingConfirmation?.let { req ->
        AlertDialog(
            onDismissRequest = { req.deferred.complete(false) },
            containerColor = StudioColors.Card,
            title = { Text(req.title, color = StudioColors.Text, fontWeight = FontWeight.Bold) },
            text = { Text(req.reason, color = StudioColors.Muted) },
            confirmButton = {
                Button(
                    onClick = { req.deferred.complete(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                ) { Text("Allow") }
            },
            dismissButton = {
                OutlinedButton(onClick = { req.deferred.complete(false) }) {
                    Text("Cancel", color = StudioColors.Text)
                }
            },
        )
    }

    Scaffold(
        containerColor = StudioColors.Bg,
        bottomBar = {
            NavigationBar(containerColor = StudioColors.Card, tonalElevation = 0.dp) {
                val colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = StudioColors.Cyan,
                    selectedTextColor = StudioColors.Text,
                    unselectedIconColor = StudioColors.Muted,
                    unselectedTextColor = StudioColors.Muted,
                    indicatorColor = StudioColors.CardHover,
                )
                NavigationBarItem(
                    selected = tabIndex == 0,
                    onClick = { tabIndex = 0 },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = "Dashboard") },
                    label = { Text("Dashboard") },
                    colors = colors,
                )
                NavigationBarItem(
                    selected = tabIndex == 1,
                    onClick = { tabIndex = 1 },
                    icon = { Icon(Icons.Default.SettingsVoice, contentDescription = "Voice") },
                    label = { Text("Voice & AI") },
                    colors = colors,
                )
                NavigationBarItem(
                    selected = tabIndex == 2,
                    onClick = { tabIndex = 2 },
                    icon = { Icon(Icons.Default.Security, contentDescription = "Safety") },
                    label = { Text("Safety") },
                    colors = colors,
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Top Brand Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(id = R.mipmap.ic_launcher),
                    contentDescription = "Anwin Fall",
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Anwin Fall",
                            color = StudioColors.Text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = StudioColors.CardHover,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                "ANDROID",
                                color = StudioColors.Cyan,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text("Voice & Screen Assistant", color = StudioColors.Muted, fontSize = 11.sp)
                }
                StatusPill(ui.statusText, toneColor(ui.statusTone))
            }

            // Signature Cyan Accent Divider
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(StudioColors.Border),
            ) {
                Box(
                    modifier = Modifier
                        .width(140.dp)
                        .height(1.dp)
                        .background(StudioColors.Cyan),
                )
            }

            // Auto-Update Banner
            ui.stagedUpdate?.let { upd ->
                Surface(
                    color = Color(0xFF0C2A4A),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Update ready: ${upd.version}",
                            color = StudioColors.Text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = callbacks.onDismissUpdate) {
                            Text("Later", color = StudioColors.Muted, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { callbacks.onInstallUpdate(upd) },
                            colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                        ) { Text("Install", fontSize = 12.sp) }
                    }
                }
            }

            when (tabIndex) {
                0 -> DashboardTab(
                    ui = ui,
                    promptText = promptText,
                    onPromptChange = { promptText = it },
                    onRun = {
                        callbacks.onRunGoal(promptText)
                        promptText = ""
                    },
                    onStop = callbacks.onStop,
                    onToggleVoice = callbacks.onToggleVoice,
                    onClearLogs = callbacks.onClearLogs,
                    onSetMode = callbacks.onSetMode,
                    onOpenVoiceTab = { tabIndex = 1 },
                    onOpenSafetyTab = { tabIndex = 2 },
                )

                1 -> VoiceModelsTab(
                    ui = ui,
                    apiKey = apiKeyInput,
                    onApiKeyChange = { apiKeyInput = it },
                    keyVisible = keyVisible,
                    onToggleKeyVisible = { keyVisible = !keyVisible },
                    onSaveKey = { callbacks.onSaveApiKey(apiKeyInput) },
                    onClearKey = {
                        apiKeyInput = ""
                        callbacks.onClearApiKey()
                    },
                    model = modelInput,
                    onModelChange = {
                        modelInput = it
                        callbacks.onSetModel(it)
                    },
                    speak = speakEnabled,
                    onSpeakChange = {
                        speakEnabled = it
                        callbacks.onSetSpeak(it)
                    },
                    useGeminiVoice = useGeminiVoice,
                    onUseGeminiVoiceChange = {
                        useGeminiVoice = it
                        callbacks.onSetUseGeminiVoice(it)
                    },
                    geminiVoice = geminiVoice,
                    onGeminiVoiceChange = {
                        geminiVoice = it
                        callbacks.onSetGeminiVoice(it)
                    },
                    continuous = continuousEnabled,
                    onContinuousChange = {
                        continuousEnabled = it
                        callbacks.onSetContinuousVoice(it)
                    },
                    sendScreenshots = sendShots,
                    onSendScreenshotsChange = {
                        sendShots = it
                        callbacks.onSetSendScreenshots(it)
                    },
                    overlayEnabled = ui.overlayEnabled,
                    onOverlayChange = callbacks.onSetOverlay,
                )

                2 -> SafetyTab(
                    ui = ui,
                    guardSensitive = guardEnabled,
                    onGuardChange = {
                        guardEnabled = it
                        callbacks.onSetGuardSensitive(it)
                    },
                    autoApprove = autoApprove,
                    onAutoApproveChange = {
                        autoApprove = it
                        callbacks.onSetAutoApprove(it)
                    },
                    autoUpdate = autoUpdate,
                    onAutoUpdateChange = {
                        autoUpdate = it
                        callbacks.onSetAutoUpdate(it)
                    },
                    memories = memories,
                    newMemory = newMemory,
                    onNewMemoryChange = { newMemory = it },
                    onAddMemory = {
                        callbacks.onAddMemory(newMemory)
                        newMemory = ""
                        memories = store.getMemories()
                    },
                    onRemoveMemory = {
                        callbacks.onRemoveMemory(it)
                        memories = store.getMemories()
                    },
                    onClearMemories = {
                        callbacks.onClearMemories()
                        memories = store.getMemories()
                    },
                    onOpenAccessibility = callbacks.onOpenAccessibilitySettings,
                    onOpenOverlay = callbacks.onOpenOverlaySettings,
                    onRequestMic = callbacks.onRequestMicPermission,
                    onCheckUpdates = callbacks.onCheckUpdates,
                    onInstallUpdate = callbacks.onInstallUpdate,
                )
            }
        }
    }
}

@Composable
private fun DashboardTab(
    ui: UiState,
    promptText: String,
    onPromptChange: (String) -> Unit,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onToggleVoice: () -> Unit,
    onClearLogs: () -> Unit,
    onSetMode: (String) -> Unit,
    onOpenVoiceTab: () -> Unit,
    onOpenSafetyTab: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Command Composer Card
        StudioCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionLabel("TASK COMMAND")
                ModeChipRow(activeMode = ui.activeMode, onSelect = onSetMode)
            }
            if (ui.activeMode == SecureStore.MODE_DRY_RUN) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Plan mode only previews actions. Tap Control to open apps & tap on screen.",
                    color = StudioColors.Warn,
                    fontSize = 11.sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = promptText,
                onValueChange = onPromptChange,
                placeholder = { Text("Ask Anwin Fall to open an app, search, or explain your screen...", fontSize = 13.sp) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
                colors = textFieldColors(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onToggleVoice,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (ui.isListening) StudioColors.Ok else StudioColors.CardHover,
                        contentColor = if (ui.isListening) Color(0xFF052E16) else StudioColors.Text,
                    ),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        if (ui.isListening) Icons.Default.Mic else Icons.Default.MicOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (ui.isListening) "Mic ON" else "Talk", fontWeight = FontWeight.Bold)
                }
                if (ui.isRunning) {
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Danger),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = onRun,
                        enabled = promptText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Run", fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (ui.isListening) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { ui.micRms },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = StudioColors.Ok,
                    trackColor = StudioColors.SurfaceAlt,
                )
            }
        }

        // Quick Status Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StudioCard(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenVoiceTab() },
            ) {
                Text("ACTIVE MODEL", color = StudioColors.Subtle, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                Text(
                    ui.activeModel,
                    color = StudioColors.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (ui.hasApiKey) "Key saved (encrypted)" else "Tap to add API key",
                    color = if (ui.hasApiKey) StudioColors.Ok else StudioColors.Warn,
                    fontSize = 11.sp,
                )
            }
            StudioCard(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenSafetyTab() },
            ) {
                Text("PHONE CONTROL", color = StudioColors.Subtle, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                Text(
                    if (ui.accessibilityConnected) "Accessibility ON" else "Setup Needed",
                    color = if (ui.accessibilityConnected) StudioColors.Ok else StudioColors.Warn,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("${ui.memoryCount} saved memories", color = StudioColors.Muted, fontSize = 11.sp)
            }
        }

        // Activity Log Card
        StudioCard(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionLabel("ACTIVITY LOG")
                Text(
                    "Clear",
                    color = StudioColors.Cyan,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { onClearLogs() },
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(8.dp))
                    .background(StudioColors.SurfaceAlt)
                    .padding(10.dp),
            ) {
                if (ui.logs.isEmpty()) {
                    Text(
                        "Ready. Tap Talk or type a command above.",
                        color = StudioColors.Subtle,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                } else {
                    val listState = rememberLazyListState()
                    val latestId = ui.logs.lastOrNull()?.id
                    LaunchedEffect(latestId) {
                        if (latestId != null) {
                            listState.scrollToItem(0)
                        }
                    }
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(ui.logs.reversed(), key = { it.id }) { entry ->
                            Text(
                                "[${entry.timestamp}] ${entry.message}",
                                color = toneColor(entry.level),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 16.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceModelsTab(
    ui: UiState,
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    keyVisible: Boolean,
    onToggleKeyVisible: () -> Unit,
    onSaveKey: () -> Unit,
    onClearKey: () -> Unit,
    model: String,
    onModelChange: (String) -> Unit,
    speak: Boolean,
    onSpeakChange: (Boolean) -> Unit,
    useGeminiVoice: Boolean,
    onUseGeminiVoiceChange: (Boolean) -> Unit,
    geminiVoice: String,
    onGeminiVoiceChange: (String) -> Unit,
    continuous: Boolean,
    onContinuousChange: (Boolean) -> Unit,
    sendScreenshots: Boolean,
    onSendScreenshotsChange: (Boolean) -> Unit,
    overlayEnabled: Boolean,
    onOverlayChange: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StudioCard {
            SectionLabel("GEMINI API CREDENTIALS")
            Spacer(Modifier.height(4.dp))
            Text(
                if (ui.hardwareEncrypted) {
                    "Encrypted with Android Keystore (AES-256) and never sent in URLs or logs."
                } else {
                    "Hardware Keystore unavailable on this device."
                },
                color = StudioColors.Muted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = onApiKeyChange,
                label = { Text("Google AI Studio (Gemini) API Key") },
                singleLine = true,
                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = onToggleKeyVisible) {
                        Icon(
                            if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Toggle visibility",
                            tint = StudioColors.Muted,
                        )
                    }
                },
                colors = textFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onSaveKey,
                    colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                ) { Text("Save Key") }
                OutlinedButton(onClick = onClearKey) {
                    Text("Forget", color = StudioColors.Text)
                }
            }
        }

        StudioCard {
            SectionLabel("MODEL SELECTION")
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = model,
                onValueChange = onModelChange,
                label = { Text("Gemini model ID") },
                singleLine = true,
                colors = textFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SecureStore.MODEL_PRESETS.take(2).forEach { preset ->
                    PresetChip(preset, preset == model) { onModelChange(preset) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SecureStore.MODEL_PRESETS.drop(2).forEach { preset ->
                    PresetChip(preset, preset == model) { onModelChange(preset) }
                }
            }
        }

        StudioCard {
            SectionLabel("VOICE & OVERLAY")
            Spacer(Modifier.height(6.dp))
            ToggleRow("Speak replies aloud", speak, onSpeakChange)
            if (speak) {
                HorizontalDivider(color = StudioColors.Border)
                ToggleRow("Natural Gemini voice (3.8 TTS)", useGeminiVoice, onUseGeminiVoiceChange)
                if (useGeminiVoice) {
                    Spacer(Modifier.height(4.dp))
                    Text("Gemini Voice", color = StudioColors.Muted, fontSize = 11.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SecureStore.VOICE_PRESETS.take(3).forEach { v ->
                            PresetChip(v, v == geminiVoice) { onGeminiVoiceChange(v) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SecureStore.VOICE_PRESETS.drop(3).forEach { v ->
                            PresetChip(v, v == geminiVoice) { onGeminiVoiceChange(v) }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
            HorizontalDivider(color = StudioColors.Border)
            ToggleRow("Continuous toggle listening", continuous, onContinuousChange)
            HorizontalDivider(color = StudioColors.Border)
            ToggleRow("Send guarded screenshots (Android 11+)", sendScreenshots, onSendScreenshotsChange)
            HorizontalDivider(color = StudioColors.Border)
            ToggleRow("Floating HUD overlay pill (× to hide)", overlayEnabled, onOverlayChange)
        }
    }
}

@Composable
private fun SafetyTab(
    ui: UiState,
    guardSensitive: Boolean,
    onGuardChange: (Boolean) -> Unit,
    autoApprove: Boolean,
    onAutoApproveChange: (Boolean) -> Unit,
    autoUpdate: Boolean,
    onAutoUpdateChange: (Boolean) -> Unit,
    memories: List<String>,
    newMemory: String,
    onNewMemoryChange: (String) -> Unit,
    onAddMemory: () -> Unit,
    onRemoveMemory: (String) -> Unit,
    onClearMemories: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onRequestMic: () -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: (StagedUpdate) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StudioCard {
            SectionLabel("ANDROID PERMISSIONS")
            Spacer(Modifier.height(8.dp))
            PermissionActionRow(
                title = "Accessibility Service",
                ok = ui.accessibilityConnected,
                actionLabel = if (ui.accessibilityConnected) "Manage" else "Enable",
                onClick = onOpenAccessibility,
            )
            Spacer(Modifier.height(8.dp))
            PermissionActionRow(
                title = "Floating HUD Overlay",
                ok = ui.overlayGranted,
                actionLabel = if (ui.overlayGranted) "Manage" else "Allow",
                onClick = onOpenOverlay,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRequestMic, modifier = Modifier.fillMaxWidth()) {
                Text("Request Microphone & Notifications", color = StudioColors.Text)
            }
        }

        StudioCard {
            SectionLabel("SAFETY & PRIVACY")
            Spacer(Modifier.height(6.dp))
            ToggleRow("Block password managers & banking apps", guardSensitive, onGuardChange)
            HorizontalDivider(color = StudioColors.Border)
            ToggleRow("Auto-approve non-critical actions", autoApprove, onAutoApproveChange)
            Text(
                "Payments, UPI, calls, SMS, uninstalls, and passwords always ask first.",
                color = StudioColors.Muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        StudioCard {
            SectionLabel("AUTOMATIC GITHUB UPDATES")
            Spacer(Modifier.height(6.dp))
            ToggleRow("Auto-download updates & ask to install", autoUpdate, onAutoUpdateChange)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Installed: v${BuildConfig.VERSION_NAME} (${BuildConfig.COMMIT_SHA.take(7)})",
                        color = StudioColors.Text,
                        fontSize = 12.sp,
                    )
                    Text(
                        ui.updateStatus,
                        color = if (ui.stagedUpdate != null) StudioColors.Cyan else StudioColors.Muted,
                        fontSize = 11.sp,
                    )
                }
                val ready = ui.stagedUpdate
                if (ready != null) {
                    Button(
                        onClick = { onInstallUpdate(ready) },
                        colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                    ) {
                        Text("Install Update", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(onClick = onCheckUpdates) {
                        Text("Check Now", color = StudioColors.Cyan, fontSize = 12.sp)
                    }
                }
            }
        }

        StudioCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("PERSISTENT MEMORY (${memories.size})")
                if (memories.isNotEmpty()) {
                    Text(
                        "Clear All",
                        color = StudioColors.Warn,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { onClearMemories() },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newMemory,
                    onValueChange = onNewMemoryChange,
                    placeholder = { Text("Add preference (never passwords)...", fontSize = 12.sp) },
                    singleLine = true,
                    colors = textFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onAddMemory,
                    enabled = newMemory.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = StudioColors.Accent),
                ) { Text("Add") }
            }
            memories.forEach { note ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "• $note",
                        color = StudioColors.Text,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onRemoveMemory(note) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = StudioColors.Muted, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = StudioColors.Card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, StudioColors.Border),
    ) {
        Column(modifier = Modifier.padding(14.dp)) { content() }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(StudioColors.Cyan),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, color = StudioColors.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(
        color = StudioColors.Card,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, StudioColors.Border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Spacer(Modifier.width(6.dp))
            Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun ModeChipRow(activeMode: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            SecureStore.MODE_DRY_RUN to "Plan",
            SecureStore.MODE_GUIDE to "Guide",
            SecureStore.MODE_CONTROL to "Control",
        ).forEach { (id, label) ->
            val selected = id == activeMode
            Surface(
                color = if (selected) StudioColors.Accent else StudioColors.SurfaceAlt,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (selected) StudioColors.Cyan else StudioColors.Border),
                modifier = Modifier.clickable { onSelect(id) },
            ) {
                Text(
                    label,
                    color = if (selected) Color.White else StudioColors.Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun PresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) StudioColors.Accent else StudioColors.SurfaceAlt,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (selected) StudioColors.Cyan else StudioColors.Border),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            label,
            color = if (selected) Color.White else StudioColors.Muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = StudioColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = StudioColors.Accent,
                uncheckedTrackColor = StudioColors.SurfaceAlt,
            ),
        )
    }
}

@Composable
private fun PermissionActionRow(
    title: String,
    ok: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(title, color = StudioColors.Text, fontSize = 13.sp)
            Text(
                if (ok) "Enabled" else "Required for full control",
                color = if (ok) StudioColors.Ok else StudioColors.Warn,
                fontSize = 11.sp,
            )
        }
        OutlinedButton(onClick = onClick) {
            Text(actionLabel, color = StudioColors.Cyan, fontSize = 12.sp)
        }
    }
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = StudioColors.Cyan,
    unfocusedBorderColor = StudioColors.Border,
    focusedContainerColor = StudioColors.SurfaceAlt,
    unfocusedContainerColor = StudioColors.SurfaceAlt,
    focusedTextColor = StudioColors.Text,
    unfocusedTextColor = StudioColors.Text,
    cursorColor = StudioColors.Cyan,
)

private fun toneColor(level: LogLevel): Color = when (level) {
    LogLevel.INFO -> StudioColors.Muted
    LogLevel.OK -> StudioColors.Ok
    LogLevel.WARN -> StudioColors.Warn
    LogLevel.ERR -> StudioColors.Danger
    LogLevel.SAY -> StudioColors.Say
}
