package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

enum class AppThemeMode(val storageKey: String, val label: String) {
    LIGHT("LIGHT", "Clair"),
    DARK("DARK", "Sombre"),
    SYSTEM("SYSTEM", "Système");

    companion object {
        fun fromStorage(raw: String?, legacyDark: Boolean = false): AppThemeMode {
            return entries.firstOrNull { it.storageKey == raw }
                ?: if (legacyDark) DARK else LIGHT
        }
    }
}

private val GuardDarkColorScheme = darkColorScheme(
    primary = CobaltPrimary,
    onPrimary = Color(0xFF081224),
    primaryContainer = CobaltContainerDark,
    onPrimaryContainer = CobaltOnContainerDark,
    secondary = DarkTextSecondary,
    onSecondary = SlateCanvas,
    secondaryContainer = SlateSurfaceHigh,
    onSecondaryContainer = DarkTextPrimary,
    tertiary = TelemetryCyan,
    onTertiary = SlateAbyss,
    tertiaryContainer = GuardInfoContainer,
    onTertiaryContainer = Color(0xFFBCE6FA),
    background = SlateCanvas,
    onBackground = DarkTextPrimary,
    surface = SlateSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = SlateSurfaceAlt,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = SlateAbyss,
    surfaceContainerLow = SlateSidebar,
    surfaceContainer = SlateSurfaceAlt,
    surfaceContainerHigh = SlateSurfaceHigh,
    surfaceContainerHighest = SlateSurfaceHighest,
    outline = SlateBorder,
    outlineVariant = SlateBorderSubtle,
    error = GuardError,
    onError = Color.White,
    errorContainer = GuardErrorContainer,
    onErrorContainer = Color(0xFFFCD0D4)
)

private val GuardLightColorScheme = lightColorScheme(
    primary = CobaltPrimaryDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF5DCE1),
    onPrimaryContainer = Color(0xFF6F1425),
    secondary = DaylightTextSecondary,
    onSecondary = Color.White,
    secondaryContainer = DaylightSurfaceAlt,
    onSecondaryContainer = DaylightTextPrimary,
    tertiary = TelemetryCyanDeep,
    onTertiary = Color.White,
    tertiaryContainer = GuardInfoContainerLight,
    onTertiaryContainer = Color(0xFF713A0D),
    background = DaylightCanvas,
    onBackground = DaylightTextPrimary,
    surface = DaylightSurface,
    onSurface = DaylightTextPrimary,
    surfaceVariant = DaylightSurfaceAlt,
    onSurfaceVariant = DaylightTextSecondary,
    surfaceContainerLowest = DaylightSurface,
    surfaceContainerLow = DaylightSidebar,
    surfaceContainer = DaylightSurfaceAlt,
    surfaceContainerHigh = DaylightSurfaceHigh,
    surfaceContainerHighest = DaylightSurfaceHighest,
    outline = DaylightBorder,
    outlineVariant = DaylightBorderSubtle,
    error = GuardErrorLight,
    onError = Color.White,
    errorContainer = GuardErrorContainerLight,
    onErrorContainer = Color(0xFF7D1924)
)

data class SemanticColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val isDark: Boolean
)

val LocalSemanticColors = staticCompositionLocalOf {
    SemanticColors(
        success = GuardSuccess,
        successContainer = GuardSuccessContainer,
        warning = GuardWarning,
        warningContainer = GuardWarningContainer,
        info = GuardInfo,
        infoContainer = GuardInfoContainer,
        isDark = true
    )
}

// Formes architecturales précises (éviter les cartes excessivement arrondies)
val GuardShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun CompanyGuardTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) GuardDarkColorScheme else GuardLightColorScheme
    val semantics = if (darkTheme) {
        SemanticColors(
            success = GuardSuccess,
            successContainer = GuardSuccessContainer,
            warning = GuardWarning,
            warningContainer = GuardWarningContainer,
            info = GuardInfo,
            infoContainer = GuardInfoContainer,
            isDark = true
        )
    } else {
        SemanticColors(
            success = GuardSuccessLight,
            successContainer = GuardSuccessContainerLight,
            warning = GuardWarningLight,
            warningContainer = GuardWarningContainerLight,
            info = GuardInfoLight,
            infoContainer = GuardInfoContainerLight,
            isDark = false
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    CompositionLocalProvider(LocalSemanticColors provides semantics) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = GuardShapes,
            content = content
        )
    }
}
