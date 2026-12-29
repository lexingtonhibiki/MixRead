package io.mixread.reader.layout

/**
 * Deterministic pure-JVM [TextMeasurer] for layout unit tests and benchmarks.
 *
 * Uses realistic ratios for CJK full-width glyphs (`1.0em`), Latin proportional glyphs,
 * whitespace, and descender metrics (`descent = 0.24em`, `ascent = 0.90em`).
 */
internal class FakeTextMeasurer(
    private val ascentRatio: Float = 0.90f,
    private val descentRatio: Float = 0.24f,
    private val leadingRatio: Float = 0.0f,
) : TextMeasurer {
    override fun measureText(
        text: String,
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
        textSkewX: Float,
    ): Float {
        var total = 0f
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val step = if (Character.isHighSurrogate(ch) && i + 1 < text.length &&
                Character.isLowSurrogate(text[i + 1])
            ) 2 else 1
            total += charWidth(ch, textSizePx, isBold)
            i += step
        }
        return total
    }

    override fun fontMetrics(
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
    ): FontMetricsInfo = FontMetricsInfo(
        ascentPx = textSizePx * ascentRatio,
        descentPx = textSizePx * descentRatio,
        leadingPx = textSizePx * leadingRatio,
    )

    override fun measureCharWidths(
        text: String,
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
        textSkewX: Float,
    ): FloatArray {
        val widths = FloatArray(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val step = if (Character.isHighSurrogate(ch) && i + 1 < text.length &&
                Character.isLowSurrogate(text[i + 1])
            ) 2 else 1
            widths[i] = charWidth(ch, textSizePx, isBold)
            i += step
        }
        return widths
    }

    private fun charWidth(ch: Char, textSizePx: Float, isBold: Boolean): Float {
        val boldFactor = if (isBold) 1.05f else 1.0f
        val ratio = when {
            ch == '　' -> 1.0f
            ch == ' ' || ch == '\t' -> 0.28f
            ch.code in 0x20..0x7E -> when (ch) {
                'i', 'l', 'j', 't', 'f', 'r', '.', ',', ';', ':', '!', '\'' -> 0.30f
                'm', 'w', 'M', 'W' -> 0.80f
                in 'A'..'Z' -> 0.64f
                else -> 0.54f
            }
            else -> 1.0f // CJK full-width glyphs & punctuation
        }
        return textSizePx * ratio * boldFactor
    }
}
