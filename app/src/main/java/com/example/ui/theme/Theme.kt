package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.domain.ThemeMode

private val NeuLightColorScheme = lightColorScheme(
    primary = NeuYellow,
    onPrimary = NeuOnYellow,
    primaryContainer = NeuLightHighlight,
    onPrimaryContainer = NeuLightInkPrimary,
    secondary = NeuLightInkPrimary,
    onSecondary = NeuLightSurface,
    secondaryContainer = NeuLightSurfaceMuted,
    onSecondaryContainer = NeuLightInkPrimary,
    background = NeuLightBackground,
    onBackground = NeuLightInkPrimary,
    surface = NeuLightSurface,
    onSurface = NeuLightInkPrimary,
    surfaceVariant = NeuLightSurfaceMuted,
    onSurfaceVariant = NeuLightInkSecondary,
    outline = NeuLightBorder,
    outlineVariant = NeuLightBorder,
    error = NeuErrorLight,
    onError = Color.White
)

private val NeuDarkColorScheme = darkColorScheme(
    primary = NeuYellow,
    onPrimary = NeuOnYellow,
    primaryContainer = NeuDarkHighlight,
    onPrimaryContainer = NeuDarkInkPrimary,
    secondary = NeuDarkInkPrimary,
    onSecondary = NeuDarkBackground,
    secondaryContainer = NeuDarkSurfaceMuted,
    onSecondaryContainer = NeuDarkInkPrimary,
    background = NeuDarkBackground,
    onBackground = NeuDarkInkPrimary,
    surface = NeuDarkSurface,
    onSurface = NeuDarkInkPrimary,
    surfaceVariant = NeuDarkSurfaceMuted,
    onSurfaceVariant = NeuDarkInkSecondary,
    outline = NeuDarkBorder,
    outlineVariant = NeuDarkBorder,
    error = NeuErrorDark,
    onError = NeuDarkBackground
)

@Immutable
data class NeuThemeColors(
    val border: Color,
    val shadow: Color,
    val primaryShadow: Color,
    val activePassageHighlight: Color,
    val mutedInk: Color,
    val cardSurface: Color,
    val trackBackground: Color
)

val LocalNeuColors = staticCompositionLocalOf {
    NeuThemeColors(
        border = NeuLightBorder,
        shadow = NeuLightShadow,
        primaryShadow = NeuLightShadow,
        activePassageHighlight = NeuLightHighlight,
        mutedInk = NeuLightInkSecondary,
        cardSurface = NeuLightSurface,
        trackBackground = NeuLightSurfaceMuted
    )
}

private val NeuShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

@Composable
fun MyAudiobookTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDarkTheme = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> systemDark
    }

    val colorScheme = if (useDarkTheme) NeuDarkColorScheme else NeuLightColorScheme
    val neuColors = if (useDarkTheme) {
        NeuThemeColors(
            border = NeuDarkBorder,
            shadow = NeuDarkShadow,
            primaryShadow = NeuDarkPrimaryShadow,
            activePassageHighlight = NeuDarkHighlight,
            mutedInk = NeuDarkInkSecondary,
            cardSurface = NeuDarkSurface,
            trackBackground = NeuDarkSurfaceMuted
        )
    } else {
        NeuThemeColors(
            border = NeuLightBorder,
            shadow = NeuLightShadow,
            primaryShadow = NeuLightShadow,
            activePassageHighlight = NeuLightHighlight,
            mutedInk = NeuLightInkSecondary,
            cardSurface = NeuLightSurface,
            trackBackground = NeuLightSurfaceMuted
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDarkTheme
                controller.isAppearanceLightNavigationBars = !useDarkTheme
            }
        }
    }

    CompositionLocalProvider(LocalNeuColors provides neuColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = NeuShapes,
            content = content
        )
    }
}
