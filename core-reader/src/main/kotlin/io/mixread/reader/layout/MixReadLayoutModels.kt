package io.mixread.reader.layout

import kotlin.math.abs

/** Title alignment mode within a column. */
enum class MixReadTitleAlignment {
    LEFT,
    CENTER,
}

/**
 * Pure layout input describing one MixRead token replacement in chapter-content offsets.
 *
 * Keeps `:core-reader`'s layout engine decoupled from planner internals while carrying
 * all metadata needed for rendering, attenuation stages, hit-testing, and sentence-replay review.
 */
data class MixReadLayoutReplacement(
    val originalStart: Int,
    val originalEnd: Int,
    val tokenId: String,
    val targetText: String,
    val hint: String? = null,
    val reading: String? = null,
    val meaning: String? = null,
    val pos: String? = null,
    val level: Int = 1,
    val tier: Int = 1,
    val lang: String = "en",
    val stage: Int = MixReadHintStylePolicy.STAGE_INTRO,
    val showHint: Boolean = true,
    val showUnderline: Boolean = true,
)

/**
 * Layout configuration for [MixReadPaginator].
 *
 * Supports both single-page phones and adaptive dual-page landscape tablets.
 */
data class MixReadLayoutConfig(
    val pageWidthPx: Float,
    val pageHeightPx: Float,
    val paddingLeftPx: Float = 48f,
    val paddingRightPx: Float = 48f,
    val paddingTopPx: Float = 72f,
    val paddingBottomPx: Float = 72f,
    val bodyTextSizePx: Float = 48f,
    val titleTextSizePx: Float = bodyTextSizePx * 1.32f,
    val titleAlignment: MixReadTitleAlignment = MixReadTitleAlignment.LEFT,
    val titleBottomSpacingPx: Float = bodyTextSizePx * 0.90f,
    val lineSpacingMultiplier: Float = 1.45f,
    val paragraphSpacingPx: Float = bodyTextSizePx * 0.65f,
    val firstLineIndentChars: Int = 2,
    val hintsEnabled: Boolean = true,
    val hintScale: Float = 0.42f,
    val hintSpacingEm: Float = 0.08f,
    /** Padding added on each side of an English token (`total sidePadding = 2 * tokenSidePaddingEm * size`). */
    val tokenSidePaddingEm: Float = 0.14f,
    val tokenItalic: Boolean = true,
    /** Android fake-italic skew factor (`-0.25f`); overhang uses `abs(tokenTextSkewX) * textSize * 0.25f`. */
    val tokenTextSkewX: Float = DEFAULT_ITALIC_SKEW_X,
    val justify: Boolean = true,
    val maxJustifyExtraPerGapPx: Float = bodyTextSizePx * 0.45f,
    val twoPageMode: Boolean = false,
    /** When > 0 and `pageWidthPx >= twoPageMinWidthPx`, automatically enables two-page spread. */
    val twoPageMinWidthPx: Float = 0f,
    val columnGapPx: Float = bodyTextSizePx * 2.0f,
    val bgColorArgb: Int = DEFAULT_LIGHT_BG_ARGB,
    val textColorArgb: Int = DEFAULT_LIGHT_TEXT_ARGB,
    val titleTextColorArgb: Int = textColorArgb,
    /** Extra top clip safety applied to hinted first lines of a column. */
    val pageMarginSafeTopPx: Float = 0f,
) {
    val isTwoPage: Boolean
        get() = twoPageMode || (twoPageMinWidthPx > 0f && pageWidthPx >= twoPageMinWidthPx)

    val columnCount: Int
        get() = if (isTwoPage) 2 else 1

    val contentTopPx: Float
        get() = paddingTopPx

    val contentBottomPx: Float
        get() = (pageHeightPx - paddingBottomPx).coerceAtLeast(paddingTopPx + 1f)

    val contentHeightPx: Float
        get() = (contentBottomPx - contentTopPx).coerceAtLeast(1f)

    val columnWidthPx: Float
        get() {
            val inner = pageWidthPx - paddingLeftPx - paddingRightPx
            return if (isTwoPage) {
                ((inner - columnGapPx) * 0.5f).coerceAtLeast(1f)
            } else {
                inner.coerceAtLeast(1f)
            }
        }

    val effectiveTokenSkewX: Float
        get() = if (tokenItalic) tokenTextSkewX else 0f

    val isDarkBackground: Boolean
        get() = MixReadHintStylePolicy.isDarkBackground(bgColorArgb)

    fun columnLeftPx(columnIndex: Int): Float =
        if (columnIndex == 0) paddingLeftPx else paddingLeftPx + columnWidthPx + columnGapPx

    fun columnRightPx(columnIndex: Int): Float = columnLeftPx(columnIndex) + columnWidthPx

    companion object {
        const val DEFAULT_ITALIC_SKEW_X: Float = -0.12f
        const val DEFAULT_ITALIC_OVERHANG_FACTOR: Float = 0.25f
        const val DEFAULT_LIGHT_BG_ARGB: Int = 0xFFF7F5F0.toInt()
        const val DEFAULT_LIGHT_TEXT_ARGB: Int = 0xFF30352F.toInt()
        const val DEFAULT_DARK_BG_ARGB: Int = 0xFF000000.toInt()
        const val DEFAULT_DARK_TEXT_ARGB: Int = 0xFFADADAD.toInt()

        /** Computes the right-leaning visual overhang for an italicized/skewed token. */
        fun italicRightOverhangPx(textSkewX: Float, textSizePx: Float): Float =
            abs(textSkewX) * textSizePx * DEFAULT_ITALIC_OVERHANG_FACTOR

        /** Standard descender-safe underline offset below the baseline. */
        fun underlineOffsetPx(textSizePx: Float, descentPx: Float): Float =
            maxOf(0.16f * textSizePx, descentPx * 0.72f)
    }
}

