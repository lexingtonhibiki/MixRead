package io.mixread.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Curated MixRead v2 visual surfaces: calm paper sage, warm white, and OLED pure black.
 */
enum class MixReadThemeMode(val id: String, val label: String) {
    PAPER_SAGE("paper_sage", "纸感绿"),
    WARM_WHITE("warm_white", "暖白"),
    OLED_BLACK("oled_black", "OLED 纯黑");

    companion object {
        fun fromId(id: String?, isDark: Boolean): MixReadThemeMode {
            if (isDark) return OLED_BLACK
            return entries.firstOrNull { it.id == id } ?: PAPER_SAGE
        }
    }
}

@Immutable
data class MixReadExtendedColors(
    val mode: MixReadThemeMode,
    val isDark: Boolean,
    val paperCanvas: Color,
    val cardBorder: Color,
    val subtleDivider: Color,
    val accentSoft: Color,
    val accentText: Color,
    val chipBg: Color,
    val chipSelectedBg: Color,
    val chipText: Color,
    val hintText: Color,
    val quietBadgeBg: Color,
    val quietBadgeText: Color,
)

private val PaperSageLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF3A6351),
    onPrimary = Color(0xFFF6FBF8),
    primaryContainer = Color(0xFFD5E8DC),
    onPrimaryContainer = Color(0xFF142E23),
    secondary = Color(0xFF566B5E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDFEAE2),
    onSecondaryContainer = Color(0xFF1C2B22),
    tertiary = Color(0xFF6B5B45),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2E6D6),
    onTertiaryContainer = Color(0xFF2B2113),
    background = Color(0xFFF2F5F0),
    onBackground = Color(0xFF262C28),
    surface = Color(0xFFF2F5F0),
    onSurface = Color(0xFF262C28),
    surfaceVariant = Color(0xFFE3EAE3),
    onSurfaceVariant = Color(0xFF515E55),
    surfaceContainerLowest = Color(0xFFFAFBF9),
    surfaceContainerLow = Color(0xFFECF1EB),
    surfaceContainer = Color(0xFFE6ECE5),
    surfaceContainerHigh = Color(0xFFDFE7DF),
    surfaceContainerHighest = Color(0xFFD7E1D7),
    outline = Color(0xFF7D8B80),
    outlineVariant = Color(0xFFC5CFC6),
    error = Color(0xFFA9443B),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF8DFDC),
    onErrorContainer = Color(0xFF42120E),
)

private val WarmWhiteLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF3B6652),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEADF),
    onPrimaryContainer = Color(0xFF163024),
    secondary = Color(0xFF61685E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7E8DF),
    onSecondaryContainer = Color(0xFF232721),
    tertiary = Color(0xFF7A5D3E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF4E7D5),
    onTertiaryContainer = Color(0xFF2E1E0F),
    background = Color(0xFFF7F5F0),
    onBackground = Color(0xFF30352F),
    surface = Color(0xFFF7F5F0),
    onSurface = Color(0xFF30352F),
    surfaceVariant = Color(0xFFECE9E1),
    onSurfaceVariant = Color(0xFF5C6158),
    surfaceContainerLowest = Color(0xFFFDFCF9),
    surfaceContainerLow = Color(0xFFF3F0EA),
    surfaceContainer = Color(0xFFEDE9E1),
    surfaceContainerHigh = Color(0xFFE6E2D9),
    surfaceContainerHighest = Color(0xFFDFDAD0),
    outline = Color(0xFF8A8D84),
    outlineVariant = Color(0xFFD0CCC2),
    error = Color(0xFFA9443B),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF8DFDC),
    onErrorContainer = Color(0xFF42120E),
)

private val OledBlackDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF87BFA1),
    onPrimary = Color(0xFF0A2418),
    primaryContainer = Color(0xFF1C382A),
    onPrimaryContainer = Color(0xFFBEE2CD),
    secondary = Color(0xFF9EB0A4),
    onSecondary = Color(0xFF16211A),
    secondaryContainer = Color(0xFF1F2822),
    onSecondaryContainer = Color(0xFFC8D6CC),
    tertiary = Color(0xFFD0B28B),
    onTertiary = Color(0xFF2A1D0D),
    tertiaryContainer = Color(0xFF362817),
    onTertiaryContainer = Color(0xFFECDEC7),
    background = Color(0xFF000000),
    onBackground = Color(0xFFCDCDC9),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFCDCDC9),
    surfaceVariant = Color(0xFF141715),
    onSurfaceVariant = Color(0xFF9A9E99),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0C0E0D),
    surfaceContainer = Color(0xFF121513),
    surfaceContainerHigh = Color(0xFF1A1E1B),
    surfaceContainerHighest = Color(0xFF232824),
    outline = Color(0xFF4D524E),
    outlineVariant = Color(0xFF282C29),
    error = Color(0xFFE08B82),
    onError = Color(0xFF3E100C),
    errorContainer = Color(0xFF471B17),
    onErrorContainer = Color(0xFFF8D6D2),
)

