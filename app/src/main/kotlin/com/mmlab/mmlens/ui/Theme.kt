package com.mmlab.mmlens.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** ألوان الهوية: فضي وأسود، والبنفسجي للفعل والعنصر المحدد فقط. */
val Violet = Color(0xFFB07CFF)
val OnViolet = Color(0xFF1C0540)
val VioletDeep = Color(0xFF5E20BE)
val Silver = Color(0xFFDCE0E8)
val Ink = Color(0xFF0C0D12)
val InkPlate = Color(0xFF191B22)

private val Dark = darkColorScheme(
    primary = Violet, onPrimary = Color(0xFF1C0540), primaryContainer = Color(0xFF3B1583), onPrimaryContainer = Color(0xFFEBDDFF),
    secondary = Silver, onSecondary = Ink, secondaryContainer = Color(0xFF3B1583), onSecondaryContainer = Color(0xFFEBDDFF),
    background = Ink, onBackground = Color(0xFFF1F2F6), surface = Ink, onSurface = Color(0xFFF1F2F6),
    surfaceVariant = InkPlate, onSurfaceVariant = Color(0xFFB6BBC9), surfaceContainer = InkPlate, surfaceContainerLow = InkPlate,
    surfaceContainerHigh = Color(0xFF22252E), surfaceContainerHighest = Color(0xFF2B2E39), outline = Color(0xFF7F8596), outlineVariant = Color(0xFF353946),
    error = Color(0xFFFF9C95), onError = Color(0xFF4A0705),
)
private val Light = lightColorScheme(
    primary = VioletDeep, onPrimary = Color.White, primaryContainer = Color(0xFFE9DBFF), onPrimaryContainer = Color(0xFF2B0A63),
    secondary = Color(0xFF454A58), onSecondary = Color.White, secondaryContainer = Color(0xFFE9DBFF), onSecondaryContainer = Color(0xFF2B0A63),
    background = Color(0xFFE9EBF0), onBackground = Color(0xFF14141A), surface = Color(0xFFE9EBF0), onSurface = Color(0xFF14141A),
    surfaceVariant = Color(0xFFF8F9FB), onSurfaceVariant = Color(0xFF4C5160), surfaceContainer = Color(0xFFF8F9FB), surfaceContainerLow = Color(0xFFF8F9FB),
    surfaceContainerHigh = Color(0xFFF8F9FB), surfaceContainerHighest = Color(0xFFDDE0E7), outline = Color(0xFF6D7384), outlineVariant = Color(0xFFC3C8D3),
    error = Color(0xFFAE1C15), onError = Color.White,
)

/** [forceDark] لشاشة الكاميرا: داكنة دائمًا حتى تبرز الصورة. */
@Composable
fun LensTheme(forceDark: Boolean = false, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (forceDark || isSystemInDarkTheme()) Dark else Light, content = content)
