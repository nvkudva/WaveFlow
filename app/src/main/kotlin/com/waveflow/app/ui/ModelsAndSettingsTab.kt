package com.waveflow.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vboard.app.models.ModelDownloadService
import com.vboard.app.models.PrivateModeDownloads
import com.vboard.app.voice.SpeakerIsolationMode
import com.vboard.app.voice.VoiceEngines
import com.vboard.core.model.ByteSize
import com.vboard.core.model.ModelCatalog
import com.vboard.core.model.ModelKind
import com.vboard.core.model.ModelPack
import com.vboard.core.model.PackState
import com.vboard.core.model.PrivateModeState
import com.waveflow.app.FlowStateBus
import com.waveflow.app.SpeechBackend
import com.waveflow.app.WaveFlowApp
import com.waveflow.app.format.DictionaryEntry
import com.waveflow.app.overlay.FloatingPillService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ModelsAndSettingsTab(
    app: WaveFlowApp,
    bundleUi: OfflineAiBundleUi,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val flowPrefs = app.flowPrefs
    var packRefreshTick by remember { mutableIntStateOf(0) }
    val liveBundleUi = rememberOfflineAiBundleUi(app = app, refreshTick = packRefreshTick)
    val effectiveBundle = if (packRefreshTick > 0) liveBundleUi else bundleUi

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
    var muteBeeps by remember { mutableStateOf(flowPrefs.muteAudioFeedback) }
    var showIndividualModels by remember { mutableStateOf(false) }
    var showCleanupDetails by remember { mutableStateOf(false) }
    var dictionary by remember { mutableStateOf(flowPrefs.personalDictionary) }
    var newWordInput by remember { mutableStateOf("") }
    var snippets by remember { mutableStateOf(flowPrefs.voiceSnippets) }
    var newSnippetInput by remember { mutableStateOf("") }

    var pendingDeletePack by remember { mutableStateOf<ModelPack?>(null) }
    var confirmClearVoiceprint by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }

    pendingDeletePack?.let { pack ->
        ConfirmActionDialog(
            title = "Delete ${pack.displayName}?",
            message = "This removes the downloaded model files from your device. You can download them again anytime.",
            confirmLabel = "Delete",
            onConfirm = {
                pendingDeletePack = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        app.voiceRuntime.packInstaller.requestDiscard(pack)
                        ModelDownloadService.cancel(context, pack.id)
                        app.voiceRuntime.packInstaller.delete(pack)
                        if (pack.kind == ModelKind.FINAL_ASR) {
                            val speaker = ModelCatalog.speakerPack
                            app.voiceRuntime.packInstaller.requestDiscard(speaker)
                            ModelDownloadService.cancel(context, speaker.id)
                            app.voiceRuntime.packInstaller.delete(speaker)
                        }
                        VoiceEngines.releaseAll()
                    }
                    ModelDownloadService.publishRemoved(pack.id)
                    if (pack.kind == ModelKind.FINAL_ASR) {
                        ModelDownloadService.publishRemoved(ModelCatalog.speakerPack.id)
                    }
                    packRefreshTick++
                }
            },
            onDismiss = { pendingDeletePack = null },
        )
    }

    if (confirmClearVoiceprint) {
        ConfirmActionDialog(
            title = "Clear voiceprint?",
            message = "Your saved voice profile will be deleted and speaker verification will turn off until you re-enroll.",
            confirmLabel = "Clear",
            onConfirm = {
                confirmClearVoiceprint = false
                app.voiceRuntime.voiceprintVerifier.clearProfile()
                voiceprintEnrolled = false
                enrollmentStatus = "Voiceprint cleared"
            },
            onDismiss = { confirmClearVoiceprint = false },
        )
    }

    if (showImportDialog) {
        ImportWordListsDialog(
            onImport = { raw ->
                val count = flowPrefs.importWordLists(raw)
                snippets = flowPrefs.voiceSnippets
                dictionary = flowPrefs.personalDictionary
                showImportDialog = false
                Toast.makeText(context, "Imported $count entries", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showImportDialog = false },
        )
    }

    val pillAndListeningCard: @Composable () -> Unit = {
        // 1. Floating Pill & Listening (most-used daily controls up front)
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
                    text = "Floating Pill & Listening",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                ToggleRow(
                    title = "Auto-hide pill when idle",
                    subtitle = "Show pill only while typing in an input field",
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
                    title = "Auto Listen on focus",
                    subtitle = "Start listening automatically on field focus or 2× tap",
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
                    subtitle = "Stay listening across pauses until stopped",
                    checked = continuousListening,
                    onCheckedChange = {
                        continuousListening = it
                        flowPrefs.continuousListening = it
                    },
                )
                ToggleRow(
                    title = "Mute speech beeps",
                    subtitle = "Silence system recognizer start/stop chimes",
                    checked = muteBeeps,
                    onCheckedChange = {
                        muteBeeps = it
                        flowPrefs.muteAudioFeedback = it
                    },
                )
                ToggleRow(
                    title = "Haptic feedback",
                    subtitle = "Subtle vibration cue on mic start and stop",
                    checked = haptics,
                    onCheckedChange = {
                        haptics = it
                        flowPrefs.hapticsEnabled = it
                    },
                )
            }
        }
    }

    val offlineAiCard: @Composable () -> Unit = {
        // 2. Offline AI & Speech Engine (unified bundle + optional per-model management)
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Offline AI & Speech Engine",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WaveFlowColors.TextPrimary,
                    )
                    if (effectiveBundle.state == PrivateModeState.On) {
                        StatusPillBadge(active = true, label = "Offline Ready")
                    }
                }

                OfflineAiBundleBanner(
                    bundleUi = effectiveBundle,
                    showWhenReady = false,
                    onRetry = { allowMetered ->
                        PrivateModeDownloads.start(
                            context = context,
                            installer = app.voiceRuntime.packInstaller,
                            bundle = effectiveBundle.bundle,
                            installedPackIds = effectiveBundle.installedIds,
                            allowMetered = allowMetered,
                        )
                    },
                    onCancel = {
                        scope.launch(Dispatchers.IO) {
                            PrivateModeDownloads.cancel(
                                context = context,
                                installer = app.voiceRuntime.packInstaller,
                                bundle = effectiveBundle.bundle,
                                installedPackIds = effectiveBundle.installedIds,
                            )
                        }
                    },
                )

                val showBundleButton = effectiveBundle.state is PrivateModeState.Off ||
                    effectiveBundle.state is PrivateModeState.PartlyOn
                if (showBundleButton) {
                    val missingBytes = effectiveBundle.bundle.downloadBytes(effectiveBundle.installedIds)
                    Button(
                        onClick = {
                            PrivateModeDownloads.start(
                                context = context,
                                installer = app.voiceRuntime.packInstaller,
                                bundle = effectiveBundle.bundle,
                                installedPackIds = effectiveBundle.installedIds,
                                allowMetered = true,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Download Offline AI (${ByteSize.format(missingBytes)})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WaveFlowColors.TextPrimary,
                        )
                    }
                }

                SpeechBackend.entries.forEach { backend ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selectedBackend = backend
                                flowPrefs.speechBackend = backend
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedBackend == backend,
                            onClick = {
                                selectedBackend = backend
                                flowPrefs.speechBackend = backend
                            },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = WaveFlowColors.Primary,
                                unselectedColor = WaveFlowColors.TextSecondary,
                            ),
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

                HorizontalDivider(color = WaveFlowColors.Border)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showIndividualModels = !showIndividualModels }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (showIndividualModels) "Hide individual models" else "Manage individual models",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = WaveFlowColors.Primary,
                    )
                    Icon(
                        imageVector = if (showIndividualModels) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = WaveFlowColors.Primary,
                    )
                }

                if (showIndividualModels) {
                    ModelCatalog.packs.forEachIndexed { idx, pack ->
                        if (idx > 0) HorizontalDivider(color = WaveFlowColors.Border)
                        val diskState = effectiveBundle.packStates[pack.id] ?: PackState.NotInstalled
                        ModelPackRow(
                            pack = pack,
                            state = diskState,
                            onDownload = {
                                app.voiceRuntime.packInstaller.clearDiscardRequest(pack)
                                ModelDownloadService.startAllowingMetered(context, pack.id)
                                if (pack.kind == ModelKind.FINAL_ASR &&
                                    effectiveBundle.packStates[ModelCatalog.speakerPack.id] != PackState.Installed
                                ) {
                                    app.voiceRuntime.packInstaller.clearDiscardRequest(ModelCatalog.speakerPack)
                                    ModelDownloadService.startAllowingMetered(context, ModelCatalog.speakerPack.id)
                                }
                            },
                            onCancel = {
                                scope.launch(Dispatchers.IO) {
                                    app.voiceRuntime.packInstaller.requestDiscard(pack)
                                    ModelDownloadService.cancel(context, pack.id)
                                    app.voiceRuntime.packInstaller.discardPartial(pack)
                                    if (pack.kind == ModelKind.FINAL_ASR) {
                                        val speaker = ModelCatalog.speakerPack
                                        app.voiceRuntime.packInstaller.requestDiscard(speaker)
                                        ModelDownloadService.cancel(context, speaker.id)
                                        app.voiceRuntime.packInstaller.discardPartial(speaker)
                                    }
                                }
                            },
                            onDelete = { pendingDeletePack = pack },
                        )
                    }
                }
            }
        }
    }

    val cleanupAndIsolationCard: @Composable () -> Unit = {
        // 3. AI Cleanup & Voice Isolation
        val speakerPack = ModelCatalog.speakerPack
        val speakerPackState = effectiveBundle.packStates[speakerPack.id] ?: PackState.NotInstalled
        val parakeetInstalled = ModelCatalog.byKind(ModelKind.FINAL_ASR)
            .any { effectiveBundle.packStates[it.id] == PackState.Installed }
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
                    text = "AI Cleanup & Voice Isolation",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                ToggleRow(
                    title = "Auto AI Fix",
                    subtitle = "Polish grammar, punctuation, and formatting automatically",
                    checked = autoAiFix,
                    onCheckedChange = {
                        autoAiFix = it
                        flowPrefs.autoAiFixEnabled = it
                        if (FlowStateBus.state.value.isPillServiceRunning) {
                            FloatingPillService.sendAction(context, FloatingPillService.ACTION_SYNC_SETTINGS)
                        }
                    },
                )

                HorizontalDivider(color = WaveFlowColors.Border)

                Text(
                    text = "Speaker & Noise Isolation",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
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

                val speakerModelReady = speakerPackState == PackState.Installed &&
                    app.voiceRuntime.speakerModelPath() != null
                if (!speakerModelReady) {
                    val statusCopy = when {
                        speakerPackState is PackState.Downloading || speakerPackState == PackState.Verifying ->
                            "Preparing voiceprint model with Offline Voice AI…"
                        parakeetInstalled -> {
                            LaunchedEffect(Unit) {
                                app.voiceRuntime.packInstaller.clearDiscardRequest(speakerPack)
                                ModelDownloadService.startAllowingMetered(context, speakerPack.id)
                            }
                            "Preparing voiceprint model with Offline Voice AI…"
                        }
                        else -> "Voiceprint lock unlocks automatically once Offline Voice AI is downloaded."
                    }
                    Text(
                        text = statusCopy,
                        fontSize = 12.sp,
                        color = WaveFlowColors.TextSecondary,
                    )
                } else {
                    if (voiceprintEnrolled) {
                        ToggleRow(
                            title = "Only transcribe my voice",
                            subtitle = "Rejects other speakers even when nearby",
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
                                val modelPath = app.voiceRuntime.speakerModelPath() ?: return@Button
                                isEnrollingVoice = true
                                enrollmentStatus = "Speak naturally for 4 seconds…"
                                scope.launch {
                                    val enrolled = withContext(Dispatchers.IO) {
                                        app.voiceRuntime.voiceprintVerifier.recordAndEnroll(modelPath)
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
                                onClick = { confirmClearVoiceprint = true },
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

                HorizontalDivider(color = WaveFlowColors.Border)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showCleanupDetails = !showCleanupDetails }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (showCleanupDetails) "Hide AI cleanup details" else "Fine-tune AI cleanup (7)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = WaveFlowColors.Primary,
                    )
                    Icon(
                        imageVector = if (showCleanupDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = WaveFlowColors.Primary,
                    )
                }

                if (showCleanupDetails) {
                    ToggleRow(
                        title = "Local LLM refinement (Qwen 3)",
                        subtitle = "Refine dictated sentences on-device",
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
                        subtitle = "Add punctuation without saying 'period'",
                        checked = autoPunctuate,
                        onCheckedChange = {
                            autoPunctuate = it
                            flowPrefs.autoPunctuate = it
                        },
                    )
                    ToggleRow(
                        title = "Auto-format lists & paragraphs",
                        subtitle = "Format spoken points into lists and paragraphs",
                        checked = smartLists,
                        onCheckedChange = {
                            smartLists = it
                            flowPrefs.smartListsAndParagraphs = it
                        },
                    )
                    ToggleRow(
                        title = "App-aware formatting",
                        subtitle = "Email layout in mail apps, casual tone in chat",
                        checked = appAware,
                        onCheckedChange = {
                            appAware = it
                            flowPrefs.appAwareFormatting = it
                        },
                    )
                    ToggleRow(
                        title = "Voice Edit commands",
                        subtitle = "Say 'Flow, make that shorter', 'Flow, bullet that', or 'Flow, send'",
                        checked = voiceEditCommands,
                        onCheckedChange = {
                            voiceEditCommands = it
                            flowPrefs.voiceEditCommandsEnabled = it
                        },
                    )
                }
            }
        }
    }

    val wordListsSection: @Composable () -> Unit = {
        WordListCard(
            title = "Voice Snippets",
            subtitle = "Expand spoken shortcuts (e.g. \"my email -> me@domain.com\")",
            placeholder = "trigger -> expansion",
            input = newSnippetInput,
            onInputChange = { newSnippetInput = it },
            entries = snippets,
            onAdd = {
                val parsed = DictionaryEntry.parse(newSnippetInput) ?: return@WordListCard
                val updated = snippets.filterNot { it.spoken.equals(parsed.spoken, ignoreCase = true) } + parsed
                snippets = updated
                flowPrefs.voiceSnippets = updated
                newSnippetInput = ""
            },
            onRemove = { entry ->
                val updated = snippets - entry
                snippets = updated
                flowPrefs.voiceSnippets = updated
            },
        )

        WordListCard(
            title = "Personal Dictionary",
            subtitle = "Add names or jargon (e.g. \"Supabase\" or \"wave flow -> WaveFlow\")",
            placeholder = "Word or spoken -> written",
            input = newWordInput,
            onInputChange = { newWordInput = it },
            entries = dictionary,
            onAdd = {
                val parsed = DictionaryEntry.parse(newWordInput) ?: return@WordListCard
                val updated = dictionary.filterNot { it.spoken.equals(parsed.spoken, ignoreCase = true) } + parsed
                dictionary = updated
                flowPrefs.personalDictionary = updated
                newWordInput = ""
            },
            onRemove = { entry ->
                val updated = dictionary - entry
                dictionary = updated
                flowPrefs.personalDictionary = updated
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val exported = flowPrefs.exportWordLists()
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("WaveFlow Backup", exported))
                    Toast.makeText(context, "Snippets & dictionary copied to clipboard", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, WaveFlowColors.Border),
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = WaveFlowColors.Primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export Lists", fontSize = 13.sp, color = WaveFlowColors.TextPrimary)
            }
            OutlinedButton(
                onClick = { showImportDialog = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, WaveFlowColors.Border),
            ) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = WaveFlowColors.Primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import Lists", fontSize = 13.sp, color = WaveFlowColors.TextPrimary)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isExpanded = maxWidth >= 600.dp

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 1040.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isExpanded) 28.dp else 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "Settings & AI",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = WaveFlowColors.TextPrimary,
            )

            if (isExpanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        pillAndListeningCard()
                        cleanupAndIsolationCard()
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        offlineAiCard()
                        wordListsSection()
                    }
                }
            } else {
                pillAndListeningCard()
                offlineAiCard()
                cleanupAndIsolationCard()
                wordListsSection()
            }
        }
    }
}

@Composable
private fun WordListCard(
    title: String,
    subtitle: String,
    placeholder: String,
    input: String,
    onInputChange: (String) -> Unit,
    entries: List<DictionaryEntry>,
    onAdd: () -> Unit,
    onRemove: (DictionaryEntry) -> Unit,
) {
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
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = WaveFlowColors.TextPrimary,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = WaveFlowColors.TextSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = {
                        Text(placeholder, fontSize = 13.sp, color = WaveFlowColors.TextSecondary)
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
                    onClick = onAdd,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                ) {
                    Text("Add", fontSize = 13.sp)
                }
            }
            entries.forEach { entry ->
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
                        onClick = { onRemove(entry) },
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