/**
 * Hit-test result returned when the user taps a MixRead token on a page.
 *
 * Preserves [originalText] and the half-sentence context [snippet] even in Stage 2/3
 * (bare-read / retired) so tapping always supports dictionary lookup, audio, and replay review.
 */
data class MixReadTokenRef(
    val tokenId: String,
    val targetText: String,
    val originalText: String,
    val hint: String?,
    val reading: String?,
    val meaning: String?,
    val pos: String?,
    val level: Int,
    val tier: Int,
    val lang: String,
    val stage: Int,
    val originalStart: Int,
    val originalEnd: Int,
    val snippet: String,
    val chapterIndex: Int,
    val chapterTitle: String,
)

/**
 * Pixel-exact geometry for a rendered MixRead English/target token, its hint, and its underline.
 *
 * Invariant guaranteed by [MixReadPaginator]:
 * `bodyCenterX == hintCenterX == (tokenLeft + tokenRight) * 0.5f`
 * where `bodyVisualWidthPx = bodyWidthPx + italicRightOverhangPx`.
 */
data class MixReadTokenBox(
    val tokenRef: MixReadTokenRef,
    val displayText: String,
    val hintText: String?,
    val tokenLeft: Float,
    val tokenRight: Float,
    val tokenTop: Float,
    val tokenBottom: Float,
    val baselinePx: Float,
    val bodyWidthPx: Float,
    val italicRightOverhangPx: Float,
    val bodyVisualWidthPx: Float,
    val bodyDrawX: Float,
    val bodyCenterX: Float,
    val bodyAscentPx: Float,
    val bodyDescentPx: Float,
    val tokenTextSizePx: Float,
    val tokenTextSkewX: Float,
    val hintDrawX: Float,
    val hintCenterX: Float,
    val hintBaselinePx: Float,
    val hintTopPx: Float,
    val hintWidthPx: Float,
    val hintFontSizePx: Float,
    val hintSpacingPx: Float,
    val hintAscentPx: Float,
    val hintDescentPx: Float,
    val hintAlpha: Float,
    val hintColorArgb: Int,
    val showUnderline: Boolean,
    val underlineY: Float,
    val underlineStartX: Float,
    val underlineEndX: Float,
    val underlineStrokeWidthPx: Float,
    val underlineAlpha: Float,
    val underlineColorArgb: Int,
    val stage: Int,
    val sidePaddingPx: Float,
) {
    val hitLeft: Float get() = tokenLeft
    val hitRight: Float get() = tokenRight
    val hitTop: Float get() = tokenTop
    val hitBottom: Float get() = maxOf(tokenBottom, if (showUnderline) underlineY + underlineStrokeWidthPx else tokenBottom)

    fun contains(x: Float, y: Float, slopPx: Float = 0f): Boolean =
        x >= hitLeft - slopPx && x <= hitRight + slopPx &&
            y >= hitTop - slopPx && y <= hitBottom + slopPx

    fun distanceSquaredToCenter(x: Float, y: Float): Float {
        val cx = (hitLeft + hitRight) * 0.5f
        val cy = (hitTop + hitBottom) * 0.5f
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy
    }
}

