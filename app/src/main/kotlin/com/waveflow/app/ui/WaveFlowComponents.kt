package com.waveflow.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vboard.core.model.ModelPack
import com.vboard.core.model.PackState

@Composable
internal fun ModelPackRow(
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
                        Icon(Icons.Rounded.Download, contentDescription = "Download", tint = WaveFlowColors.Primary)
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
                color = WaveFlowColors.Primary,
                trackColor = WaveFlowColors.SurfaceElevated,
            )
        }
    }
}

@Composable
internal fun PermissionRow(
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
                Text(actionLabel, color = WaveFlowColors.Primary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun ToggleRow(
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = WaveFlowColors.TextPrimary,
                checkedTrackColor = WaveFlowColors.Primary,
                uncheckedThumbColor = WaveFlowColors.TextSecondary,
                uncheckedTrackColor = WaveFlowColors.SurfaceElevated,
                uncheckedBorderColor = WaveFlowColors.Border,
            ),
        )
    }
}

@Composable
internal fun StatusPillBadge(active: Boolean, label: String) {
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

@Composable
internal fun PillGesturesCard(
    onDismiss: (() -> Unit)? = null,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = WaveFlowColors.Surface),
        border = BorderStroke(1.dp, WaveFlowColors.Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Pill gestures",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WaveFlowColors.TextPrimary,
                )
                if (onDismiss != null) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss tip",
                            tint = WaveFlowColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            GestureHintRow(badge = "Tap", detail = "Start or stop continuous dictation")
            GestureHintRow(badge = "Hold", detail = "Walkie-talkie mode — release to send")
            GestureHintRow(badge = "2× Tap", detail = "Toggle Auto Listen on field focus")
        }
    }
}

@Composable
private fun GestureHintRow(badge: String, detail: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 62.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(WaveFlowColors.Primary.copy(alpha = 0.16f))
                .border(1.dp, WaveFlowColors.Primary.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = badge,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = WaveFlowColors.PrimaryBright,
            )
        }
        Text(
            text = detail,
            fontSize = 13.sp,
            color = WaveFlowColors.TextSecondary,
        )
    }
}

@Composable
internal fun AccessibilityGuideDialog(
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WaveFlowColors.Surface,
        titleContentColor = WaveFlowColors.TextPrimary,
        textContentColor = WaveFlowColors.TextSecondary,
        title = { Text("Enable Accessibility", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Android requires two quick taps inside Settings:",
                    fontSize = 13.sp,
                    color = WaveFlowColors.TextSecondary,
                )
                Text(
                    text = "1. Tap Installed apps (or Downloaded apps)\n2. Select WaveFlow and turn it On",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = WaveFlowColors.TextPrimary,
                )
                TextButton(
                    onClick = onOpenAppInfo,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(
                        text = "Grayed out? Open App Info → ⋮ → Allow restricted settings",
                        fontSize = 12.sp,
                        color = WaveFlowColors.PrimaryBright,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenAccessibilitySettings,
                colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Open Settings", color = WaveFlowColors.TextPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = WaveFlowColors.TextSecondary)
            }
        },
    )
}

@Composable
internal fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WaveFlowColors.Surface,
        titleContentColor = WaveFlowColors.TextPrimary,
        textContentColor = WaveFlowColors.TextSecondary,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = { Text(message, fontSize = 14.sp) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Danger),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(confirmLabel, color = WaveFlowColors.TextPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = WaveFlowColors.TextSecondary)
            }
        },
    )
}

@Composable
internal fun ImportWordListsDialog(
    onImport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WaveFlowColors.Surface,
        titleContentColor = WaveFlowColors.TextPrimary,
        textContentColor = WaveFlowColors.TextSecondary,
        title = { Text("Import Snippets & Dictionary", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Paste exported text below. New entries merge with existing ones.",
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    placeholder = {
                        Text(
                            "[Snippets]\nmy email -> me@domain.com\n\n[Dictionary]\nWaveFlow",
                            fontSize = 12.sp,
                            color = WaveFlowColors.TextSecondary.copy(alpha = 0.7f),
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
                    shape = RoundedCornerShape(12.dp),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = input.isNotBlank(),
                onClick = { onImport(input) },
                colors = ButtonDefaults.buttonColors(containerColor = WaveFlowColors.Primary),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Import", color = WaveFlowColors.TextPrimary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = WaveFlowColors.TextSecondary)
            }
        },
    )
}
