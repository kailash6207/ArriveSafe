package com.example.myapplication.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = SkyBlue,
    onPrimary = Color(0xFF003062),
    primaryContainer = Color(0xFF133F7B),
    onPrimaryContainer = Color(0xFFD8E7FF),
    secondary = SoftMint,
    onSecondary = Color(0xFF10392F),
    secondaryContainer = Color(0xFF214D43),
    onSecondaryContainer = Color(0xFFC6F3E7),
    tertiary = SoftLavender,
    onTertiary = Color(0xFF30265E),
    tertiaryContainer = Color(0xFF42366F),
    onTertiaryContainer = Color(0xFFE8E1FF),
    background = Color(0xFF101722),
    onBackground = Color(0xFFE2E9F5),
    surface = Color(0xFF101722),
    onSurface = Color(0xFFE2E9F5),
    surfaceVariant = Color(0xFF26364A),
    onSurfaceVariant = Color(0xFFBECADD),
    surfaceContainerLow = Color(0xFF172132),
    surfaceContainer = Color(0xFF1C293B),
    surfaceContainerHigh = Color(0xFF233248),
    outline = Color(0xFF8999AF),
    outlineVariant = Color(0xFF43546C)
)

private val LightColorScheme = lightColorScheme(
    primary = DeepBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E9FF),
    onPrimaryContainer = Color(0xFF102F59),
    secondary = DeepTeal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDF6EF),
    onSecondaryContainer = Color(0xFF123D34),
    tertiary = DeepViolet,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEEE9FF),
    onTertiaryContainer = Color(0xFF382C67),
    background = Color(0xFFF2F7FF),
    onBackground = Color(0xFF17263C),
    surface = Color(0xFFF2F7FF),
    onSurface = Color(0xFF17263C),
    surfaceVariant = Color(0xFFE5EEFA),
    onSurfaceVariant = Color(0xFF455770),
    surfaceContainerLow = Color(0xFFFBFDFF),
    surfaceContainer = Color(0xFFE9F2FF),
    surfaceContainerHigh = Color(0xFFE2EDFF),
    outline = Color(0xFF6E819B),
    outlineVariant = Color(0xFFB8CAE2)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        content = content
    )
}
