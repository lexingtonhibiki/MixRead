package io.mixread.reader.layout

/**
 * High-performance, zero-chapter-pollution MixRead paginator.
 *
 * Key invariants guaranteed for R16+:
 * 1. **Per-line hint band & safe top pad**: each line computes its own `hintBandPx` and
 *    `linePadTopPx` exclusively from tokens on that line. Plain lines carry `hintBandPx == 0f`
 *    and are never inflated by hints elsewhere in the chapter; first-line superscript/hints
 *    never clip above `contentTopPx`.
 * 2. **Pixel-exact centering**: each English token's box width is
 *    `max(bodyWidth + italicRightOverhang, hintWidth) + sidePadding * 2`, guaranteeing
 *    `bodyCenterX == hintCenterX == (tokenLeft + tokenRight) * 0.5f`.
 * 3. **Descender-safe underline**: `underlineY = baselinePx + max(0.16f * textSize, descent * 0.72f)`,
 *    staying clear of `g/j/p/q/y` descenders.
 * 4. **Symmetric justification**: extra width is distributed strictly across non-token
 *    whitespace (or internal non-token CJK glyph gaps when no whitespace exists), keeping
 *    zero seam shift on both sides of English tokens.
 * 5. **Adaptive single / dual-page spread**: supports phone single-column and tablet
 *    landscape dual-column spreads with uniform page-space `hitTest(x, y)`.
 */
