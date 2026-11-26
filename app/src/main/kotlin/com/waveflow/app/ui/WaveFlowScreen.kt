package com.waveflow.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vboard.app.models.ModelDownloadService
import com.vboard.app.voice.AudioCapture
import com.vboard.app.voice.SpeakerIsolationMode
import com.vboard.core.model.ModelCatalog
import com.vboard.core.model.ModelKind
import com.vboard.core.model.ModelPack
import com.vboard.core.model.PackState
import com.vboard.core.text.FieldKind
import com.waveflow.app.AiFixUiState
import com.waveflow.app.FlowStateBus
import com.waveflow.app.FlowUiSnapshot
import com.waveflow.app.MicUiState
import com.waveflow.app.SpeechBackend
import com.waveflow.app.WaveFlowApp
import com.waveflow.app.field.FieldBridge
import com.waveflow.app.field.FieldSnapshot
import com.waveflow.app.field.FieldTarget
import com.waveflow.app.format.DictionaryEntry
import com.waveflow.app.overlay.FloatingPillService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WaveFlowScreen(
    app: WaveFlowApp,
    resumeTick: Int,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
) {
    val context = LocalContext.current
    val flowState by FlowStateBus.state.collectAsState()
    val perms = remember(resumeTick) { PermissionChecker.check(context) }
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = WaveFlowColors.Background,
        bottomBar = {
            NavigationBar(containerColor = WaveFlowColors.Surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = "Flow") },
                    label = { Text("Flow") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = "Models & AI") },
                    label = { Text("Models & AI") },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (selectedTab == 0) {
                HomeFlowTab(
                    flowState = flowState,
                    perms = perms,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestNotifPermission = onRequestNotifPermission,
                )
            } else {
                ModelsAndSettingsTab(app = app)
            }
        }
    }
}

