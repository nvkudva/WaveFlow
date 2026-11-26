package com.waveflow.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object WaveFlowColors {
    val Background = Color(0xFF0B0D12)
    val Surface = Color(0xFF141824)
    val SurfaceElevated = Color(0xFF1C2233)
    val Border = Color(0xFF283146)
    val Primary = Color(0xFF7C5CFF)
    val PrimaryBright = Color(0xFFA855F7)
    val Secondary = Color(0xFF22D3EE)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFF59E0B)
    val Danger = Color(0xFFFB7185)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
}

private val DarkScheme = darkColorScheme(
    primary = WaveFlowColors.Primary,
    onPrimary = Color.White,
    secondary = WaveFlowColors.Secondary,
    onSecondary = Color(0xFF06131A),
    background = WaveFlowColors.Background,
    onBackground = WaveFlowColors.TextPrimary,
    surface = WaveFlowColors.Surface,
    onSurface = WaveFlowColors.TextPrimary,
    surfaceVariant = WaveFlowColors.SurfaceElevated,
    onSurfaceVariant = WaveFlowColors.TextSecondary,
    outline = WaveFlowColors.Border,
    error = WaveFlowColors.Danger,
)

@Composable
fun WaveFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content,
    )
}
