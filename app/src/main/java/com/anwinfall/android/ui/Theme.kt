package com.anwinfall.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object StudioColors {
    val Bg = Color(0xFF0A0E17)
    val Card = Color(0xFF111827)
    val SurfaceAlt = Color(0xFF0D1320)
    val CardHover = Color(0xFF172033)
    val Border = Color(0xFF1E293B)
    val Text = Color(0xFFF1F5F9)
    val Muted = Color(0xFF94A3B8)
    val Subtle = Color(0xFF64748B)
    val Accent = Color(0xFF2563EB)
    val Cyan = Color(0xFF38BDF8)
    val Ok = Color(0xFF22C55E)
    val Warn = Color(0xFFF59E0B)
    val Danger = Color(0xFFEF4444)
    val Say = Color(0xFF7DD3FC)
}

private val StudioColorScheme = darkColorScheme(
    primary = StudioColors.Accent,
    onPrimary = Color.White,
    secondary = StudioColors.Cyan,
    onSecondary = Color(0xFF082F49),
    background = StudioColors.Bg,
    onBackground = StudioColors.Text,
    surface = StudioColors.Card,
    onSurface = StudioColors.Text,
    surfaceVariant = StudioColors.SurfaceAlt,
    onSurfaceVariant = StudioColors.Muted,
    outline = StudioColors.Border,
    error = StudioColors.Danger,
    onError = Color.White,
)

@Composable
fun AnwinFallTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioColorScheme,
        content = content,
    )
}
