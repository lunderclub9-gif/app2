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

private val GuardDarkColorScheme = darkColorScheme(
    primary = GuardianBlue,
    onPrimary = Color.White,
    primaryContainer = GuardianBlueContainer,
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondary = SteelSilver,
    onSecondary = NavyDeep,
    secondaryContainer = NavySurfaceHigh,
    onSecondaryContainer = SteelLight,
    tertiary = IceCyan,
    onTertiary = NavyAbyss,
    tertiaryContainer = GuardInfoContainer,
    onTertiaryContainer = Color(0xFFBAE6FD),
    background = NavyDeep,
    onBackground = OffWhite,
    surface = NavySlate,
    onSurface = OffWhite,
    surfaceVariant = NavySurfaceContainer,
    onSurfaceVariant = SteelSilver,
    surfaceContainerLowest = NavyAbyss,
    surfaceContainerLow = NavySurfaceLow,
    surfaceContainer = NavySurfaceContainer,
    surfaceContainerHigh = NavySurfaceHigh,
    surfaceContainerHighest = Color(0xFF243452),
    outline = NavyBorder,
    outlineVariant = Color(0xFF1A2840),
    error = GuardError,
    onError = Color.White,
    errorContainer = GuardErrorContainer,
    onErrorContainer = Color(0xFFFECACA)
)

private val GuardLightColorScheme = lightColorScheme(
    primary = GuardianBlueDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = LightTextSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceContainer,
    onSecondaryContainer = LightTextPrimary,
    tertiary = Color(0xFF0284C7),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0F2FE),
    onTertiaryContainer = Color(0xFF0C4A6E),
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurfaceLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = Color(0xFFCDD9EA),
    outline = LightBorder,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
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

val GuardShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun CompanyGuardTheme(
    darkTheme: Boolean = true,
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
            success = Color(0xFF059669),
            successContainer = Color(0xFFD1FAE5),
            warning = Color(0xFFD97706),
            warningContainer = Color(0xFFFEF3C7),
            info = Color(0xFF0284C7),
            infoContainer = Color(0xFFE0F2FE),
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
