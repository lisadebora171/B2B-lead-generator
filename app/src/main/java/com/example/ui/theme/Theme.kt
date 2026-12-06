package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.ThemeMode

data class SemanticColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val cardBorder: Color,
    val isDark: Boolean
)

val LocalSemanticColors = staticCompositionLocalOf {
    SemanticColors(
        success = EmeraldAccentDark,
        successContainer = EmeraldContainerDark,
        warning = AmberWarningDark,
        warningContainer = AmberContainerDark,
        info = CyanInfoDark,
        infoContainer = CobaltContainerDark,
        cardBorder = SlateBorderDark,
        isDark = true
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = CobaltPrimaryDark,
    onPrimary = Color(0xFF061B3B),
    primaryContainer = CobaltContainerDark,
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = EmeraldAccentDark,
    onSecondary = Color(0xFF022C22),
    secondaryContainer = EmeraldContainerDark,
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = VioletAccentDark,
    onTertiary = Color(0xFF1E0A3C),
    tertiaryContainer = VioletContainerDark,
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = ObsidianBg,
    onBackground = SlateTextPrimaryDark,
    surface = MidnightSurface,
    onSurface = SlateTextPrimaryDark,
    surfaceVariant = SlateCard,
    onSurfaceVariant = SlateTextSecondaryDark,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = SlateCard,
    surfaceContainerHigh = SlateElevated,
    surfaceContainerHighest = Color(0xFF263348),
    outline = SlateBorderDark,
    outlineVariant = Color(0xFF1E293B),
    error = RoseErrorDark,
    onError = Color(0xFF3B0712),
    errorContainer = RoseContainerDark,
    onErrorContainer = Color(0xFFFFE4E6)
)

private val LightColorScheme = lightColorScheme(
    primary = CobaltPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = CobaltContainerLight,
    onPrimaryContainer = Color(0xFF0C2461),
    secondary = EmeraldAccentLight,
    onSecondary = Color.White,
    secondaryContainer = EmeraldContainerLight,
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = VioletAccentLight,
    onTertiary = Color.White,
    tertiaryContainer = VioletContainerLight,
    onTertiaryContainer = Color(0xFF2E1065),
    background = PorcelainBg,
    onBackground = InkPrimaryLight,
    surface = PureWhiteSurface,
    onSurface = InkPrimaryLight,
    surfaceVariant = SoftTintCard,
    onSurfaceVariant = InkSecondaryLight,
    surfaceContainerLowest = PureWhiteSurface,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = PureWhiteSurface,
    surfaceContainerHigh = SoftTintCard,
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = SlateBorderLight,
    outlineVariant = Color(0xFFE6ECF5),
    error = RoseErrorLight,
    onError = Color.White,
    errorContainer = RoseContainerLight,
    onErrorContainer = Color(0xFF881337)
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun B2BCollectorTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = if (useDark) DarkColorScheme else LightColorScheme
    val semantic = if (useDark) {
        SemanticColors(
            success = EmeraldAccentDark,
            successContainer = EmeraldContainerDark,
            warning = AmberWarningDark,
            warningContainer = AmberContainerDark,
            info = CyanInfoDark,
            infoContainer = CobaltContainerDark,
            cardBorder = SlateBorderDark,
            isDark = true
        )
    } else {
        SemanticColors(
            success = EmeraldAccentLight,
            successContainer = EmeraldContainerLight,
            warning = AmberWarningLight,
            warningContainer = AmberContainerLight,
            info = CyanInfoLight,
            infoContainer = CobaltContainerLight,
            cardBorder = SlateBorderLight,
            isDark = false
        )
    }

    CompositionLocalProvider(LocalSemanticColors provides semantic) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
