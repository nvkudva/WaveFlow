package com.waveflow.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import com.vboard.app.models.PrivateModeDownloads
import com.vboard.core.text.FieldKind
import com.waveflow.app.BuildConfig
import com.waveflow.app.FlowUiSnapshot
import com.waveflow.app.MicUiState
import com.waveflow.app.WaveFlowApp
import com.waveflow.app.field.FieldBridge
import com.waveflow.app.field.FieldSnapshot
import com.waveflow.app.field.FieldTarget
import com.waveflow.app.overlay.FloatingPillService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun HomeFlowTab(
    app: WaveFlowApp,
    flowState: FlowUiSnapshot,
    perms: PermissionStatus,
    bundleUi: OfflineAiBundleUi,
    onRequestMicPermission: () -> Unit,
    onRequestNotifPermission: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playgroundValue by remember { mutableStateOf(TextFieldValue("")) }
    var showGestureTip by remember { mutableStateOf(!app.flowPrefs.gestureTipDismissed) }
    var showA11yGuide by remember { mutableStateOf(false) }
    val allPermsReady = perms.hasMicrophone && perms.hasOverlay && perms.hasAccessibility && perms.hasNotifications

    if (showA11yGuide) {
        AccessibilityGuideDialog(
            onOpenAccessibilitySettings = {
                showA11yGuide = false
                PermissionChecker.openAccessibilitySettings(context)
            },
            onOpenAppInfo = {
                showA11yGuide = false
                PermissionChecker.openAppInfoSettings(context)
            },
            onDismiss = { showA11yGuide = false },
        )
    }
    var checklistExpanded by remember(allPermsReady) { mutableStateOf(!allPermsReady) }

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
                FieldBridge.notifyEditableFocusChanged(false)
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isExpanded = maxWidth >= 600.dp

        val controlsColumn: @Composable () -> Unit = {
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

            if (showGestureTip) {
                PillGesturesCard(
                    onDismiss = {
                        showGestureTip = false
                        app.flowPrefs.gestureTipDismissed = true
                    },
                )
            }

            // Collapsible Setup Checklist Card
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { checklistExpanded = !checklistExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (allPermsReady) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Ready",
                                    tint = WaveFlowColors.Success,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                text = if (allPermsReady) "All permissions ready" else "Setup Checklist",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = WaveFlowColors.TextPrimary,
                            )
                        }
                        Icon(
                            imageVector = if (checklistExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (checklistExpanded) "Collapse" else "Expand",
                            tint = WaveFlowColors.TextSecondary,
                        )
                    }

                    if (checklistExpanded) {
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
                            onClick = { showA11yGuide = true },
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
            }
        }

        val playgroundCard: @Composable () -> Unit = {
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
                                text = "Dictate here to test live streaming & Auto AI Fix",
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
                            .height(if (isExpanded) 230.dp else 130.dp)
                            .onFocusChanged { state ->
                                if (state.isFocused) {
                                    FieldBridge.playgroundTarget = playgroundTarget
                                    FieldBridge.notifyEditableFocusChanged(true)
                                } else if (FieldBridge.playgroundTarget === playgroundTarget) {
                                    FieldBridge.notifyEditableFocusChanged(false)
                                }
                            },
                        placeholder = {
                            Text(
                                "Tap Dictate to stream live voice with automatic AI polish…",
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

                    if (BuildConfig.DEBUG) {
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
                                tint = WaveFlowColors.Primary,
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

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 1040.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isExpanded) 28.dp else 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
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

            OfflineAiBundleBanner(
                bundleUi = bundleUi,
                showWhenReady = false,
                onRetry = { allowMetered ->
                    PrivateModeDownloads.start(
                        context = context,
                        installer = app.voiceRuntime.packInstaller,
                        bundle = bundleUi.bundle,
                        installedPackIds = bundleUi.installedIds,
                        allowMetered = allowMetered,
                    )
                },
                onCancel = {
                    scope.launch(Dispatchers.IO) {
                        PrivateModeDownloads.cancel(
                            context = context,
                            installer = app.voiceRuntime.packInstaller,
                            bundle = bundleUi.bundle,
                            installedPackIds = bundleUi.installedIds,
                        )
                    }
                },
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
                        controlsColumn()
                    }
                    Column(
                        modifier = Modifier.weight(1.12f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        playgroundCard()
                    }
                }
            } else {
                controlsColumn()
                playgroundCard()
            }
        }
    }
}
