package io.mixread.reader.view

import android.graphics.Paint
import android.graphics.Typeface
import io.mixread.reader.layout.FontMetricsInfo
import io.mixread.reader.layout.TextMeasurer

/**
 * Thread-safe Android [TextMeasurer] backed by a per-thread reusable [Paint] and [Paint.FontMetrics].
 *
 * Allows `ChapterWindowPipeline`'s concurrent `cur / cur+1 / cur-1` pagination coroutines to share
 * one measurer instance with zero lock contention and zero per-call object allocation.
 */
class AndroidTextMeasurer(
    @Volatile var bodyTypeface: Typeface? = null,
    @Volatile var tokenTypeface: Typeface? = null,
) : TextMeasurer {

    private class PaintState {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        val metrics = Paint.FontMetrics()
    }

    private val localState = object : ThreadLocal<PaintState>() {
        override fun initialValue(): PaintState = PaintState()
    }

    override fun measureText(
        text: String,
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
        textSkewX: Float,
    ): Float {
        if (text.isEmpty()) return 0f
        val state = localState.get()!!
        configure(state.paint, textSizePx, isItalic, isBold, textSkewX)
        return state.paint.measureText(text)
    }

    override fun fontMetrics(
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
    ): FontMetricsInfo {
        val state = localState.get()!!
        configure(state.paint, textSizePx, isItalic, isBold, textSkewX = 0f)
        state.paint.getFontMetrics(state.metrics)
        val ascent = (-state.metrics.ascent).coerceAtLeast(1f)
        val descent = state.metrics.descent.coerceAtLeast(0f)
        val maxReasonableLeading = textSizePx * 0.5f
        val leading = state.metrics.leading.coerceIn(0f, maxReasonableLeading)
        return FontMetricsInfo(ascentPx = ascent, descentPx = descent, leadingPx = leading)
    }

    override fun measureCharWidths(
        text: String,
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
        textSkewX: Float,
    ): FloatArray {
        val widths = FloatArray(text.length)
        if (text.isEmpty()) return widths
        val state = localState.get()!!
        configure(state.paint, textSizePx, isItalic, isBold, textSkewX)
        state.paint.getTextWidths(text, widths)
        return widths
    }

    private fun configure(
        paint: Paint,
        textSizePx: Float,
        isItalic: Boolean,
        isBold: Boolean,
        textSkewX: Float,
    ) {
        paint.textSize = textSizePx.coerceAtLeast(1f)
        paint.typeface = if (isItalic || textSkewX != 0f) {
            tokenTypeface ?: bodyTypeface ?: Typeface.DEFAULT
        } else {
            bodyTypeface ?: Typeface.DEFAULT
        }
        paint.isFakeBoldText = isBold
        paint.textSkewX = textSkewX
        paint.letterSpacing = 0f
    }
}
