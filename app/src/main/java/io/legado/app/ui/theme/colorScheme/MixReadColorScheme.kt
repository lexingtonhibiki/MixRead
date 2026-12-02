package io.legado.app.ui.theme.colorScheme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import io.legado.app.domain.model.settings.MixReadAppearance
import io.legado.app.domain.model.settings.ReaderPalette
import io.legado.app.ui.theme.BaseColorScheme

internal class MixReadColorScheme(private val appearance: MixReadAppearance) : BaseColorScheme() {
    override val lightScheme = lightColorScheme().withPalette(appearance.light, appearance.dark)
    override val darkScheme = darkColorScheme().withPalette(appearance.dark, appearance.light)

    private fun ColorScheme.withPalette(
        palette: ReaderPalette,
        inverse: ReaderPalette,
    ): ColorScheme {
        val background = Color(palette.background)
        val ink = Color(palette.ink)
        val accent = Color(palette.accent)
        val onAccent = Color(palette.onAccent)
        val surface = Color(palette.surface)
        val muted = Color(palette.muted)
        val outline = Color(palette.outline)
        val accentContainer = lerp(surface, accent, 0.13f)
        val fixed = Color(appearance.light.surface)
        val fixedInk = Color(appearance.light.ink)
        val fixedDim = lerp(fixed, fixedInk, 0.09f)
        return copy(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = accentContainer,
            onPrimaryContainer = ink,
            inversePrimary = Color(inverse.accent),
            secondary = muted,
            onSecondary = background,
            secondaryContainer = surface,
            onSecondaryContainer = ink,
            tertiary = accent,
            onTertiary = onAccent,
            tertiaryContainer = accentContainer,
            onTertiaryContainer = ink,
            background = background,
            onBackground = ink,
            surface = background,
            onSurface = ink,
            surfaceVariant = surface,
            onSurfaceVariant = muted,
            surfaceTint = accent,
            inverseSurface = Color(inverse.background),
            inverseOnSurface = Color(inverse.ink),
            outline = outline,
            outlineVariant = lerp(surface, outline, 0.4f),
            surfaceDim = lerp(background, ink, 0.09f),
            surfaceBright = lerp(background, Color.White, 0.05f),
            surfaceContainerLowest = background,
            surfaceContainerLow = lerp(background, surface, 0.55f),
            surfaceContainer = surface,
            surfaceContainerHigh = lerp(surface, ink, 0.05f),
            surfaceContainerHighest = lerp(surface, ink, 0.1f),
            primaryFixed = fixed,
            onPrimaryFixed = fixedInk,
            primaryFixedDim = fixedDim,
            onPrimaryFixedVariant = fixedInk,
            secondaryFixed = fixed,
            onSecondaryFixed = fixedInk,
            secondaryFixedDim = fixedDim,
            onSecondaryFixedVariant = fixedInk,
            tertiaryFixed = fixed,
            onTertiaryFixed = fixedInk,
            tertiaryFixedDim = fixedDim,
            onTertiaryFixedVariant = fixedInk,
        )
    }
}