private val PaperSageExtended = MixReadExtendedColors(
    mode = MixReadThemeMode.PAPER_SAGE,
    isDark = false,
    paperCanvas = Color(0xFFF2F5F0),
    cardBorder = Color(0xFFC8D4CA),
    subtleDivider = Color(0xFFD9E2DA),
    accentSoft = Color(0xFFD5E8DC),
    accentText = Color(0xFF2B5241),
    chipBg = Color(0xFFE2ECE4),
    chipSelectedBg = Color(0xFFCCE2D4),
    chipText = Color(0xFF1B3A2C),
    hintText = Color(0xFF4C5950),
    quietBadgeBg = Color(0xFFE0EAE2),
    quietBadgeText = Color(0xFF355444),
)

private val WarmWhiteExtended = MixReadExtendedColors(
    mode = MixReadThemeMode.WARM_WHITE,
    isDark = false,
    paperCanvas = Color(0xFFF7F5F0),
    cardBorder = Color(0xFFD4CFC5),
    subtleDivider = Color(0xFFE2DDD3),
    accentSoft = Color(0xFFDCEADF),
    accentText = Color(0xFF2C5442),
    chipBg = Color(0xFFECE7DC),
    chipSelectedBg = Color(0xFFD3E6D8),
    chipText = Color(0xFF20382C),
    hintText = Color(0xFF5A5E56),
    quietBadgeBg = Color(0xFFECE6D9),
    quietBadgeText = Color(0xFF5C4B34),
)

private val OledBlackExtended = MixReadExtendedColors(
    mode = MixReadThemeMode.OLED_BLACK,
    isDark = true,
    paperCanvas = Color(0xFF000000),
    cardBorder = Color(0xFF252926),
    subtleDivider = Color(0xFF1A1D1B),
    accentSoft = Color(0xFF1A3326),
    accentText = Color(0xFF9ACCB0),
    chipBg = Color(0xFF161A17),
    chipSelectedBg = Color(0xFF213C2D),
    chipText = Color(0xFFBEE2CD),
    hintText = Color(0xFF838383),
    quietBadgeBg = Color(0xFF1C201D),
    quietBadgeText = Color(0xFFA7B5AB),
)

val LocalMixReadColors = staticCompositionLocalOf { PaperSageExtended }

private val MixReadTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 25.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
    ),
)

private val MixReadShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun MixReadTheme(
    themeId: String = MixReadThemeMode.PAPER_SAGE.id,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val mode = MixReadThemeMode.fromId(themeId, isDark = darkTheme)
    val colorScheme = when (mode) {
        MixReadThemeMode.PAPER_SAGE -> PaperSageLightColorScheme
        MixReadThemeMode.WARM_WHITE -> WarmWhiteLightColorScheme
        MixReadThemeMode.OLED_BLACK -> OledBlackDarkColorScheme
    }
    val extended = when (mode) {
        MixReadThemeMode.PAPER_SAGE -> PaperSageExtended
        MixReadThemeMode.WARM_WHITE -> WarmWhiteExtended
        MixReadThemeMode.OLED_BLACK -> OledBlackExtended
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val bgArgb = colorScheme.background.toArgb()
            @Suppress("DEPRECATION")
            window.statusBarColor = bgArgb
            @Suppress("DEPRECATION")
            window.navigationBarColor = bgArgb
            val lightBars = colorScheme.background.luminance() > 0.5f
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        }
    }

    CompositionLocalProvider(LocalMixReadColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MixReadTypography,
            shapes = MixReadShapes,
            content = content,
        )
    }
}

object MixReadTheme {
    val colors: MixReadExtendedColors
        @Composable get() = LocalMixReadColors.current
}
