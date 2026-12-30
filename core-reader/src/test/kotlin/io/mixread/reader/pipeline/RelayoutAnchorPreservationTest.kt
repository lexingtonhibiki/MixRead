package io.mixread.reader.pipeline

import io.mixread.reader.layout.FontMetricsInfo
import io.mixread.reader.layout.MixReadLayoutConfig
import io.mixread.reader.layout.MixReadLayoutReplacement
import io.mixread.reader.layout.MixReadPage
import io.mixread.reader.layout.MixReadPaginator
import io.mixread.reader.layout.TextMeasurer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies the RelayoutAnchorPreservation invariant across [ChapterWindowPipeline]
 * and [MixReadPaginator]: relayouts triggered mid-chapter (e.g. deferring a word via
 * `mutedWordIdsKey` or changing `fontSizeSp`) MUST land on the page containing
 * `anchorCharOffset` and NEVER jump back to stale page 0.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RelayoutAnchorPreservationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private data class SpanPage(
        val index: Int,
        val startCharOffset: Int,
        val endCharOffset: Int,
    )

    private fun baseConfig(
        fontSizeSp: Float = 18f,
        mutedWordIdsKey: String = "",
        tokenItalic: Boolean = true,
    ) = ChapterLayoutConfig(
        themeId = "mixread",
        isDark = false,
        lexiconRevision = 1,
        densityLevel = 2,
        vocabFloorTier = 2,
        vocabCeilingTier = 6,
        enabledPacksKey = "core",
        languagePair = "zh-en",
        hintsEnabled = true,
        quotePolicy = "BLOCK_ALL",
        fontSizeSp = fontSizeSp,
        lineSpacingEm = 1.5f,
        viewportWidthPx = 1080,
        viewportHeightPx = 1920,
        extraKey = "true|$tokenItalic||$mutedWordIdsKey",
    )

    private fun chapterRef(index: Int = 2) = ChapterRef(
        bookId = "book-anchor",
        bookName = "故乡",
        bookUrl = "wikisource://guxiang",
        chapterIndex = index,
        chapterTitle = "第${index + 1}章",
        chapterUrl = "wikisource://guxiang/$index",
    )

    private fun paginateByCharsPerPage(
        totalChars: Int,
        charsPerPage: Int,
        targetCharOffset: Int,
    ): PaginatedChapterResult<SpanPage> {
        val pages = ArrayList<SpanPage>()
        var cursor = 0
        while (cursor < totalChars) {
            val end = (cursor + charsPerPage).coerceAtMost(totalChars)
            pages.add(SpanPage(pages.size, cursor, end))
            cursor = end
        }
        val clamped = targetCharOffset.coerceIn(0, (totalChars - 1).coerceAtLeast(0))
        val pageIdx = pages.indexOfFirst { clamped in it.startCharOffset until it.endCharOffset }
            .let { if (it >= 0) it else pages.lastIndex.coerceAtLeast(0) }
        return PaginatedChapterResult(pages = pages, initialPageIndex = pageIdx)
    }

    @Test
    fun `changing mutedWordIdsKey while anchored at page 7 of 12 preserves page 7 and never jumps to page 0`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("cache_muted"), syncOnWrite = false)
        val fetchCount = AtomicInteger(0)
        val totalChars = 2400 // 12 pages * 200 chars/page
        val chapterText = "风".repeat(totalChars)

        val pipeline = ChapterWindowPipeline<String, SpanPage>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { _, idx -> if (idx in 0..4) chapterRef(idx) else null },
            fetcher = {
                fetchCount.incrementAndGet()
                chapterText
            },
            planner = { _, raw, _ -> raw },
            paginator = { _, plan, cfg, targetCharOffset, onFirstPage ->
                val charsPerPage = if (cfg.fontSizeSp >= 22f) 150 else 200
                val result = paginateByCharsPerPage(plan.length, charsPerPage, targetCharOffset)
                onFirstPage(result.pages[result.initialPageIndex], result.initialPageIndex)
                result
            },
            initialLayoutConfig = baseConfig(fontSizeSp = 18f, mutedWordIdsKey = ""),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        // Initially open chapter at offset 0 (page 0 of 12).
        pipeline.openBook("book-anchor", chapterIndex = 2, charOffset = 0)
        advanceUntilIdle()
        val initial = pipeline.windowState.value.currentChapter
        assertNotNull(initial)
        assertEquals(12, initial!!.pages.size)
        assertEquals(0, initial.initialPageIndex)
        val initialFetches = fetchCount.get()

        // Reader flips to page 7 (index 7, char range [1400, 1600)) and taps "太简单 · 暂缓复现".
        val page7Anchor = initial.pages[7].startCharOffset
        assertEquals(1400, page7Anchor)

        pipeline.updateLayoutConfig(
            newConfig = baseConfig(fontSizeSp = 18f, mutedWordIdsKey = "en:boy"),
            reloadActiveWindow = true,
            anchorCharOffset = page7Anchor,
        )
        advanceUntilIdle()

        val afterMute = pipeline.windowState.value.currentChapter!!
        assertTrue(afterMute.isComplete)
        assertEquals("Relayout must preserve page 7, never jumping to page 0", 7, afterMute.initialPageIndex)
        assertEquals(page7Anchor, afterMute.charOffset)
        assertEquals(page7Anchor, pipeline.windowState.value.targetCharOffset)
        val landedPage = afterMute.pages[afterMute.initialPageIndex]
        assertTrue(
            "Landed page [${landedPage.startCharOffset}, ${landedPage.endCharOffset}) must contain anchor $page7Anchor",
            page7Anchor in landedPage.startCharOffset until landedPage.endCharOffset,
        )
        assertEquals("Raw chapter RAM must be reused without re-fetching", initialFetches, fetchCount.get())

        // Subsequent fontSizeSp change WITHOUT re-passing anchorCharOffset still uses stored anchor 1400!
        pipeline.updateLayoutConfig(
            newConfig = baseConfig(fontSizeSp = 24f, mutedWordIdsKey = "en:boy"),
            reloadActiveWindow = true,
        )
        advanceUntilIdle()

        val afterFontGrow = pipeline.windowState.value.currentChapter!!
        assertEquals(16, afterFontGrow.pages.size) // 2400 / 150
        assertEquals(1400 / 150, afterFontGrow.initialPageIndex) // page 9, NOT page 0!
        assertTrue(afterFontGrow.initialPageIndex > 0)
        val fontPage = afterFontGrow.pages[afterFontGrow.initialPageIndex]
        assertTrue(
            "Font-resized page [${fontPage.startCharOffset}, ${fontPage.endCharOffset}) must contain anchor $page7Anchor",
            page7Anchor in fontPage.startCharOffset until fontPage.endCharOffset,
        )
    }

    @Test
    fun `real MixReadPaginator relayout on muted word and fontSizeSp keeps anchor char inside landed page`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("cache_real_paginator"), syncOnWrite = false)
        val stubMeasurer = object : TextMeasurer {
            override fun measureText(
                text: String,
                textSizePx: Float,
                isItalic: Boolean,
                isBold: Boolean,
                textSkewX: Float,
            ): Float = text.length * textSizePx * 0.85f

            override fun fontMetrics(
                textSizePx: Float,
                isItalic: Boolean,
                isBold: Boolean,
            ): FontMetricsInfo = FontMetricsInfo(
                ascentPx = textSizePx * 0.8f,
                descentPx = textSizePx * 0.25f,
                leadingPx = 0f,
            )
        }
        val paginatorEngine = MixReadPaginator(stubMeasurer)

        val paragraph = "清早的微风吹过河岸，远处村庄里传来几声熟悉的钟响，男孩沿着石板小路缓缓走向渡口，回望故乡的轮廓。"
        val chapterText = List(48) { idx -> "第${idx + 1}段：$paragraph" }.joinToString("\n")

        val pipeline = ChapterWindowPipeline<Pair<String, List<MixReadLayoutReplacement>>, MixReadPage>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { _, idx -> if (idx == 0) chapterRef(0) else null },
            fetcher = { chapterText },
            planner = { _, raw, cfg ->
                val mutedBoy = cfg.extraKey.contains("en:boy")
                val reps = if (mutedBoy) {
                    emptyList()
                } else {
                    buildList {
                        var cursor = 0
                        while (true) {
                            val idx = raw.indexOf("男孩", cursor)
                            if (idx < 0) break
                            add(
                                MixReadLayoutReplacement(
                                    originalStart = idx,
                                    originalEnd = idx + 2,
                                    tokenId = "en:boy",
                                    targetText = "boy",
                                    hint = "男孩",
                                ),
                            )
                            cursor = idx + 2
                        }
                    }
                }
                raw to reps
            },
            paginator = { ch, plan, cfg, targetCharOffset, onFirstPage ->
                val layoutConfig = MixReadLayoutConfig(
                    pageWidthPx = 480f,
                    pageHeightPx = 760f,
                    paddingLeftPx = 24f,
                    paddingRightPx = 24f,
                    paddingTopPx = 40f,
                    paddingBottomPx = 40f,
                    bodyTextSizePx = cfg.fontSizeSp * 2f,
                    lineSpacingMultiplier = cfg.lineSpacingEm,
                    hintsEnabled = cfg.hintsEnabled,
                )
                val layout = paginatorEngine.paginate(
                    chapterIndex = ch.chapterIndex,
                    chapterTitle = ch.chapterTitle,
                    content = plan.first,
                    replacements = plan.second,
                    config = layoutConfig,
                )
                val resolvedIdx = layout.pageIndexForOffset(targetCharOffset)
                layout.pages.getOrNull(resolvedIdx)?.let { onFirstPage(it, resolvedIdx) }
                PaginatedChapterResult(layout.pages, resolvedIdx)
            },
            initialLayoutConfig = baseConfig(fontSizeSp = 18f, mutedWordIdsKey = ""),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        pipeline.openBook("book-anchor", chapterIndex = 0, charOffset = 0)
        advanceUntilIdle()
        val initial = pipeline.windowState.value.currentChapter!!
        assertTrue("Chapter must span multiple pages (got ${initial.pages.size})", initial.pages.size >= 8)

        // Anchor around the middle of the chapter (page index ~60%).
        val midPageIdx = (initial.pages.size * 6) / 10
        assertTrue(midPageIdx >= 4)
        val anchorOffset = initial.pages[midPageIdx].startCharOffset
        assertTrue(anchorOffset > 0)

        // Defer "en:boy" -> removes all inline English tokens and slightly shifts pagination.
        pipeline.updateLayoutConfig(
            newConfig = baseConfig(fontSizeSp = 18f, mutedWordIdsKey = "en:boy"),
            reloadActiveWindow = true,
            anchorCharOffset = anchorOffset,
        )
        advanceUntilIdle()

        val afterMute = pipeline.windowState.value.currentChapter!!
        assertTrue("Must not jump to page 0 after deferring word", afterMute.initialPageIndex > 0)
        val mutedPage = afterMute.pages[afterMute.initialPageIndex]
        assertTrue(
            "Anchor $anchorOffset must lie inside landed page [${mutedPage.startCharOffset}, ${mutedPage.endCharOffset})",
            anchorOffset in mutedPage.startCharOffset until mutedPage.endCharOffset,
        )

        // Change fontSizeSp from 18sp -> 23sp with explicit anchorOffset.
        pipeline.updateLayoutConfig(
            newConfig = baseConfig(fontSizeSp = 23f, mutedWordIdsKey = "en:boy"),
            reloadActiveWindow = true,
            anchorCharOffset = anchorOffset,
        )
        advanceUntilIdle()

        val afterFont = pipeline.windowState.value.currentChapter!!
        assertTrue(afterFont.pages.size > afterMute.pages.size)
        assertTrue("Must not jump to page 0 after font size increase", afterFont.initialPageIndex > 0)
        val resizedPage = afterFont.pages[afterFont.initialPageIndex]
        assertTrue(
            "Anchor $anchorOffset must lie inside font-resized page [${resizedPage.startCharOffset}, ${resizedPage.endCharOffset})",
            anchorOffset in resizedPage.startCharOffset until resizedPage.endCharOffset,
        )
    }

    @Test
    fun `bumpGeneration with anchorCharOffset preserves mid-chapter reading position`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("cache_bump"), syncOnWrite = false)
        val totalChars = 2400

        val pipeline = ChapterWindowPipeline<String, SpanPage>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { _, idx -> if (idx == 0) chapterRef(0) else null },
            fetcher = { "文".repeat(totalChars) },
            planner = { _, raw, _ -> raw },
            paginator = { _, plan, _, targetCharOffset, onFirstPage ->
                val result = paginateByCharsPerPage(plan.length, 200, targetCharOffset)
                onFirstPage(result.pages[result.initialPageIndex], result.initialPageIndex)
                result
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        pipeline.openBook("book-anchor", chapterIndex = 0, charOffset = 0)
        advanceUntilIdle()
        assertEquals(0, pipeline.windowState.value.currentChapter?.initialPageIndex)

        pipeline.bumpGeneration(reloadActiveWindow = true, anchorCharOffset = 1450)
        advanceUntilIdle()

        val bumped = pipeline.windowState.value.currentChapter!!
        assertEquals(7, bumped.initialPageIndex)
        assertEquals(1450, bumped.charOffset)
    }
}