/** Drawable element on a laid-out [MixReadLine]. */
sealed interface MixReadRun {
    /**
     * Plain text run (coalesced whenever contiguous to keep draw calls minimal).
     *
     * When [letterSpacingPx] > 0f (continuous CJK justify with no explicit spaces),
     * renderers apply `paint.letterSpacing = letterSpacingPx / textSizePx` strictly
     * between glyphs inside this run (`widthPx = sum(glyphWidths) + (charCount - 1) * letterSpacingPx`).
     */
    data class TextRun(
        val text: String,
        val x: Float,
        val baselinePx: Float,
        val widthPx: Float,
        val textSizePx: Float,
        val colorArgb: Int,
        val isTitle: Boolean,
        val isBold: Boolean,
        val letterSpacingPx: Float = 0f,
        val startCharOffset: Int = 0,
        val endCharOffset: Int = 0,
    ) : MixReadRun

    data class TokenRun(
        val token: MixReadTokenBox,
    ) : MixReadRun
}

/** One laid-out horizontal line belonging to a column inside a [MixReadPage]. */
data class MixReadLine(
    val lineIndex: Int,
    val columnIndex: Int,
    val isTitle: Boolean,
    val isFirstLineOfColumn: Boolean,
    val topPx: Float,
    val bottomPx: Float,
    val baselinePx: Float,
    /** Line-local maximum hint band height (strictly `0f` on lines without visible hints). */
    val hintBandPx: Float,
    /** Extra top pad added above the line so first-line superscript/hint is never clipped. */
    val linePadTopPx: Float,
    val bodyTextSizePx: Float,
    val runs: List<MixReadRun>,
)

/** One rendered page (single column on phones, 2-column spread on landscape tablets). */
data class MixReadPage(
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageIndexInChapter: Int,
    val columnCount: Int,
    val contentTopPx: Float,
    val contentBottomPx: Float,
    val startCharOffset: Int,
    val endCharOffset: Int,
    val lines: List<MixReadLine>,
    val tokens: List<MixReadTokenBox>,
    val isFirstPageOfChapter: Boolean,
    val isLastPageOfChapter: Boolean,
) {
    /**
     * Finds the MixRead token hit at page coordinates ([x], [y]).
     *
     * Direct box hits always win over [touchSlopPx]-expanded hits; ties break by nearest
     * token center so adjacent tokens stay crisp and predictable.
     */
    fun hitTest(x: Float, y: Float, touchSlopPx: Float = 0f): MixReadTokenRef? {
        if (tokens.isEmpty()) return null
        var directBest: MixReadTokenBox? = null
        var directDistSq = Float.POSITIVE_INFINITY
        for (i in tokens.indices) {
            val token = tokens[i]
            if (token.contains(x, y, slopPx = 0f)) {
                val dSq = token.distanceSquaredToCenter(x, y)
                if (dSq < directDistSq) {
                    directDistSq = dSq
                    directBest = token
                }
            }
        }
        if (directBest != null) return directBest.tokenRef
        if (touchSlopPx <= 0f) return null

        var sloppyBest: MixReadTokenBox? = null
        var sloppyDistSq = Float.POSITIVE_INFINITY
        for (i in tokens.indices) {
            val token = tokens[i]
            if (token.contains(x, y, slopPx = touchSlopPx)) {
                val dSq = token.distanceSquaredToCenter(x, y)
                if (dSq < sloppyDistSq) {
                    sloppyDistSq = dSq
                    sloppyBest = token
                }
            }
        }
        return sloppyBest?.tokenRef
    }
}

/** Complete paginated layout for one chapter. */
data class MixReadChapterLayout(
    val chapterIndex: Int,
    val chapterTitle: String,
    val config: MixReadLayoutConfig,
    val pages: List<MixReadPage>,
) {
    val pageCount: Int get() = pages.size

    /** Finds the page index containing chapter character offset [charOffset]. */
    fun pageIndexForOffset(charOffset: Int): Int {
        if (pages.isEmpty()) return 0
        val target = charOffset.coerceAtLeast(0)
        for (i in pages.indices) {
            val page = pages[i]
            if (target < page.endCharOffset || i == pages.lastIndex) return i
        }
        return pages.lastIndex
    }
}

