package io.mixread.reader.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadPaginatorTest {
    private val measurer = FakeTextMeasurer()
    private val paginator = MixReadPaginator(measurer)

    private fun baseConfig(
        pageWidthPx: Float = 1080f,
        pageHeightPx: Float = 2200f,
        bodyTextSizePx: Float = 48f,
        hintScale: Float = 0.42f,
        hintSpacingEm: Float = 0.08f,
        bgColorArgb: Int = MixReadLayoutConfig.DEFAULT_LIGHT_BG_ARGB,
        textColorArgb: Int = MixReadLayoutConfig.DEFAULT_LIGHT_TEXT_ARGB,
        twoPageMode: Boolean = false,
        justify: Boolean = true,
    ) = MixReadLayoutConfig(
        pageWidthPx = pageWidthPx,
        pageHeightPx = pageHeightPx,
        paddingLeftPx = 48f,
        paddingRightPx = 48f,
        paddingTopPx = 80f,
        paddingBottomPx = 80f,
        bodyTextSizePx = bodyTextSizePx,
        hintScale = hintScale,
        hintSpacingEm = hintSpacingEm,
        bgColorArgb = bgColorArgb,
        textColorArgb = textColorArgb,
        twoPageMode = twoPageMode,
        justify = justify,
    )

    @Test
    fun `hint band is strictly per line with zero chapter wide pollution`() {
        val plainPara = "他静静地看着窗外的雨滴落在青石板上，思绪飘得很远很远。"
        val hintedPara = "他的情绪暂时稳定了下来，内心构筑起新的防御结构。"
        val content = "$plainPara\n$hintedPara"

        val tempStart = content.indexOf("暂时")
        val stableStart = content.indexOf("稳定")
        val replacements = listOf(
            MixReadLayoutReplacement(tempStart, tempStart + 2, "w1", "temporarily", hint = "暂时地"),
            MixReadLayoutReplacement(stableStart, stableStart + 2, "w2", "stable", hint = "稳定的"),
        )

        val config = baseConfig(hintScale = 0.60f, hintSpacingEm = 0.25f)
        val withoutHints = paginator.paginate(0, "", content, emptyList(), config, includeTitle = false)
        val withHints = paginator.paginate(0, "", content, replacements, config, includeTitle = false)

        val plainLineWithHints = withHints.pages.first().lines.first()
        val plainLineWithoutHints = withoutHints.pages.first().lines.first()
        assertEquals(0f, plainLineWithHints.hintBandPx, 1e-5f)
        assertEquals(
            plainLineWithoutHints.bottomPx - plainLineWithoutHints.topPx,
            plainLineWithHints.bottomPx - plainLineWithHints.topPx,
            1e-4f,
        )

        val hintedLines = withHints.pages.first().lines.filter { line ->
            line.runs.any { it is MixReadRun.TokenRun && it.token.hintText != null }
        }
        assertTrue(hintedLines.isNotEmpty())
        assertTrue(hintedLines.all { it.hintBandPx > 0f })
    }

    @Test
    fun `first line large superscript hint is never clipped above contentTopPx`() {
        val content = "这是一个暂时稳定的结构，用来验证首行大号上标绝对不会被裁切。"
        val start = content.indexOf("暂时")
        val config = baseConfig(hintScale = 0.60f, hintSpacingEm = 0.25f)
        val layout = paginator.paginate(
            chapterIndex = 0,
            chapterTitle = "",
            content = content,
            replacements = listOf(
                MixReadLayoutReplacement(start, start + 2, "temp", "temporarily", hint = "暂时地"),
            ),
            config = config,
            includeTitle = false,
        )
        val page = layout.pages.first()
        val firstLine = page.lines.first()
        assertTrue(firstLine.isFirstLineOfColumn)
        assertTrue(firstLine.linePadTopPx > 0f)
        val token = page.tokens.single()
        assertTrue(
            "hintTopPx=${token.hintTopPx} must be >= contentTopPx=${config.contentTopPx}",
            token.hintTopPx >= config.contentTopPx,
        )
    }

    @Test
    fun `token body and hint are strictly centered with italic right overhang accounted`() {
        val content = "他暂时保持稳定，重建了整个结构，也理解了简洁的重要性。"
        val words = listOf(
            Triple("暂时", "temporarily", "暂时地"),
            Triple("稳定", "stable", "稳定的"),
            Triple("结构", "structure", "结构"),
            // Hint deliberately wider than body text to test both max() branches.
            Triple("简洁", "a", "非常非常长的解释提示词"),
        )
        val replacements = words.map { (zh, en, hint) ->
            val idx = content.indexOf(zh)
            MixReadLayoutReplacement(idx, idx + zh.length, en, en, hint = hint)
        }
        val config = baseConfig(bodyTextSizePx = 48f)
        val layout = paginator.paginate(0, "", content, replacements, config, includeTitle = false)
        val tokens = layout.pages.flatMap { it.tokens }
        assertEquals(words.size, tokens.size)

        for (token in tokens) {
            val boxCenter = (token.tokenLeft + token.tokenRight) * 0.5f
            val expectedOverhang = MixReadLayoutConfig.italicRightOverhangPx(
                config.effectiveTokenSkewX,
                token.tokenTextSizePx,
            )
            assertEquals(expectedOverhang, token.italicRightOverhangPx, 1e-4f)
            assertTrue(token.italicRightOverhangPx > 0f)
            assertEquals(token.bodyWidthPx + token.italicRightOverhangPx, token.bodyVisualWidthPx, 1e-4f)
            assertEquals(
                maxOf(token.bodyVisualWidthPx, token.hintWidthPx) + token.sidePaddingPx * 2f,
                token.tokenRight - token.tokenLeft,
                1e-3f,
            )
            assertEquals(boxCenter, token.bodyCenterX, 1e-3f)
            assertEquals(boxCenter, token.hintCenterX, 1e-3f)
            assertEquals(boxCenter, token.bodyDrawX + token.bodyVisualWidthPx * 0.5f, 1e-3f)
            assertEquals(boxCenter, token.hintDrawX + token.hintWidthPx * 0.5f, 1e-3f)
        }
    }

    @Test
    fun `underline clears descenders for g j p q y`() {
        val content = "这是一个例子。"
        val idx = content.indexOf("例子")
        val config = baseConfig(bodyTextSizePx = 50f)
        val layout = paginator.paginate(
            chapterIndex = 0,
            chapterTitle = "",
            content = content,
            replacements = listOf(MixReadLayoutReplacement(idx, idx + 2, "gj", "gjpqy", hint = "下伸字母")),
            config = config,
            includeTitle = false,
        )
        val token = layout.pages.first().tokens.single()
        val expectedOffset = maxOf(0.16f * token.tokenTextSizePx, token.bodyDescentPx * 0.72f)
        assertEquals(token.baselinePx + expectedOffset, token.underlineY, 1e-4f)
        assertTrue(token.underlineY - token.baselinePx >= 0.16f * token.tokenTextSizePx)
        // Strictly deeper than R15's buggy 0.12em underline.
        assertTrue(token.underlineY - token.baselinePx > 0.12f * token.tokenTextSizePx)
    }

    @Test
    fun `dark mode token boxes apply direct WCAG alphas without double multiplication`() {
        val content = "他初见稳定，也早已眼熟结构，甚至已经裸读历史。"
        val replacements = listOf(
            MixReadLayoutReplacement(content.indexOf("稳定"), content.indexOf("稳定") + 2, "w0", "stable", hint = "稳定", stage = 0),
            MixReadLayoutReplacement(content.indexOf("结构"), content.indexOf("结构") + 2, "w1", "structure", hint = "结构", stage = 1),
            MixReadLayoutReplacement(content.indexOf("历史"), content.indexOf("历史") + 2, "w2", "history", hint = "历史", stage = 2),
        )
        val darkConfig = baseConfig(
            bgColorArgb = MixReadLayoutConfig.DEFAULT_DARK_BG_ARGB,
            textColorArgb = MixReadLayoutConfig.DEFAULT_DARK_TEXT_ARGB,
        )
        val layout = paginator.paginate(0, "", content, replacements, darkConfig, includeTitle = false)
        val tokensById = layout.pages.flatMap { it.tokens }.associateBy { it.tokenRef.tokenId }

        val t0 = tokensById.getValue("w0")
        assertEquals("稳定", t0.hintText)
        assertEquals(0.76f, t0.hintAlpha, 1e-6f)
        assertEquals(0.42f, t0.underlineAlpha, 1e-6f)
        assertTrue(t0.showUnderline)

        val t1 = tokensById.getValue("w1")
        assertEquals("结构", t1.hintText)
        assertEquals(0.55f, t1.hintAlpha, 1e-6f)
        assertEquals(0.42f, t1.underlineAlpha, 1e-6f)
        assertTrue(t1.showUnderline)

        // Stage 2 bare-read: hint and underline gone, hit target still alive!
        val t2 = tokensById.getValue("w2")
        assertNull(t2.hintText)
        assertEquals(0f, t2.hintAlpha, 1e-6f)
        assertEquals(false, t2.showUnderline)
        val hit = layout.pages.first().hitTest(
            (t2.hitLeft + t2.hitRight) * 0.5f,
            (t2.hitTop + t2.hitBottom) * 0.5f,
        )
        assertNotNull(hit)
        assertEquals("w2", hit?.tokenId)
        assertEquals("历史", hit?.originalText)
        assertEquals("历史", hit?.hint) // preserved on ref for lookup card
    }

    @Test
    fun `justify distributes space only across non token gaps with zero symmetric token seam offset`() {
        val content = "alpha beta gamma 暂时 delta epsilon zeta eta theta iota kappa lambda"
        val idx = content.indexOf("暂时")
        val config = baseConfig(pageWidthPx = 900f, bodyTextSizePx = 40f, justify = true)
        val layout = paginator.paginate(
            chapterIndex = 0,
            chapterTitle = "",
            content = content,
            replacements = listOf(MixReadLayoutReplacement(idx, idx + 2, "temp", "temporarily", hint = "暂时")),
            config = config,
            includeTitle = false,
        )
        val firstLine = layout.pages.first().lines.first()
        val tokenIdx = firstLine.runs.indexOfFirst { it is MixReadRun.TokenRun }
        assertTrue("Expected token strictly inside line 1, got tokenIdx=$tokenIdx / ${firstLine.runs.size}", tokenIdx > 0 && tokenIdx < firstLine.runs.lastIndex)

        val token = (firstLine.runs[tokenIdx] as MixReadRun.TokenRun).token
        val prevRun = firstLine.runs[tokenIdx - 1] as MixReadRun.TextRun
        val nextRun = firstLine.runs[tokenIdx + 1] as MixReadRun.TextRun
        val leftSeam = token.tokenLeft - (prevRun.x + prevRun.widthPx)
        val rightSeam = nextRun.x - token.tokenRight
        assertEquals(0f, leftSeam, 1e-3f)
        assertEquals(0f, rightSeam, 1e-3f)
        // Explicit spaces immediately flanking the token were NOT stretched.
        assertTrue(prevRun.text.endsWith(" "))
        assertTrue(nextRun.text.startsWith(" "))

        // Pure continuous CJK line with token also has zero seam shift on both sides.
        val cjk = "清晨的风暂时停下脚步抬头望向辽阔无垠的天空与远方云海。"
        val cjkIdx = cjk.indexOf("暂时")
        val cjkConfig = baseConfig(pageWidthPx = 760f, bodyTextSizePx = 40f, justify = true)
        val cjkLayout = paginator.paginate(
            chapterIndex = 0,
            chapterTitle = "",
            content = cjk,
            replacements = listOf(MixReadLayoutReplacement(cjkIdx, cjkIdx + 2, "temp", "temporarily", hint = "暂时")),
            config = cjkConfig,
            includeTitle = false,
        )
        val cjkLine = cjkLayout.pages.first().lines.first()
        val cjkTokenIdx = cjkLine.runs.indexOfFirst { it is MixReadRun.TokenRun }
        assertTrue("Expected token strictly inside CJK line 1, got cjkTokenIdx=$cjkTokenIdx / ${cjkLine.runs.size}", cjkTokenIdx > 0 && cjkTokenIdx < cjkLine.runs.lastIndex)
        val cjkToken = (cjkLine.runs[cjkTokenIdx] as MixReadRun.TokenRun).token
        val cjkPrev = cjkLine.runs[cjkTokenIdx - 1] as MixReadRun.TextRun
        val cjkNext = cjkLine.runs[cjkTokenIdx + 1] as MixReadRun.TextRun
        assertEquals(0f, cjkToken.tokenLeft - (cjkPrev.x + cjkPrev.widthPx), 1e-3f)
        assertEquals(0f, cjkNext.x - cjkToken.tokenRight, 1e-3f)
    }

    @Test
    fun `two page spread and hitTest work across both columns and return half sentence snippet`() {
        val sb = StringBuilder()
        repeat(45) { i ->
            if (i == 2) {
                sb.append("狂风骤雨之中，他暂时稳住了摇晃的船身。\n")
            } else if (i == 30) {
                sb.append("远方的海岸渐渐浮现，一切结构都清晰起来。\n")
            } else {
                sb.append("海浪拍打着船舷，夜色沉沉地笼罩着茫茫大海，只有远处微弱的灯塔闪烁不定。\n")
            }
        }
        val content = sb.toString()
        val idx1 = content.indexOf("暂时")
        val idx2 = content.indexOf("结构")
        val config = baseConfig(pageWidthPx = 2200f, pageHeightPx = 1400f, bodyTextSizePx = 38f, twoPageMode = true)
        val layout = paginator.paginate(
            chapterIndex = 7,
            chapterTitle = "第8章 风暴",
            content = content,
            replacements = listOf(
                MixReadLayoutReplacement(idx1, idx1 + 2, "w1", "temporarily", hint = "暂时"),
                MixReadLayoutReplacement(idx2, idx2 + 2, "w2", "structure", hint = "结构"),
            ),
            config = config,
        )
        val firstPage = layout.pages.first()
        assertEquals(2, firstPage.columnCount)
        assertTrue(firstPage.lines.any { it.columnIndex == 0 })
        assertTrue(firstPage.lines.any { it.columnIndex == 1 })

        val tokenLeftCol = firstPage.tokens.first { it.tokenRef.tokenId == "w1" }
        val hit1 = firstPage.hitTest(
            (tokenLeftCol.hitLeft + tokenLeftCol.hitRight) * 0.5f,
            (tokenLeftCol.hitTop + tokenLeftCol.hitBottom) * 0.5f,
        )
        assertNotNull(hit1)
        assertEquals("暂时", hit1?.originalText)
        assertEquals("第8章 风暴", hit1?.chapterTitle)
        assertEquals(7, hit1?.chapterIndex)
        assertTrue("Expected half-sentence snippet, got ${hit1?.snippet}", hit1!!.snippet.contains("暂时"))
        assertTrue(hit1.snippet.contains("稳住了摇晃的船身"))

        // Miss returns null.
        assertNull(firstPage.hitTest(-50f, -50f))
    }

    @Test
    fun `snippet extractor bounds unpunctuated sentences while preserving target word`() {
        val longRun = "字".repeat(40) + "核心目标词" + "文".repeat(40)
        val start = longRun.indexOf("核心目标词")
        val snippet = MixReadSnippetExtractor.extract(longRun, start, start + 5, maxChars = 40)
        assertTrue(snippet.contains("核心目标词"))
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
        assertTrue(snippet.length <= 42)
    }

    @Test
    fun `narrow column downscales oversized token cleanly without overflowing`() {
        val content = "这是一个超长英文词测试。"
        val idx = content.indexOf("超长")
        val config = baseConfig(pageWidthPx = 320f, bodyTextSizePx = 48f)
        val layout = paginator.paginate(
            chapterIndex = 0,
            chapterTitle = "",
            content = content,
            replacements = listOf(
                MixReadLayoutReplacement(
                    idx,
                    idx + 2,
                    "long",
                    "internationalization",
                    hint = "国际化",
                ),
            ),
            config = config,
            includeTitle = false,
        )
        val token = layout.pages.first().tokens.single()
        val width = token.tokenRight - token.tokenLeft
        assertTrue("Token width $width must fit column ${config.columnWidthPx}", width <= config.columnWidthPx + 0.5f)
        assertTrue(token.tokenTextSizePx < config.bodyTextSizePx)
        assertEquals((token.tokenLeft + token.tokenRight) * 0.5f, token.bodyCenterX, 1e-3f)
        assertEquals((token.tokenLeft + token.tokenRight) * 0.5f, token.hintCenterX, 1e-3f)
    }

    @Test
    fun `10k character chapter pagination benchmark stays fast and streams first page`() {
        val para = "他沿着古老的石板路慢慢前行，晚风拂过衣襟，远处钟声悠扬，心绪暂时平静下来，眼前的世界显得格外稳定而清晰。\n"
        val repeats = (10_000 / para.length) + 1
        val content = para.repeat(repeats).take(10_000)
        val replacements = ArrayList<MixReadLayoutReplacement>()
        var cursor = 0
        var id = 0
        while (cursor < content.length) {
            val found = content.indexOf("暂时", cursor)
            if (found < 0) break
            replacements.add(
                MixReadLayoutReplacement(found, found + 2, "t$id", "temporarily", hint = "暂时"),
            )
            id++
            cursor = found + 2
        }
        val config = baseConfig()
        var firstPageCount = 0
        // Warmup once
        paginator.paginate(0, "大章基准", content, replacements, config)
        val startNs = System.nanoTime()
        val layout = paginator.paginate(
            chapterIndex = 0,
            chapterTitle = "大章基准",
            content = content,
            replacements = replacements,
            config = config,
            onFirstPage = { firstPageCount++ },
        )
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        println("MixReadPaginator 10k-char benchmark: ${"%.2f".format(elapsedMs)} ms, pages=${layout.pageCount}, tokens=${replacements.size}")
        assertEquals(1, firstPageCount)
        assertTrue(layout.pageCount > 5)
        assertTrue("10k-char pagination took ${elapsedMs}ms (>500ms)", elapsedMs < 500.0)
    }
}