class MixReadPaginator(
    private val measurer: TextMeasurer,
) {
    private data class MetricsKey(
        val textSizeBits: Int,
        val isItalic: Boolean,
        val isBold: Boolean,
    )

    private sealed interface InlineUnit {
        val widthPx: Float
        val startOffset: Int
        val endOffset: Int

        class TextChar(
            val text: String,
            override val widthPx: Float,
            override val startOffset: Int,
            override val endOffset: Int,
            val isWhitespace: Boolean,
            val isIndent: Boolean,
            val isLineStartForbidden: Boolean,
        ) : InlineUnit

        class Token(
            val replacement: MixReadLayoutReplacement,
            val originalText: String,
            val displayText: String,
            val hintText: String?,
            val style: MixReadHintStyle,
            val tokenTextSizePx: Float,
            val tokenTextSkewX: Float,
            val bodyWidthPx: Float,
            val italicRightOverhangPx: Float,
            val bodyVisualWidthPx: Float,
            val bodyAscentPx: Float,
            val bodyDescentPx: Float,
            val hintFontSizePx: Float,
            val hintWidthPx: Float,
            val hintSpacingPx: Float,
            val hintAscentPx: Float,
            val hintDescentPx: Float,
            val hintBandPx: Float,
            val sidePaddingPx: Float,
            override val widthPx: Float,
        ) : InlineUnit {
            override val startOffset: Int get() = replacement.originalStart
            override val endOffset: Int get() = replacement.originalEnd
        }
    }

    /**
     * Paginates one chapter into [MixReadChapterLayout].
     *
     * Supports streaming the first laid-out page immediately via [onFirstPage] for fast
     * first-frame rendering without blocking on the tail of a long chapter.
     */
    fun paginate(
        chapterIndex: Int,
        chapterTitle: String,
        content: String,
        replacements: List<MixReadLayoutReplacement>,
        config: MixReadLayoutConfig,
        includeTitle: Boolean = chapterTitle.isNotBlank(),
        onFirstPage: ((MixReadPage) -> Unit)? = null,
    ): MixReadChapterLayout {
        val metricsCache = HashMap<MetricsKey, FontMetricsInfo>(8)
        fun metrics(sizePx: Float, isItalic: Boolean, isBold: Boolean): FontMetricsInfo {
            val key = MetricsKey(sizePx.toRawBits(), isItalic, isBold)
            return metricsCache.getOrPut(key) { measurer.fontMetrics(sizePx, isItalic, isBold) }
        }

        val orderedReplacements = normalizeReplacements(replacements, content.length)
        val bodyMetrics = metrics(config.bodyTextSizePx, isItalic = false, isBold = false)
        val bodyIndentUnit = if (config.firstLineIndentChars > 0) "　".repeat(config.firstLineIndentChars) else ""
        val bodyIndentWidthPx = if (bodyIndentUnit.isNotEmpty()) {
            measurer.measureText(bodyIndentUnit, config.bodyTextSizePx)
        } else 0f
        val lineSpacingExtraPx = (bodyMetrics.lineHeightPx * (config.lineSpacingMultiplier - 1f)).coerceAtLeast(0f)

        val pages = ArrayList<MixReadPage>()
        var currentColumn = 0
        var y = config.contentTopPx
        var columnHasLines = false
        var pageLines = ArrayList<MixReadLine>(32)
        var pageTokens = ArrayList<MixReadTokenBox>(16)
        var pageStartOffset = Int.MAX_VALUE
        var pageEndOffset = 0
        var globalLineIndex = 0
        var firstPageDelivered = false

        fun flushPage(isLast: Boolean) {
            if (pageLines.isEmpty() && !isLast) return
            val resolvedStart = if (pageStartOffset == Int.MAX_VALUE) 0 else pageStartOffset
            val page = MixReadPage(
                chapterIndex = chapterIndex,
                chapterTitle = chapterTitle,
                pageIndexInChapter = pages.size,
                columnCount = config.columnCount,
                contentTopPx = config.contentTopPx,
                contentBottomPx = config.contentBottomPx,
                startCharOffset = resolvedStart,
                endCharOffset = maxOf(resolvedStart, pageEndOffset),
                lines = pageLines,
                tokens = pageTokens,
                isFirstPageOfChapter = pages.isEmpty(),
                isLastPageOfChapter = isLast,
            )
            pages.add(page)
            if (!firstPageDelivered && onFirstPage != null) {
                firstPageDelivered = true
                onFirstPage.invoke(page)
            }
            pageLines = ArrayList(32)
            pageTokens = ArrayList(16)
            pageStartOffset = Int.MAX_VALUE
            pageEndOffset = 0
            currentColumn = 0
            y = config.contentTopPx
            columnHasLines = false
        }

        fun advanceColumn() {
            if (currentColumn + 1 < config.columnCount) {
                currentColumn++
                y = config.contentTopPx
                columnHasLines = false
            } else {
                flushPage(isLast = false)
            }
        }

        fun emitUnitsLine(
            units: List<InlineUnit>,
            isTitle: Boolean,
            isLastLineOfParagraph: Boolean,
            applyLeadingIndentPx: Float,
            textSizePx: Float,
            textColorArgb: Int,
            baseMetrics: FontMetricsInfo,
            trailingGapPx: Float,
        ) {
            if (units.isEmpty()) return

            // Per-line hint band & ascent/descent calculation — zero chapter-wide pollution.
            var lineHintBandPx = 0f
            var lineAscentPx = baseMetrics.ascentPx
            var lineDescentPx = baseMetrics.descentPx
            var maxHintFontSizePx = 0f
            for (i in units.indices) {
                val unit = units[i]
                if (unit is InlineUnit.Token) {
                    val tokenAscent = unit.bodyAscentPx + unit.hintBandPx
                    if (tokenAscent > lineAscentPx) lineAscentPx = tokenAscent
                    if (unit.hintBandPx > lineHintBandPx) lineHintBandPx = unit.hintBandPx
                    if (unit.hintText != null && unit.hintFontSizePx > maxHintFontSizePx) {
                        maxHintFontSizePx = unit.hintFontSizePx
                    }
                    val tokenDescent = if (unit.style.showUnderline) {
                        val underlineOff = MixReadLayoutConfig.underlineOffsetPx(
                            unit.tokenTextSizePx,
                            unit.bodyDescentPx,
                        )
                        val strokeW = (unit.tokenTextSizePx * 0.035f).coerceAtLeast(0.7f)
                        maxOf(unit.bodyDescentPx, underlineOff + strokeW)
                    } else {
                        unit.bodyDescentPx
                    }
                    if (tokenDescent > lineDescentPx) lineDescentPx = tokenDescent
                }
            }

            val baseLineContentHeight = lineAscentPx + lineDescentPx
            val topSafetyForHint = if (lineHintBandPx > 0f) {
                maxOf(config.pageMarginSafeTopPx, maxHintFontSizePx * 0.12f)
            } else {
                0f
            }

            // Predict column wrap before finalizing isFirstLineOfColumn.
            var tentativePadTop = if (!columnHasLines) topSafetyForHint else 0f
            if (columnHasLines && y + tentativePadTop + baseLineContentHeight > config.contentBottomPx) {
                advanceColumn()
                tentativePadTop = topSafetyForHint
            }

            val isFirstLineOfColumn = !columnHasLines
            val linePadTopPx = tentativePadTop
            val lineTopPx = y
            val baselinePx = lineTopPx + linePadTopPx + lineAscentPx
            val lineBottomPx = baselinePx + lineDescentPx
            val colLeft = config.columnLeftPx(currentColumn)
            val colWidth = config.columnWidthPx

            // Measure raw natural width (trim trailing non-token whitespace from visual edge when justifying).
            var visualCount = units.size
            while (visualCount > 1) {
                val tail = units[visualCount - 1]
                if (tail is InlineUnit.TextChar && tail.isWhitespace && !tail.isIndent) {
                    visualCount--
                } else break
            }

            var naturalWidth = applyLeadingIndentPx
            for (i in 0 until visualCount) {
                naturalWidth += units[i].widthPx
            }

            // Compute justification extras strictly on non-token gaps.
            val canJustify = !isTitle && config.justify && !isLastLineOfParagraph && visualCount > 1
            val residualWidth = if (canJustify) (colWidth - naturalWidth).coerceAtLeast(0f) else 0f

            // Priority 1: explicit non-token whitespace slots (never immediately adjacent to tokens).
            val spaceSlotIndices = if (residualWidth > 0.01f) {
                val slots = IntArray(visualCount)
                var count = 0
                for (i in 0 until visualCount) {
                    val u = units[i]
                    if (u is InlineUnit.TextChar && u.isWhitespace && !u.isIndent) {
                        val prevIsToken = i > 0 && units[i - 1] is InlineUnit.Token
                        val nextIsToken = i + 1 < visualCount && units[i + 1] is InlineUnit.Token
                        if (!prevIsToken && !nextIsToken) {
                            slots[count++] = i
                        }
                    }
                }
                if (count > 0) slots.copyOf(count) else null
            } else null

            // Priority 2: internal non-token inter-character gaps when no eligible spaces exist
            // (classic continuous CJK prose). Seam gaps touching English tokens stay strictly 0f.
            var internalCharGapCount = 0
            if (residualWidth > 0.01f && spaceSlotIndices == null) {
                for (i in 0 until visualCount - 1) {
                    val a = units[i]
                    val b = units[i + 1]
                    if (a is InlineUnit.TextChar && b is InlineUnit.TextChar && !a.isIndent && !b.isIndent) {
                        internalCharGapCount++
                    }
                }
            }

            val extraPerSpace = if (spaceSlotIndices != null && spaceSlotIndices.isNotEmpty()) {
                (residualWidth / spaceSlotIndices.size).coerceAtMost(config.maxJustifyExtraPerGapPx)
            } else 0f

            val extraPerCharGap = if (spaceSlotIndices == null && internalCharGapCount > 0) {
                (residualWidth / internalCharGapCount).coerceAtMost(config.maxJustifyExtraPerGapPx)
            } else 0f

            var startX = colLeft + applyLeadingIndentPx
            if (isTitle && config.titleAlignment == MixReadTitleAlignment.CENTER) {
                startX = colLeft + ((colWidth - naturalWidth) * 0.5f).coerceAtLeast(0f)
            }

            val spaceSlotSet = if (spaceSlotIndices != null) {
                val flags = BooleanArray(visualCount)
                for (idx in spaceSlotIndices) flags[idx] = true
                flags
            } else null

            val runs = ArrayList<MixReadRun>(8)
            val textBuf = StringBuilder(64)
            var runStartX = startX
            var runWidth = 0f
            var runCharCount = 0
            var runStartOffset = 0
            var runEndOffset = 0
            var runHasLetterSpacing = false
            var runIsIndent = false
            var cursorX = startX

            fun flushTextRun() {
                if (textBuf.isEmpty()) return
                val ls = if (runHasLetterSpacing && runCharCount > 1) extraPerCharGap else 0f
                val run = MixReadRun.TextRun(
                    text = textBuf.toString(),
                    x = runStartX,
                    baselinePx = baselinePx,
                    widthPx = runWidth,
                    textSizePx = textSizePx,
                    colorArgb = textColorArgb,
                    isTitle = isTitle,
                    isBold = isTitle,
                    letterSpacingPx = ls,
                    startCharOffset = runStartOffset,
                    endCharOffset = runEndOffset,
                )
                runs.add(run)
                textBuf.setLength(0)
                runWidth = 0f
                runCharCount = 0
                runHasLetterSpacing = false
                runIsIndent = false
            }

            for (i in 0 until visualCount) {
                val unit = units[i]
                if (!isTitle) {
                    if (unit.startOffset < pageStartOffset) pageStartOffset = unit.startOffset
                    if (unit.endOffset > pageEndOffset) pageEndOffset = unit.endOffset
                }
                when (unit) {
                    is InlineUnit.TextChar -> {
                        val isSpaceSlot = spaceSlotSet != null && spaceSlotSet[i]
                        if (isSpaceSlot) {
                            flushTextRun()
                            cursorX += unit.widthPx + extraPerSpace
                            continue
                        }
                        if (textBuf.isNotEmpty() && runIsIndent != unit.isIndent) {
                            flushTextRun()
                        }
                        if (textBuf.isEmpty()) {
                            runStartX = cursorX
                            runStartOffset = unit.startOffset
                            runWidth = 0f
                            runCharCount = 0
                            runHasLetterSpacing = false
                            runIsIndent = unit.isIndent
                        }
                        val nextUnit = if (i + 1 < visualCount) units[i + 1] else null
                        val addCharGap = extraPerCharGap > 0f && !unit.isIndent &&
                            nextUnit is InlineUnit.TextChar && !nextUnit.isIndent
                        val advance = unit.widthPx + if (addCharGap) extraPerCharGap else 0f
                        textBuf.append(unit.text)
                        runWidth += advance
                        runCharCount++
                        if (addCharGap) runHasLetterSpacing = true
                        runEndOffset = unit.endOffset
                        cursorX += advance
                    }

                    is InlineUnit.Token -> {
                        flushTextRun()
                        val tokenLeft = cursorX
                        val tokenRight = tokenLeft + unit.widthPx
                        // Exact invariant: bodyCenterX == hintCenterX == (tokenLeft + tokenRight) * 0.5f.
                        val centerX = (tokenLeft + tokenRight) * 0.5f
                        val bodyDrawX = centerX - unit.bodyVisualWidthPx * 0.5f
                        val bodyTopPx = baselinePx - unit.bodyAscentPx
                        val hintBaselinePx = if (unit.hintText != null) {
                            bodyTopPx - unit.hintSpacingPx - unit.hintDescentPx
                        } else baselinePx
                        val hintTopPx = if (unit.hintText != null) {
                            hintBaselinePx - unit.hintAscentPx
                        } else bodyTopPx
                        val hintDrawX = centerX - unit.hintWidthPx * 0.5f
                        val underlineY = baselinePx + MixReadLayoutConfig.underlineOffsetPx(
                            unit.tokenTextSizePx,
                            unit.bodyDescentPx,
                        )
                        val strokeWidth = (unit.tokenTextSizePx * 0.035f).coerceAtLeast(0.7f)
                        val tokenTop = if (unit.hintText != null) minOf(hintTopPx, bodyTopPx) else bodyTopPx
                        val tokenBottom = if (unit.style.showUnderline) {
                            maxOf(baselinePx + unit.bodyDescentPx, underlineY + strokeWidth)
                        } else {
                            baselinePx + unit.bodyDescentPx
                        }

                        val snippet = MixReadSnippetExtractor.extract(
                            content = content,
                            start = unit.replacement.originalStart,
                            end = unit.replacement.originalEnd,
                        )
                        val tokenRef = MixReadTokenRef(
                            tokenId = unit.replacement.tokenId,
                            targetText = unit.replacement.targetText,
                            originalText = unit.originalText,
                            hint = unit.replacement.hint,
                            reading = unit.replacement.reading,
                            meaning = unit.replacement.meaning,
                            pos = unit.replacement.pos,
                            level = unit.replacement.level,
                            tier = unit.replacement.tier,
                            lang = unit.replacement.lang,
                            stage = unit.style.stage,
                            originalStart = unit.replacement.originalStart,
                            originalEnd = unit.replacement.originalEnd,
                            snippet = snippet,
                            chapterIndex = chapterIndex,
                            chapterTitle = chapterTitle,
                        )
                        val box = MixReadTokenBox(
                            tokenRef = tokenRef,
                            displayText = unit.displayText,
                            hintText = unit.hintText,
                            tokenLeft = tokenLeft,
                            tokenRight = tokenRight,
                            tokenTop = tokenTop,
                            tokenBottom = tokenBottom,
                            baselinePx = baselinePx,
                            bodyWidthPx = unit.bodyWidthPx,
                            italicRightOverhangPx = unit.italicRightOverhangPx,
                            bodyVisualWidthPx = unit.bodyVisualWidthPx,
                            bodyDrawX = bodyDrawX,
                            bodyCenterX = bodyDrawX + unit.bodyVisualWidthPx * 0.5f,
                            bodyAscentPx = unit.bodyAscentPx,
                            bodyDescentPx = unit.bodyDescentPx,
                            tokenTextSizePx = unit.tokenTextSizePx,
                            tokenTextSkewX = unit.tokenTextSkewX,
                            hintDrawX = hintDrawX,
                            hintCenterX = hintDrawX + unit.hintWidthPx * 0.5f,
                            hintBaselinePx = hintBaselinePx,
                            hintTopPx = hintTopPx,
                            hintWidthPx = unit.hintWidthPx,
                            hintFontSizePx = unit.hintFontSizePx,
                            hintSpacingPx = unit.hintSpacingPx,
                            hintAscentPx = unit.hintAscentPx,
                            hintDescentPx = unit.hintDescentPx,
                            hintAlpha = unit.style.hintAlpha,
                            hintColorArgb = unit.style.hintColorArgb(textColorArgb),
                            showUnderline = unit.style.showUnderline,
                            underlineY = underlineY,
                            underlineStartX = bodyDrawX,
                            underlineEndX = bodyDrawX + unit.bodyWidthPx,
                            underlineStrokeWidthPx = strokeWidth,
                            underlineAlpha = unit.style.underlineAlpha,
                            underlineColorArgb = unit.style.underlineColorArgb(textColorArgb),
                            stage = unit.style.stage,
                            sidePaddingPx = unit.sidePaddingPx,
                        )
                        runs.add(MixReadRun.TokenRun(box))
                        pageTokens.add(box)
                        cursorX = tokenRight
                    }
                }
            }
            flushTextRun()

            pageLines.add(
                MixReadLine(
                    lineIndex = globalLineIndex++,
                    columnIndex = currentColumn,
                    isTitle = isTitle,
                    isFirstLineOfColumn = isFirstLineOfColumn,
                    topPx = lineTopPx,
                    bottomPx = lineBottomPx,
                    baselinePx = baselinePx,
                    hintBandPx = lineHintBandPx,
                    linePadTopPx = linePadTopPx,
                    bodyTextSizePx = textSizePx,
                    runs = runs,
                ),
            )
            columnHasLines = true
            y = lineBottomPx + trailingGapPx
        }

        fun layoutUnitsParagraph(
            units: List<InlineUnit>,
            isTitle: Boolean,
            firstLineIndentPx: Float,
            textSizePx: Float,
            textColorArgb: Int,
            baseMetrics: FontMetricsInfo,
            lineGapPx: Float,
            paragraphBottomGapPx: Float,
        ) {
            if (units.isEmpty()) return
            val colWidth = config.columnWidthPx
            var lineStart = 0
            var isFirstLine = true
            while (lineStart < units.size) {
                val indent = if (isFirstLine) firstLineIndentPx else 0f
                val maxW = (colWidth - indent).coerceAtLeast(1f)
                var lineEnd = lineStart
                var sumW = 0f
                while (lineEnd < units.size) {
                    val u = units[lineEnd]
                    // Always place at least one unit per line to guarantee forward progress.
                    if (lineEnd > lineStart && sumW + u.widthPx > maxW) {
                        // Avoid wrapping on trailing space right at the margin.
                        if (u is InlineUnit.TextChar && u.isWhitespace && !u.isIndent) {
                            sumW += u.widthPx
                            lineEnd++
                            break
                        }
                        break
                    }
                    sumW += u.widthPx
                    lineEnd++
                }
                // Light kinshoku: pull 1 char down if the next line would begin with closing punctuation.
                if (lineEnd < units.size && lineEnd - lineStart > 1) {
                    val nextUnit = units[lineEnd]
                    val lastUnit = units[lineEnd - 1]
                    if (nextUnit is InlineUnit.TextChar && nextUnit.isLineStartForbidden &&
                        lastUnit is InlineUnit.TextChar && !lastUnit.isIndent
                    ) {
                        lineEnd--
                    }
                }
                // Trim leading blank spaces on wrapped continuation lines.
                if (!isFirstLine) {
                    while (lineStart < lineEnd) {
                        val u = units[lineStart]
                        if (u is InlineUnit.TextChar && u.isWhitespace && !u.isIndent) {
                            lineStart++
                        } else break
                    }
                }
                if (lineStart >= lineEnd) {
                    // Edge case: continuation slice held only whitespace; advance past it.
                    lineStart = lineEnd
                    continue
                }
                val isLastLine = lineEnd >= units.size
                emitUnitsLine(
                    units = units.subList(lineStart, lineEnd),
                    isTitle = isTitle,
                    isLastLineOfParagraph = isLastLine,
                    applyLeadingIndentPx = if (isFirstLine) firstLineIndentPx else 0f,
                    textSizePx = textSizePx,
                    textColorArgb = textColorArgb,
                    baseMetrics = baseMetrics,
                    trailingGapPx = if (isLastLine) paragraphBottomGapPx else lineGapPx,
                )
                lineStart = lineEnd
                isFirstLine = false
            }
        }

        // 1. Optional chapter title
        if (includeTitle && chapterTitle.isNotBlank()) {
            val titleMetrics = metrics(config.titleTextSizePx, isItalic = false, isBold = true)
            val titleWidths = measurer.measureCharWidths(chapterTitle, config.titleTextSizePx, isBold = true)
            val titleUnits = ArrayList<InlineUnit>(chapterTitle.length)
            var ti = 0
            while (ti < chapterTitle.length) {
                val step = codeUnitStep(chapterTitle, ti)
                val ch = chapterTitle.substring(ti, ti + step)
                titleUnits.add(
                    InlineUnit.TextChar(
                        text = ch,
                        widthPx = titleWidths[ti],
                        startOffset = 0,
                        endOffset = 0,
                        isWhitespace = ch[0].isWhitespace(),
                        isIndent = false,
                        isLineStartForbidden = step == 1 && isLineStartForbidden(ch[0]),
                    ),
                )
                ti += step
            }
            val titleLineGap = (titleMetrics.lineHeightPx * 0.25f).coerceAtLeast(0f)
            layoutUnitsParagraph(
                units = titleUnits,
                isTitle = true,
                firstLineIndentPx = 0f,
                textSizePx = config.titleTextSizePx,
                textColorArgb = config.titleTextColorArgb,
                baseMetrics = titleMetrics,
                lineGapPx = titleLineGap,
                paragraphBottomGapPx = config.titleBottomSpacingPx,
            )
        }

        // 2. Single-pass paragraph split + O(N + R) replacement pointer walk.
        var repCursor = 0
        var paraStart = 0
        val contentLen = content.length
        while (paraStart <= contentLen) {
            var paraEnd = paraStart
            while (paraEnd < contentLen && content[paraEnd] != '\n') paraEnd++
            val rawEnd = if (paraEnd > paraStart && content[paraEnd - 1] == '\r') paraEnd - 1 else paraEnd

            if (rawEnd > paraStart) {
                val paraText = content.substring(paraStart, rawEnd)
                if (paraText.isNotBlank()) {
                    // Advance pointer past replacements strictly before this paragraph.
                    while (repCursor < orderedReplacements.size &&
                        orderedReplacements[repCursor].originalEnd <= paraStart
                    ) {
                        repCursor++
                    }

                    val startsWithIndent = paraText[0] == '　' || paraText[0] == ' ' || paraText[0] == '\t'
                    val applyAutoIndent = !startsWithIndent && bodyIndentWidthPx > 0f
                    val paraUnits = ArrayList<InlineUnit>(paraText.length)
                    var pos = paraStart
                    var localCursor = repCursor

                    fun appendPlainSegment(segStart: Int, segEnd: Int) {
                        if (segEnd <= segStart) return
                        val seg = content.substring(segStart, segEnd)
                        val widths = measurer.measureCharWidths(seg, config.bodyTextSizePx)
                        var i = 0
                        while (i < seg.length) {
                            val step = codeUnitStep(seg, i)
                            val ch = seg.substring(i, i + step)
                            val isWs = ch[0].isWhitespace()
                            val isIndentChar = segStart == paraStart && startsWithIndent && isWs && i < config.firstLineIndentChars
                            paraUnits.add(
                                InlineUnit.TextChar(
                                    text = ch,
                                    widthPx = widths[i],
                                    startOffset = segStart + i,
                                    endOffset = segStart + i + step,
                                    isWhitespace = isWs,
                                    isIndent = isIndentChar,
                                    isLineStartForbidden = step == 1 && isLineStartForbidden(ch[0]),
                                ),
                            )
                            i += step
                        }
                    }

                    while (pos < rawEnd) {
                        val rep = if (localCursor < orderedReplacements.size) {
                            orderedReplacements[localCursor]
                        } else null
                        if (rep != null && rep.originalStart >= pos && rep.originalEnd <= rawEnd) {
                            appendPlainSegment(pos, rep.originalStart)
                            val originalText = content.substring(rep.originalStart, rep.originalEnd)
                            paraUnits.add(
                                buildTokenUnit(
                                    rep = rep,
                                    originalText = originalText,
                                    config = config,
                                    metricsProvider = ::metrics,
                                ),
                            )
                            pos = rep.originalEnd
                            localCursor++
                        } else if (rep != null && rep.originalStart < rawEnd) {
                            // Replacement spans across paragraph line break or overlaps; skip safely.
                            localCursor++
                        } else {
                            appendPlainSegment(pos, rawEnd)
                            pos = rawEnd
                        }
                    }
                    repCursor = localCursor

                    layoutUnitsParagraph(
                        units = paraUnits,
                        isTitle = false,
                        firstLineIndentPx = if (applyAutoIndent) bodyIndentWidthPx else 0f,
                        textSizePx = config.bodyTextSizePx,
                        textColorArgb = config.textColorArgb,
                        baseMetrics = bodyMetrics,
                        lineGapPx = lineSpacingExtraPx,
                        paragraphBottomGapPx = config.paragraphSpacingPx,
                    )
                } else {
                    y += bodyMetrics.lineHeightPx * 0.5f
                }
            }
            if (paraEnd >= contentLen) break
            paraStart = paraEnd + 1
        }

        flushPage(isLast = true)
        return MixReadChapterLayout(
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            config = config,
            pages = pages,
        )
    }

    private fun buildTokenUnit(
        rep: MixReadLayoutReplacement,
        originalText: String,
        config: MixReadLayoutConfig,
        metricsProvider: (Float, Boolean, Boolean) -> FontMetricsInfo,
    ): InlineUnit.Token {
        val style = MixReadHintStylePolicy.resolve(
            stage = rep.stage,
            bgArgb = config.bgColorArgb,
            hintsEnabled = config.hintsEnabled,
        ).let { resolved ->
            // Respect explicit caller suppression (e.g. blank hint or stage >= 2).
            val showHint = resolved.showHint && rep.showHint && !rep.hint.isNullOrBlank()
            val showUnderline = resolved.showUnderline && rep.showUnderline
            if (showHint == resolved.showHint && showUnderline == resolved.showUnderline) resolved
            else resolved.copy(
                showHint = showHint,
                hintAlpha = if (showHint) resolved.hintAlpha else 0f,
                showUnderline = showUnderline,
                underlineAlpha = if (showUnderline) resolved.underlineAlpha else 0f,
            )
        }
        val effectiveHint = if (style.showHint) rep.hint?.takeIf { it.isNotBlank() } else null
        val displayText = rep.targetText
        val skewX = config.effectiveTokenSkewX

        var tokenTextSize = config.bodyTextSizePx
        fun measureAt(sizePx: Float): InlineUnit.Token {
            val bodyWidth = measurer.measureText(
                text = displayText,
                textSizePx = sizePx,
                isItalic = config.tokenItalic,
                textSkewX = skewX,
            )
            val overhang = MixReadLayoutConfig.italicRightOverhangPx(skewX, sizePx)
            val bodyVisualWidth = bodyWidth + overhang
            val tokenMetrics = metricsProvider(sizePx, config.tokenItalic, false)

            val hintFontSize = sizePx * config.hintScale
            val hintWidth = if (effectiveHint != null) {
                measurer.measureText(effectiveHint, hintFontSize)
            } else 0f
            val hintMetrics = if (effectiveHint != null) {
                metricsProvider(hintFontSize, false, false)
            } else null
            val hintSpacing = if (effectiveHint != null) sizePx * config.hintSpacingEm else 0f
            val hintBand = if (hintMetrics != null) {
                hintMetrics.ascentPx + hintMetrics.descentPx + hintSpacing
            } else 0f
            val sidePad = sizePx * config.tokenSidePaddingEm
            val totalWidth = maxOf(bodyVisualWidth, hintWidth) + sidePad * 2f

            return InlineUnit.Token(
                replacement = rep,
                originalText = originalText,
                displayText = displayText,
                hintText = effectiveHint,
                style = style,
                tokenTextSizePx = sizePx,
                tokenTextSkewX = skewX,
                bodyWidthPx = bodyWidth,
                italicRightOverhangPx = overhang,
                bodyVisualWidthPx = bodyVisualWidth,
                bodyAscentPx = tokenMetrics.ascentPx,
                bodyDescentPx = tokenMetrics.descentPx,
                hintFontSizePx = hintFontSize,
                hintWidthPx = hintWidth,
                hintSpacingPx = hintSpacing,
                hintAscentPx = hintMetrics?.ascentPx ?: 0f,
                hintDescentPx = hintMetrics?.descentPx ?: 0f,
                hintBandPx = hintBand,
                sidePaddingPx = sidePad,
                widthPx = totalWidth,
            )
        }

        var measured = measureAt(tokenTextSize)
        val maxColWidth = config.columnWidthPx
        if (measured.widthPx > maxColWidth && maxColWidth > 0f) {
            val scale = (maxColWidth / measured.widthPx).coerceAtLeast(0.35f)
            tokenTextSize = config.bodyTextSizePx * scale
            measured = measureAt(tokenTextSize)
            // Guard against non-linear font rounding leaving the token 1px wider than the column.
            if (measured.widthPx > maxColWidth && tokenTextSize > 1f) {
                val tightScale = (maxColWidth / measured.widthPx).coerceAtMost(0.99f)
                measured = measureAt((tokenTextSize * tightScale).coerceAtLeast(1f))
            }
        }
        return measured
    }

    private fun normalizeReplacements(
        replacements: List<MixReadLayoutReplacement>,
        contentLength: Int,
    ): List<MixReadLayoutReplacement> {
        if (replacements.isEmpty()) return emptyList()
        val sorted = if (isSortedByStart(replacements)) replacements else replacements.sortedBy { it.originalStart }
        val valid = ArrayList<MixReadLayoutReplacement>(sorted.size)
        var lastEnd = 0
        for (i in sorted.indices) {
            val r = sorted[i]
            if (r.originalStart >= lastEnd &&
                r.originalEnd > r.originalStart &&
                r.originalEnd <= contentLength &&
                r.targetText.isNotEmpty()
            ) {
                valid.add(r)
                lastEnd = r.originalEnd
            }
        }
        return valid
    }

    private fun isSortedByStart(list: List<MixReadLayoutReplacement>): Boolean {
        for (i in 1 until list.size) {
            if (list[i].originalStart < list[i - 1].originalStart) return false
        }
        return true
    }

    private fun codeUnitStep(s: String, index: Int): Int =
        if (Character.isHighSurrogate(s[index]) && index + 1 < s.length &&
            Character.isLowSurrogate(s[index + 1])
        ) 2 else 1

    private fun isLineStartForbidden(ch: Char): Boolean = when (ch) {
        '，', '。', '！', '？', '；', '：', '、', '」', '』', '”', '’', '）', '》', '】',
        ',', '.', '!', '?', ';', ':', ')', ']', '}',
        -> true
        else -> false
    }
}