/**
 * Extracts a concise half-sentence original context snippet around `[start, end)` for
 * sentence-replay review cards and word footprints.
 */
object MixReadSnippetExtractor {
    const val MAX_SNIPPET_CHARS: Int = 56
    private const val MIN_SIDE_BEFORE_CLAUSE_BREAK: Int = 6
    private const val MIN_TOTAL_BEFORE_CLAUSE_BREAK: Int = 10

    fun extract(content: String, start: Int, end: Int, maxChars: Int = MAX_SNIPPET_CHARS): String {
        if (content.isEmpty()) return ""
        val safeStart = start.coerceIn(0, content.length)
        val safeEnd = end.coerceIn(safeStart, content.length)
        val budget = maxChars.coerceAtLeast((safeEnd - safeStart).coerceAtLeast(1))

        var left = safeStart
        while (left > 0) {
            val ch = content[left - 1]
            if (isHardBoundary(ch)) break
            if (isClauseBoundary(ch)) {
                val leftLen = safeStart - left
                val currLen = safeEnd - left
                if (leftLen >= MIN_SIDE_BEFORE_CLAUSE_BREAK || currLen >= MIN_TOTAL_BEFORE_CLAUSE_BREAK) {
                    break
                }
            }
            if (safeStart - left >= budget) break
            left--
        }

        var right = safeEnd
        while (right < content.length) {
            val ch = content[right]
            if (isHardBoundary(ch)) {
                if (isClosingTerminal(ch)) right++
                break
            }
            if (isClauseBoundary(ch)) {
                val rightLen = right - safeEnd
                val currLen = right - left
                if (rightLen >= MIN_SIDE_BEFORE_CLAUSE_BREAK || currLen >= MIN_TOTAL_BEFORE_CLAUSE_BREAK) {
                    break
                }
            }
            if (right - safeEnd >= budget) break
            right++
        }

        // Attach an immediately following closing quote when stopped right before it.
        if (right < content.length && isClosingQuote(content[right])) {
            right++
        }
        // Trim leading whitespace/newline and dangling opening clause punctuation.
        while (left < safeStart && (content[left].isWhitespace() || isClauseBoundary(content[left]))) {
            left++
        }
        // Trim trailing whitespace and dangling clause separators.
        while (right > safeEnd && (content[right - 1].isWhitespace() || isClauseBoundary(content[right - 1]))) {
            right--
        }

        // Enforce maxChars centered around [safeStart, safeEnd) when no punctuation appeared.
        var prefixEllipsis = false
        var suffixEllipsis = false
        if (right - left > budget) {
            val tokenLen = safeEnd - safeStart
            if (tokenLen >= budget) {
                left = safeStart
                right = safeEnd
                prefixEllipsis = left > 0
                suffixEllipsis = right < content.length
            } else {
                val extra = budget - tokenLen
                var newLeft = (safeStart - extra / 2).coerceAtLeast(left)
                var newRight = (newLeft + budget).coerceAtMost(right)
                newLeft = (newRight - budget).coerceAtLeast(left)
                prefixEllipsis = newLeft > left
                suffixEllipsis = newRight < right
                left = newLeft
                right = newRight
            }
        }

        val slice = content.substring(left, right).trim()
        if (slice.isEmpty()) return content.substring(safeStart, safeEnd)
        return buildString(slice.length + 2) {
            if (prefixEllipsis) append('…')
            append(slice)
            if (suffixEllipsis) append('…')
        }
    }

    private fun isHardBoundary(ch: Char): Boolean =
        ch == '\n' || ch == '\r' || ch == '。' || ch == '！' || ch == '？' ||
            ch == '；' || ch == '!' || ch == '?' || ch == ';' || ch == '.'

    private fun isClosingTerminal(ch: Char): Boolean =
        ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '.'

    private fun isClauseBoundary(ch: Char): Boolean =
        ch == '，' || ch == '、' || ch == '：' || ch == ',' || ch == ':'

    private fun isClosingQuote(ch: Char): Boolean =
        ch == '”' || ch == '’' || ch == '」' || ch == '』' || ch == '"'
}
