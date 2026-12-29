package io.mixread.reader.layout

/**
 * Pure JVM font vertical metrics for a given text size and style.
 *
 * All distances are positive pixel magnitudes:
 * - [ascentPx]: distance above the baseline to the typical glyph top.
 * - [descentPx]: distance below the baseline to the typical descender bottom.
 * - [leadingPx]: recommended extra inter-line spacing (clamped to >= 0f).
 */
data class FontMetricsInfo(
    val ascentPx: Float,
    val descentPx: Float,
    val leadingPx: Float = 0f,
) {
    /** Total single-line box height (`ascent + descent + leading`). */
    val lineHeightPx: Float
        get() = ascentPx + descentPx + leadingPx.coerceAtLeast(0f)
}

/**
 * Pluggable text measurement contract so pagination and alignment stay 100% pure Kotlin
 * and run instantaneously in plain JVM unit tests without Robolectric or Android Paint.
 *
 * Implementations used by `:core-reader` views should wrap Android `TextPaint` and
 * sanitize abnormal font leading values before returning [FontMetricsInfo].
 */
interface TextMeasurer {
    fun measureText(
        text: String,
        textSizePx: Float,
        isItalic: Boolean = false,
        isBold: Boolean = false,
        textSkewX: Float = 0f,
    ): Float

    fun fontMetrics(
        textSizePx: Float,
        isItalic: Boolean = false,
        isBold: Boolean = false,
    ): FontMetricsInfo

    /**
     * Returns per-UTF-16-code-unit advance widths for [text].
     *
     * Surrogate pairs put the combined glyph advance in the high-surrogate index and `0f`
     * in the low-surrogate index so callers can slice without splitting code points.
     * Android implementations should override this with a single `Paint.getTextWidths` call.
     */
    fun measureCharWidths(
        text: String,
        textSizePx: Float,
        isItalic: Boolean = false,
        isBold: Boolean = false,
        textSkewX: Float = 0f,
    ): FloatArray {
        val widths = FloatArray(text.length)
        var i = 0
        while (i < text.length) {
            val step = if (Character.isHighSurrogate(text[i]) && i + 1 < text.length &&
                Character.isLowSurrogate(text[i + 1])
            ) 2 else 1
            widths[i] = measureText(
                text = text.substring(i, i + step),
                textSizePx = textSizePx,
                isItalic = isItalic,
                isBold = isBold,
                textSkewX = textSkewX,
            )
            i += step
        }
        return widths
    }
}
