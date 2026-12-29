package io.mixread.reader.layout

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Resolved visual styling for a MixRead inline token's hint label and subtle underline.
 *
 * All alpha values are **final direct alphas** to multiply once against the body foreground
 * color's RGB channels. Callers must NOT multiply [hintAlpha] by any secondary stage factor.
 */
data class MixReadHintStyle(
    val stage: Int,
    val isDarkBackground: Boolean,
    val showHint: Boolean,
    val hintAlpha: Float,
    val showUnderline: Boolean,
    val underlineAlpha: Float,
) {
    /** Applies [hintAlpha] to [fgArgb]'s RGB channels (preserving RGB, ignoring prior alpha). */
    fun hintColorArgb(fgArgb: Int): Int = applyAlpha(fgArgb, hintAlpha)

    /** Applies [underlineAlpha] to [fgArgb]'s RGB channels (preserving RGB, ignoring prior alpha). */
    fun underlineColorArgb(fgArgb: Int): Int = applyAlpha(fgArgb, underlineAlpha)

    private companion object {
        fun applyAlpha(argb: Int, alpha: Float): Int {
            val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            return (argb and 0x00FFFFFF) or (a shl 24)
        }
    }
}

/**
 * Luminance-aware WCAG 2.1 contrast policy for MixRead inline hints and underlines.
 *
 * Root-causes R15's dark-mode "invisible hint" defect where `0.58f * 0.45f = 0.261f` produced
 * `#2D2D2D` on `#000000` (contrast ratio `1.52`). Direct per-brightness alphas guarantee:
 * - Dark / OLED black (`#ADADAD` on `#000000`):
 *   - Stage 0 (初见): `0.76f` -> `#838383` (CR `5.54` >= WCAG AA `4.5`)
 *   - Stage 1 (眼熟): `0.55f` -> `#5F5F5F` (CR `3.29` >= `3.0`, never multiplied by `0.76f`)
 *   - Underline: `0.42f`
 * - Light background:
 *   - Stage 0 (初见): `0.62f`
 *   - Stage 1 (眼熟): `0.42f`
 *   - Underline: `0.30f`
 * - Stage 2 (裸读) / Stage 3 (隐退让位): `showHint = false`, `showUnderline = false`,
 *   while hit-testing remains active for dictionary lookup and audio playback.
 */
object MixReadHintStylePolicy {
    /** WCAG geometric luminance midpoint: `sqrt(1.05 * 0.05) - 0.05`. */
    const val DARK_LUMINANCE_THRESHOLD: Double = 0.179128784747792

    const val STAGE_INTRO: Int = 0
    const val STAGE_FAMILIAR: Int = 1
    const val STAGE_BARE_READ: Int = 2
    const val STAGE_RETIRED: Int = 3

    const val LIGHT_STAGE0_ALPHA: Float = 0.62f
    const val LIGHT_STAGE1_ALPHA: Float = 0.42f
    const val LIGHT_UNDERLINE_ALPHA: Float = 0.30f

    const val DARK_STAGE0_ALPHA: Float = 0.76f
    const val DARK_STAGE1_ALPHA: Float = 0.55f
    const val DARK_UNDERLINE_ALPHA: Float = 0.42f

    /** Resolves hint and underline style directly from background ARGB luminance. */
    fun resolve(
        stage: Int,
        bgArgb: Int,
        hintsEnabled: Boolean = true,
    ): MixReadHintStyle = resolveForBrightness(
        stage = stage,
        isDarkBackground = isDarkBackground(bgArgb),
        hintsEnabled = hintsEnabled,
    )

    /**
     * Resolves hint and underline style from an explicit brightness flag.
     *
     * Stage 1 dark alpha is returned directly as `0.55f` without multiplying by Stage 0's `0.76f`.
     */
    fun resolveForBrightness(
        stage: Int,
        isDarkBackground: Boolean,
        hintsEnabled: Boolean = true,
    ): MixReadHintStyle {
        val normalizedStage = stage.coerceAtLeast(STAGE_INTRO)
        if (normalizedStage >= STAGE_BARE_READ) {
            return MixReadHintStyle(
                stage = normalizedStage,
                isDarkBackground = isDarkBackground,
                showHint = false,
                hintAlpha = 0f,
                showUnderline = false,
                underlineAlpha = 0f,
            )
        }
        val underlineAlpha = if (isDarkBackground) DARK_UNDERLINE_ALPHA else LIGHT_UNDERLINE_ALPHA
        if (!hintsEnabled) {
            return MixReadHintStyle(
                stage = normalizedStage,
                isDarkBackground = isDarkBackground,
                showHint = false,
                hintAlpha = 0f,
                showUnderline = false,
                underlineAlpha = 0f,
            )
        }
        val hintAlpha = when (normalizedStage) {
            STAGE_INTRO -> if (isDarkBackground) DARK_STAGE0_ALPHA else LIGHT_STAGE0_ALPHA
            else -> if (isDarkBackground) DARK_STAGE1_ALPHA else LIGHT_STAGE1_ALPHA
        }
        return MixReadHintStyle(
            stage = normalizedStage,
            isDarkBackground = isDarkBackground,
            showHint = true,
            hintAlpha = hintAlpha,
            showUnderline = true,
            underlineAlpha = underlineAlpha,
        )
    }

    /** Returns `true` when [bgArgb]'s WCAG relative luminance falls below [DARK_LUMINANCE_THRESHOLD]. */
    fun isDarkBackground(bgArgb: Int): Boolean =
        relativeLuminance(bgArgb) < DARK_LUMINANCE_THRESHOLD

    /** WCAG 2.1 relative luminance in `[0.0, 1.0]`. */
    fun relativeLuminance(argb: Int): Double {
        val r = linearizeChannel((argb ushr 16) and 0xFF)
        val g = linearizeChannel((argb ushr 8) and 0xFF)
        val b = linearizeChannel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /**
     * Composites [fgArgb] over opaque [bgArgb] using Android integer channel rounding
     * (`round(fg * alpha)` over `bg * (1 - alpha)`).
     */
    fun blendOver(fgArgb: Int, bgArgb: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        val fgR = (fgArgb ushr 16) and 0xFF
        val fgG = (fgArgb ushr 8) and 0xFF
        val fgB = fgArgb and 0xFF
        val bgR = (bgArgb ushr 16) and 0xFF
        val bgG = (bgArgb ushr 8) and 0xFF
        val bgB = bgArgb and 0xFF
        val r = (fgR * a + bgR * inv).roundToInt().coerceIn(0, 255)
        val g = (fgG * a + bgG * inv).roundToInt().coerceIn(0, 255)
        val b = (fgB * a + bgB * inv).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** WCAG 2.1 contrast ratio between two opaque colors in `[1.0, 21.0]`. */
    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /** WCAG 2.1 contrast ratio after alpha-blending [fgArgb] at [alpha] over [bgArgb]. */
    fun contrastRatio(fgArgb: Int, bgArgb: Int, alpha: Float): Double =
        contrastRatio(blendOver(fgArgb, bgArgb, alpha), bgArgb)

    private fun linearizeChannel(channel: Int): Double {
        val srgb = channel / 255.0
        return if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
    }
}
