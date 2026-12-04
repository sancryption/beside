package com.beside.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object BesideColors {
    val Background = Color(0xFFF3F1EB)
    val Foreground = Color(0xFF171917)
    val Secondary = Color(0xFF555B53)
    val IrisBase = Color(0xFF252B26)
    val Pupil = Color(0xFF111411)
    val Muted = Color(0xFF858B83)
    val FibreLight = Color(0xFFA8B5A1)
    val FibreMid = Color(0xFF879787)
    val FibreDark = Color(0xFF586B59)
    val Border = Color(0xFFC8CBC4)
    val Available = Color(0xFF76896C)
}

@Composable
fun BesideTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(
        primary = BesideColors.Foreground, onPrimary = BesideColors.Background,
        background = BesideColors.Background, onBackground = BesideColors.Foreground,
        surface = BesideColors.Background, onSurface = BesideColors.Foreground,
        surfaceVariant = BesideColors.Background, onSurfaceVariant = BesideColors.Secondary,
        secondary = BesideColors.Secondary, outline = BesideColors.Secondary,
        error = BesideColors.Foreground, onError = BesideColors.Background,
        primaryContainer = BesideColors.Background, onPrimaryContainer = BesideColors.Foreground,
        secondaryContainer = BesideColors.Background, onSecondaryContainer = BesideColors.Foreground,
        onSecondary = BesideColors.Background,
        tertiary = BesideColors.Secondary, onTertiary = BesideColors.Background,
        tertiaryContainer = BesideColors.Background, onTertiaryContainer = BesideColors.Foreground,
        errorContainer = BesideColors.Background, onErrorContainer = BesideColors.Foreground,
        surfaceDim = BesideColors.Background, surfaceBright = BesideColors.Background,
        surfaceContainerLowest = BesideColors.Background, surfaceContainerLow = BesideColors.Background,
        surfaceContainer = BesideColors.Background, surfaceContainerHigh = BesideColors.Background,
        surfaceContainerHighest = BesideColors.Background, surfaceTint = Color.Transparent,
        inverseSurface = BesideColors.Foreground, inverseOnSurface = BesideColors.Background,
        inversePrimary = BesideColors.Background, outlineVariant = BesideColors.Border,
        scrim = BesideColors.Foreground,
    ), content = content)
}