@Composable
private fun HomeFlowTab(
    flowState: FlowUiSnapshot,
    perms: PermissionStatus,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playgroundValue by remember { mutableStateOf(TextFieldValue("")) }

    val playgroundTarget = remember {
        object : FieldTarget {
            override val targetId: String = "playground"

            override fun read(): FieldSnapshot = FieldSnapshot(
                text = playgroundValue.text,
                selectionStart = playgroundValue.selection.start,
                selectionEnd = playgroundValue.selection.end,
                fieldKind = FieldKind.TEXT,
                packageName = context.packageName,
                fieldId = "playground",
            )

            override fun write(text: String, cursor: Int, commitAsUserEdit: Boolean): Boolean {
                val safeCursor = cursor.coerceIn(0, text.length)
                playgroundValue = TextFieldValue(
                    text = text,
                    selection = TextRange(safeCursor),
                )
                return true
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (FieldBridge.playgroundTarget === playgroundTarget) {
                FieldBridge.playgroundTarget = null
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Brand Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "WaveFlow",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = WaveFlowColors.TextPrimary,
                )
                Text(
                    text = "Voice anywhere. Polished locally.",
                    fontSize = 13.sp,
                    color = WaveFlowColors.TextSecondary,
                )
            }
            StatusPillBadge(
                active = flowState.isPillServiceRunning,
                label = if (flowState.isPillServiceRunning) "Pill Active" else "Pill Off",
            )
        }

        // Hero Floating Pill Control Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(
                1.dp,
                if (flowState.isPillServiceRunning) WaveFlowColors.Primary else WaveFlowColors.Border,
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                WaveFlowColors.Primary.copy(alpha = 0.14f),
                                Color.Transparent,
                            ),
                        ),
                    )
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(WaveFlowColors.Primary.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = WaveFlowColors.PrimaryBright,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Floating Flow Pill",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WaveFlowColors.TextPrimary,
                        )
                        Text(
                            text = flowState.statusBanner
                                ?: "Floats over every app with continuous mic + auto AI fix.",
                            fontSize = 13.sp,
                            color = WaveFlowColors.TextSecondary,
                        )
                    }
                }

                Button(
                    onClick = {
                        if (flowState.isPillServiceRunning) {
                            FloatingPillService.stop(context)
                        } else if (!perms.hasOverlay) {
                            PermissionChecker.openOverlaySettings(context)
                        } else {
                            FloatingPillService.start(context)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (flowState.isPillServiceRunning) {
                            WaveFlowColors.SurfaceElevated
                        } else {
                            WaveFlowColors.Primary
                        },
                    ),
                ) {
                    Text(
                        text = when {
                            flowState.isPillServiceRunning -> "Hide Floating Pill"
                            !perms.hasOverlay -> "Allow Overlay to Launch Pill"
                            else -> "Launch Floating Pill"
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = WaveFlowColors.TextPrimary,
                    )
                }
            }
        }

        // Setup Checklist Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Setup Checklist",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                PermissionRow(
                    title = "Microphone",
                    subtitle = "Required for continuous voice listening",
                    granted = perms.hasMicrophone,
                    actionLabel = "Grant",
                    onClick = onRequestMicPermission,
                )
                HorizontalDivider(color = WaveFlowColors.Border)
                PermissionRow(
                    title = "Display over other apps",
                    subtitle = "Shows the floating mic & AI fix pill anywhere",
                    granted = perms.hasOverlay,
                    actionLabel = "Enable",
                    onClick = { PermissionChecker.openOverlaySettings(context) },
                )
                HorizontalDivider(color = WaveFlowColors.Border)
                PermissionRow(
                    title = "Accessibility live typing",
                    subtitle = "Streams text directly into any app's input field",
                    granted = perms.hasAccessibility,
                    actionLabel = "Enable",
                    onClick = { PermissionChecker.openAccessibilitySettings(context) },
                )
                if (!perms.hasNotifications) {
                    HorizontalDivider(color = WaveFlowColors.Border)
                    PermissionRow(
                        title = "Notifications",
                        subtitle = "Keeps the floating pill service alive",
                        granted = false,
                        actionLabel = "Allow",
                        onClick = onRequestNotifPermission,
                    )
                }
            }
        }

        // Live Playground Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Live Playground",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WaveFlowColors.TextPrimary,
                        )
                        Text(
                            text = "Speak or type here to test live streaming & AI Fix",
                            fontSize = 12.sp,
                            color = WaveFlowColors.TextSecondary,
                        )
                    }
                    if (playgroundValue.text.isNotEmpty()) {
                        TextButton(onClick = { playgroundValue = TextFieldValue("") }) {
                            Text("Clear", color = WaveFlowColors.TextSecondary)
                        }
                    }
                }

                OutlinedTextField(
                    value = playgroundValue,
                    onValueChange = { updated ->
                        playgroundValue = updated
                        FieldBridge.notifyUserEdited(
                            FieldSnapshot(
                                text = updated.text,
                                selectionStart = updated.selection.start,
                                selectionEnd = updated.selection.end,
                                fieldKind = FieldKind.TEXT,
                                packageName = context.packageName,
                                fieldId = "playground",
                            ),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .onFocusChanged { state ->
                            if (state.isFocused) {
                                FieldBridge.playgroundTarget = playgroundTarget
                            }
                        },
                    placeholder = {
                        Text(
                            "Tap Mic to stream live voice, or type messy text and tap AI Fix…",
                            color = WaveFlowColors.TextSecondary.copy(alpha = 0.7f),
                            fontSize = 14.sp,
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = WaveFlowColors.Primary,
                        unfocusedBorderColor = WaveFlowColors.Border,
                        focusedTextColor = WaveFlowColors.TextPrimary,
                        unfocusedTextColor = WaveFlowColors.TextPrimary,
                        focusedContainerColor = WaveFlowColors.Background,
                        unfocusedContainerColor = WaveFlowColors.Background,
                    ),
                    shape = RoundedCornerShape(14.dp),
                )

                // Single primary Dictate control (Auto AI Fix runs automatically)
                Button(
                    onClick = {
                        FieldBridge.playgroundTarget = playgroundTarget
                        FloatingPillService.sendAction(context, FloatingPillService.ACTION_TOGGLE_MIC)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (flowState.micState == MicUiState.LISTENING) {
                            WaveFlowColors.PrimaryBright
                        } else {
                            WaveFlowColors.Primary
                        },
                    ),
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (flowState.micState == MicUiState.LISTENING) "Stop Listening" else "Dictate (Auto AI Fix On)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // One-tap demo stream button for instant verification
                OutlinedButton(
                    onClick = {
                        FieldBridge.playgroundTarget = playgroundTarget
                        scope.launch {
                            FloatingPillService.sendAction(
                                context,
                                FloatingPillService.ACTION_SIMULATE_PARTIAL,
                                "um so i want to meet at five",
                            )
                            delay(250)
                            FloatingPillService.sendAction(
                                context,
                                FloatingPillService.ACTION_SIMULATE_PARTIAL,
                                "um so i want to meet at five actually no six pm",
                            )
                            delay(250)
                            FloatingPillService.sendAction(
                                context,
                                FloatingPillService.ACTION_SIMULATE_FINAL,
                                "um so i want to meet at five actually no six pm",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, WaveFlowColors.Border),
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = WaveFlowColors.Secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Simulate Live Voice Stream",
                        color = WaveFlowColors.TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelsAndSettingsTab(app: WaveFlowApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val flowPrefs = app.flowPrefs
    val downloadStates by ModelDownloadService.states.collectAsState()

    var selectedBackend by remember { mutableStateOf(flowPrefs.speechBackend) }
    var isolationMode by remember { mutableStateOf(flowPrefs.speakerIsolationMode) }
    var voiceprintLock by remember { mutableStateOf(flowPrefs.voiceprintLockEnabled) }
    var voiceprintEnrolled by remember { mutableStateOf(app.voiceRuntime.voiceprintVerifier.isEnrolled()) }
    var isEnrollingVoice by remember { mutableStateOf(false) }
    var enrollmentStatus by remember { mutableStateOf<String?>(null) }
    var autoListen by remember { mutableStateOf(flowPrefs.autoListenOnFocus) }
    var continuousListening by remember { mutableStateOf(flowPrefs.continuousListening) }
    var autoAiFix by remember { mutableStateOf(flowPrefs.autoAiFixEnabled) }
    var llmRefine by remember { mutableStateOf(flowPrefs.llmRefineEnabled) }
    var removeFillers by remember { mutableStateOf(flowPrefs.removeFillers) }
    var selfCorrections by remember { mutableStateOf(flowPrefs.resolveSelfCorrections) }
    var autoPunctuate by remember { mutableStateOf(flowPrefs.autoPunctuate) }
    var smartLists by remember { mutableStateOf(flowPrefs.smartListsAndParagraphs) }
    var appAware by remember { mutableStateOf(flowPrefs.appAwareFormatting) }
    var voiceEditCommands by remember { mutableStateOf(flowPrefs.voiceEditCommandsEnabled) }
    var autoHidePill by remember { mutableStateOf(flowPrefs.autoHidePillWhenIdle) }
    var haptics by remember { mutableStateOf(flowPrefs.hapticsEnabled) }
    var dictionary by remember { mutableStateOf(flowPrefs.personalDictionary) }
    var newWordInput by remember { mutableStateOf("") }
    var snippets by remember { mutableStateOf(flowPrefs.voiceSnippets) }
    var newSnippetInput by remember { mutableStateOf("") }
    var packRefreshTick by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Models & Engine",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = WaveFlowColors.TextPrimary,
        )

        // Speech Recognition Engine Picker
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Speech Recognition",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                SpeechBackend.entries.forEach { backend ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selectedBackend = backend
                                flowPrefs.speechBackend = backend
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedBackend == backend,
                            onClick = {
                                selectedBackend = backend
                                flowPrefs.speechBackend = backend
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(
                                text = backend.label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = WaveFlowColors.TextPrimary,
                            )
                            Text(
                                text = backend.description,
                                fontSize = 12.sp,
                                color = WaveFlowColors.TextSecondary,
                            )
                        }
                    }
                }
            }
        }

        // On-Device Models
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Local On-Device Models",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                ModelCatalog.packs.forEachIndexed { idx, pack ->
                    if (idx > 0) HorizontalDivider(color = WaveFlowColors.Border)
                    val diskState = remember(pack.id, downloadStates[pack.id], packRefreshTick) {
                        downloadStates[pack.id] ?: app.voiceRuntime.packInstaller.stateOf(pack)
                    }
                    ModelPackRow(
                        pack = pack,
                        state = diskState,
                        onDownload = { ModelDownloadService.startAllowingMetered(context, pack.id) },
                        onCancel = { ModelDownloadService.cancel(context, pack.id) },
                        onDelete = {
                            scope.launch {
                                app.voiceRuntime.packInstaller.delete(pack)
                                ModelDownloadService.publishRemoved(pack.id)
                                packRefreshTick++
                            }
                        },
                    )
                }
            }
        }

        // Speaker & Noise Isolation
        val speakerPack = remember { ModelCatalog.byKind(ModelKind.SPEAKER_ID).firstOrNull() }
        val speakerPackState = remember(speakerPack?.id, downloadStates[speakerPack?.id], packRefreshTick) {
            speakerPack?.let { downloadStates[it.id] ?: app.voiceRuntime.packInstaller.stateOf(it) }
        }
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Speaker & Noise Isolation",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                Text(
                    text = "Blocks distant background voices using dual-mic beamforming, AGC off, and near-field gating.",
                    fontSize = 12.sp,
                    color = WaveFlowColors.TextSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SpeakerIsolationMode.entries.forEach { mode ->
                        val selected = isolationMode == mode
                        OutlinedButton(
                            onClick = {
                                isolationMode = mode
                                flowPrefs.speakerIsolationMode = mode
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) WaveFlowColors.Primary else WaveFlowColors.Border,
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) WaveFlowColors.Primary.copy(alpha = 0.16f) else Color.Transparent,
                                contentColor = if (selected) WaveFlowColors.TextPrimary else WaveFlowColors.TextSecondary,
                            ),
                        ) {
                            Text(mode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Text(
                    text = isolationMode.description,
                    fontSize = 11.sp,
                    color = WaveFlowColors.TextSecondary,
                )

                HorizontalDivider(color = WaveFlowColors.Border)

                Text(
                    text = "Personal Voiceprint (Local Parakeet)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                val speakerModelReady = speakerPackState == PackState.Installed &&
                    app.voiceRuntime.speakerModelPath() != null
                if (!speakerModelReady && speakerPack != null) {
                    Text(
                        text = "Download the 23 MB on-device SpeakerNet model to enroll your voice and reject other speakers.",
                        fontSize = 12.sp,
                        color = WaveFlowColors.TextSecondary,
                    )
                    Button(
                        onClick = { ModelDownloadService.startAllowingMetered(context, speakerPack.id) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Download Voiceprint AI (23 MB)", fontSize = 12.sp)
                    }
                } else {
                    if (voiceprintEnrolled) {
                        ToggleRow(
                            title = "Only transcribe my voice",
                            subtitle = "Rejects other speakers even when they are nearby",
                            checked = voiceprintLock,
                            onCheckedChange = {
                                voiceprintLock = it
                                flowPrefs.voiceprintLockEnabled = it
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = !isEnrollingVoice,
                            onClick = {
                                val modelPath = app.voiceRuntime.speakerModelPath()
                                if (modelPath == null) {
                                    enrollmentStatus = "Download Voiceprint AI first."
                                    return@Button
                                }
                                isEnrollingVoice = true
                                enrollmentStatus = "Speak naturally for 4 seconds…"
                                scope.launch {
                                    val enrolled = withContext(Dispatchers.IO) {
                                        recordAndEnrollVoiceprint(app, modelPath)
                                    }
                                    isEnrollingVoice = false
                                    if (enrolled) {
                                        voiceprintEnrolled = true
                                        enrollmentStatus = "Voiceprint saved ✓"
                                    } else {
                                        enrollmentStatus = "Could not capture clear voice — speak closer and retry."
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                        ) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when {
                                    isEnrollingVoice -> "Recording (4s)…"
                                    voiceprintEnrolled -> "Re-enroll Voice"
                                    else -> "Enroll My Voice (4s)"
                                },
                                fontSize = 12.sp,
                            )
                        }
                        if (voiceprintEnrolled && !isEnrollingVoice) {
                            OutlinedButton(
                                onClick = {
                                    app.voiceRuntime.voiceprintVerifier.clearProfile()
                                    voiceprintEnrolled = false
                                    enrollmentStatus = "Voiceprint cleared"
                                },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Clear", fontSize = 12.sp)
                            }
                        }
                    }
                    enrollmentStatus?.let { msg ->
                        Text(
                            text = msg,
                            fontSize = 12.sp,
                            color = WaveFlowColors.Primary,
                        )
                    }
                }
            }
        }

        // Behavior Toggles
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Dictation & AI Cleanup",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                ToggleRow(
                    title = "Auto Listen on focus",
                    subtitle = "Start listening automatically when you tap any input field (or double-tap pill)",
                    checked = autoListen,
                    onCheckedChange = {
                        autoListen = it
                        flowPrefs.autoListenOnFocus = it
                        if (FlowStateBus.state.value.isPillServiceRunning) {
                            FloatingPillService.sendAction(context, FloatingPillService.ACTION_SYNC_SETTINGS)
                        }
                    },
                )
                ToggleRow(
                    title = "Continuous listening",
                    subtitle = "Stay listening across pauses until you tap stop",
                    checked = continuousListening,
                    onCheckedChange = {
                        continuousListening = it
                        flowPrefs.continuousListening = it
                    },
                )
                ToggleRow(
                    title = "Auto AI Fix",
                    subtitle = "Continuously polish and format dictated and typed text automatically",
                    checked = autoAiFix,
                    onCheckedChange = {
                        autoAiFix = it
                        flowPrefs.autoAiFixEnabled = it
                        if (FlowStateBus.state.value.isPillServiceRunning) {
                            FloatingPillService.sendAction(context, FloatingPillService.ACTION_SYNC_SETTINGS)
                        }
                    },
                )
                ToggleRow(
                    title = "Local LLM refinement (Qwen 3)",
                    subtitle = "Automatically refine dictated sentences on-device",
                    checked = llmRefine,
                    onCheckedChange = {
                        llmRefine = it
                        flowPrefs.llmRefineEnabled = it
                    },
                )
                ToggleRow(
                    title = "Remove filler words",
                    subtitle = "Clean out 'um', 'uh', and false starts",
                    checked = removeFillers,
                    onCheckedChange = {
                        removeFillers = it
                        flowPrefs.removeFillers = it
                    },
                )
                ToggleRow(
                    title = "Resolve self-corrections",
                    subtitle = "Turn '5 PM, actually no 6 PM' into '6 PM'",
                    checked = selfCorrections,
                    onCheckedChange = {
                        selfCorrections = it
                        flowPrefs.resolveSelfCorrections = it
                    },
                )
                ToggleRow(
                    title = "Auto-punctuate & capitalize",
                    subtitle = "Add natural punctuation without saying 'period'",
                    checked = autoPunctuate,
                    onCheckedChange = {
                        autoPunctuate = it
                        flowPrefs.autoPunctuate = it
                    },
                )
                ToggleRow(
                    title = "Auto-format lists & paragraphs",
                    subtitle = "Turns spoken points into numbered/bullet lists and splits long rambles",
                    checked = smartLists,
                    onCheckedChange = {
                        smartLists = it
                        flowPrefs.smartListsAndParagraphs = it
                    },
                )
                ToggleRow(
                    title = "App-aware formatting",
                    subtitle = "Email layout in Gmail/Outlook, casual tone in WhatsApp/Slack",
                    checked = appAware,
                    onCheckedChange = {
                        appAware = it
                        flowPrefs.appAwareFormatting = it
                    },
                )
                ToggleRow(
                    title = "Voice Edit commands",
                    subtitle = "Say 'make that shorter', 'make it formal', or 'bullet that'",
                    checked = voiceEditCommands,
                    onCheckedChange = {
                        voiceEditCommands = it
                        flowPrefs.voiceEditCommandsEnabled = it
                    },
                )
                ToggleRow(
                    title = "Auto-hide pill when idle",
                    subtitle = "Show floating pill only when a text field is focused (saves battery)",
                    checked = autoHidePill,
                    onCheckedChange = {
                        autoHidePill = it
                        flowPrefs.autoHidePillWhenIdle = it
                        if (FlowStateBus.state.value.isPillServiceRunning) {
                            FloatingPillService.sendAction(context, FloatingPillService.ACTION_REFRESH_VISIBILITY)
                        }
                    },
                )
                ToggleRow(
                    title = "Haptic feedback",
                    subtitle = "Subtle vibration cue on mic start, stop, and AI fix",
                    checked = haptics,
                    onCheckedChange = {
                        haptics = it
                        flowPrefs.hapticsEnabled = it
                    },
                )
            }
        }

        // Voice Snippets Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Voice Snippets",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                Text(
                    text = "Expand spoken shortcuts (e.g. \"my email -> me@domain.com\")",
                    fontSize = 12.sp,
                    color = WaveFlowColors.TextSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newSnippetInput,
                        onValueChange = { newSnippetInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = {
                            Text("trigger -> expansion", fontSize = 13.sp, color = WaveFlowColors.TextSecondary)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WaveFlowColors.Primary,
                            unfocusedBorderColor = WaveFlowColors.Border,
                            focusedTextColor = WaveFlowColors.TextPrimary,
                            unfocusedTextColor = WaveFlowColors.TextPrimary,
                            focusedContainerColor = WaveFlowColors.Background,
                            unfocusedContainerColor = WaveFlowColors.Background,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Button(
                        onClick = {
                            val parsed = DictionaryEntry.parse(newSnippetInput) ?: return@Button
                            val updated = (snippets.filterNot {
                                it.spoken.equals(parsed.spoken, ignoreCase = true)
                            } + parsed)
                            snippets = updated
                            flowPrefs.voiceSnippets = updated
                            newSnippetInput = ""
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                    ) {
                        Text("Add", fontSize = 13.sp)
                    }
                }
                if (snippets.isNotEmpty()) {
                    snippets.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(WaveFlowColors.Background)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = entry.serialize(),
                                fontSize = 13.sp,
                                color = WaveFlowColors.TextPrimary,
                            )
                            IconButton(
                                onClick = {
                                    val updated = snippets - entry
                                    snippets = updated
                                    flowPrefs.voiceSnippets = updated
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove",
                                    tint = WaveFlowColors.TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Personal Dictionary Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
            border = BorderStroke(1.dp, WaveFlowColors.Border),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Personal Dictionary",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                Text(
                    text = "Add names or jargon (e.g. \"Supabase\" or \"wave flow -> WaveFlow\")",
                    fontSize = 12.sp,
                    color = WaveFlowColors.TextSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newWordInput,
                        onValueChange = { newWordInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = {
                            Text("Word or spoken -> written", fontSize = 13.sp, color = WaveFlowColors.TextSecondary)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = WaveFlowColors.Primary,
                            unfocusedBorderColor = WaveFlowColors.Border,
                            focusedTextColor = WaveFlowColors.TextPrimary,
                            unfocusedTextColor = WaveFlowColors.TextPrimary,
                            focusedContainerColor = WaveFlowColors.Background,
                            unfocusedContainerColor = WaveFlowColors.Background,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Button(
                        onClick = {
                            val parsed = DictionaryEntry.parse(newWordInput) ?: return@Button
                            val updated = (dictionary.filterNot {
                                it.spoken.equals(parsed.spoken, ignoreCase = true)
                            } + parsed)
                            dictionary = updated
                            flowPrefs.personalDictionary = updated
                            newWordInput = ""
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                    ) {
                        Text("Add", fontSize = 13.sp)
                    }
                }
                if (dictionary.isNotEmpty()) {
                    dictionary.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(WaveFlowColors.Background)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = entry.serialize(),
                                fontSize = 13.sp,
                                color = WaveFlowColors.TextPrimary,
                            )
                            IconButton(
                                onClick = {
                                    val updated = dictionary - entry
                                    dictionary = updated
                                    flowPrefs.personalDictionary = updated
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove",
                                    tint = WaveFlowColors.TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPackRow(
    pack: ModelPack,
    state: PackState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val sizeMb = pack.totalBytes / (1024 * 1024)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pack.displayName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = WaveFlowColors.TextPrimary,
                )
                val statusText = when (state) {
                    is PackState.Installed -> "Installed · $sizeMb MB"
                    is PackState.Downloading -> {
                        val pct = (state.fraction * 100).toInt()
                        "Downloading… $pct%"
                    }
                    is PackState.Verifying -> "Verifying & unpacking…"
                    is PackState.Failed -> "Failed: ${state.error.name.lowercase()} · $sizeMb MB"
                    is PackState.NotInstalled -> "Not downloaded · $sizeMb MB"
                }
                Text(
                    text = statusText,
                    fontSize = 12.sp,
                    color = when (state) {
                        is PackState.Installed -> WaveFlowColors.Success
                        is PackState.Failed -> WaveFlowColors.Danger
                        else -> WaveFlowColors.TextSecondary
                    },
                )
            }
            when (state) {
                is PackState.Installed -> {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = WaveFlowColors.TextSecondary)
                    }
                }
                is PackState.Downloading, is PackState.Verifying -> {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = WaveFlowColors.Warning)
                    }
                }
                else -> {
                    IconButton(onClick = onDownload) {
                        Icon(Icons.Rounded.Download, contentDescription = "Download", tint = WaveFlowColors.Secondary)
                    }
                }
            }
        }
        if (state is PackState.Downloading && state.bytesTotal > 0) {
            LinearProgressIndicator(
                progress = { state.fraction.toFloat().coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = WaveFlowColors.Secondary,
                trackColor = WaveFlowColors.SurfaceElevated,
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = WaveFlowColors.TextPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = WaveFlowColors.TextSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Granted",
                tint = WaveFlowColors.Success,
                modifier = Modifier.size(22.dp),
            )
        } else {
            TextButton(onClick = onClick) {
                Text(actionLabel, color = WaveFlowColors.Secondary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun recordAndEnrollVoiceprint(app: WaveFlowApp, modelPath: String): Boolean {
    val capture = AudioCapture()
    val chunks = ArrayList<FloatArray>(40)
    var totalSamples = 0
    return try {
        capture.start(nearFieldIsolation = true)
        repeat(40) { // ~4 seconds at 100ms per chunk
            when (val read = capture.read()) {
                is AudioCapture.Read.Chunk -> {
                    chunks.add(read.samples)
                    totalSamples += read.samples.size
                }
                else -> return@repeat
            }
        }
        val combined = FloatArray(totalSamples)
        var offset = 0
        for (c in chunks) {
            c.copyInto(combined, destinationOffset = offset)
            offset += c.size
        }
        app.voiceRuntime.voiceprintVerifier.enrollFromAudio(modelPath, combined)
    } catch (_: Throwable) {
        false
    } finally {
        capture.requestStop()
        capture.release()
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = WaveFlowColors.TextPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = WaveFlowColors.TextSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StatusPillBadge(active: Boolean, label: String) {
    val color = if (active) WaveFlowColors.Success else WaveFlowColors.TextSecondary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color)
    }
}
