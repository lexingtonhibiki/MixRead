package io.mixread.reader.pipeline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ChapterWindowPipelineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun baseConfig(
        themeId: String = "paper",
        isDark: Boolean = false,
        densityLevel: Int = 2,
        lexiconRevision: Int = 1,
    ) = ChapterLayoutConfig(
        themeId = themeId,
        isDark = isDark,
        lexiconRevision = lexiconRevision,
        densityLevel = densityLevel,
        vocabFloorTier = 1,
        vocabCeilingTier = 6,
        enabledPacksKey = "core",
        languagePair = "zh-en",
        hintsEnabled = true,
        quotePolicy = "BLOCK_ALL",
        fontSizeSp = 18f,
        lineSpacingEm = 1.5f,
        viewportWidthPx = 1080,
        viewportHeightPx = 2200,
    )

    private fun chapterRef(index: Int, bookId: String = "b1") = ChapterRef(
        bookId = bookId,
        bookName = "面壁者",
        bookUrl = "https://example.com/$bookId",
        chapterIndex = index,
        chapterTitle = "第${index}章",
        chapterUrl = "https://example.com/$bookId/$index",
    )

    @Test
    fun `openBook concurrently starts cur next prev without waiting for cur`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("book_cache"), syncOnWrite = false)
        val startedOrder = Collections.synchronizedList(mutableListOf<Int>())
        val curGate = CompletableDeferred<Unit>()
        val nextStarted = CompletableDeferred<Unit>()
        val prevStarted = CompletableDeferred<Unit>()

        val pipeline = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx in 0..10) chapterRef(idx, bookId) else null },
            fetcher = { ch ->
                startedOrder.add(ch.chapterIndex)
                when (ch.chapterIndex) {
                    5 -> curGate.await()
                    6 -> nextStarted.complete(Unit)
                    4 -> prevStarted.complete(Unit)
                }
                "raw-${ch.chapterIndex}"
            },
            planner = { _, purified, cfg -> "${cfg.themeId}:$purified" },
            paginator = { _, plan, _, _, onFirstPage ->
                val page = "page($plan)"
                onFirstPage(page, 0)
                PaginatedChapterResult(listOf(page), 0)
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        pipeline.openBook("b1", chapterIndex = 5, charOffset = 0)
        // Advance scheduler while chapter 5 stays suspended at curGate.
        testScheduler.runCurrent()

        assertTrue("cur+1 must start before cur finishes", nextStarted.isCompleted)
        assertTrue("cur-1 must start before cur finishes", prevStarted.isCompleted)
        assertEquals(listOf(5, 6, 4), startedOrder.toList())
        assertTrue(pipeline.windowState.value.isLoading)
        assertEquals("page(paper:raw-6)", pipeline.windowState.value.nextChapter?.pages?.firstOrNull())
        assertEquals("page(paper:raw-4)", pipeline.windowState.value.previousChapter?.pages?.firstOrNull())

        curGate.complete(Unit)
        advanceUntilIdle()

        assertFalse(pipeline.windowState.value.isLoading)
        assertEquals("page(paper:raw-5)", pipeline.windowState.value.currentChapter?.pages?.firstOrNull())
        assertEquals(ChapterCacheSource.REMOTE, pipeline.windowState.value.currentChapter?.cacheSource)
    }

    @Test
    fun `openBook at chapter 0 dispatches only 0 and 1`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("book_cache"), syncOnWrite = false)
        val fetched = Collections.synchronizedList(mutableListOf<Int>())

        val pipeline = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx >= 0) chapterRef(idx, bookId) else null },
            fetcher = { ch ->
                fetched.add(ch.chapterIndex)
                "ch-${ch.chapterIndex}"
            },
            planner = { _, raw, _ -> raw },
            paginator = { _, plan, _, _, onFirstPage ->
                onFirstPage(plan, 0)
                PaginatedChapterResult(listOf(plan), 0)
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        pipeline.openBook("b1", 0)
        advanceUntilIdle()

        assertEquals(listOf(0, 1), fetched.toList())
        assertNull(pipeline.windowState.value.previousChapter)
        assertEquals("ch-0", pipeline.windowState.value.currentChapter?.pages?.firstOrNull())
        assertEquals("ch-1", pipeline.windowState.value.nextChapter?.pages?.firstOrNull())
    }

    @Test
    fun `generation bump cancels stale in-flight job prevents overwrite and reuses raw RAM`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("book_cache"), syncOnWrite = false)
        val fetchCount = AtomicInteger(0)
        val oldPlanGate = CompletableDeferred<Unit>()
        var oldPlanCancelled = false

        val pipeline = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx in 0..10) chapterRef(idx, bookId) else null },
            fetcher = { ch ->
                fetchCount.incrementAndGet()
                "raw-${ch.chapterIndex}"
            },
            planner = { ch, purified, cfg ->
                if (!cfg.isDark && ch.chapterIndex == 2) {
                    try {
                        oldPlanGate.await()
                    } catch (e: CancellationException) {
                        oldPlanCancelled = true
                        throw e
                    }
                }
                "${if (cfg.isDark) "DARK" else "LIGHT"}:$purified"
            },
            paginator = { _, plan, _, _, onFirstPage ->
                onFirstPage(plan, 0)
                PaginatedChapterResult(listOf(plan), 0)
            },
            initialLayoutConfig = baseConfig(isDark = false),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        pipeline.openBook("b1", 2)
        testScheduler.runCurrent()
        assertEquals(3, fetchCount.get()) // 2, 3, 1 fetched once

        val newGen = pipeline.updateLayoutConfig(baseConfig(isDark = true))
        assertEquals(1L, newGen)
        advanceUntilIdle()

        assertTrue("Old-generation planning job must be cancelled", oldPlanCancelled)
        assertEquals("Generation switch must reuse raw RAM without re-fetching", 3, fetchCount.get())
        assertEquals("DARK:raw-2", pipeline.windowState.value.currentChapter?.pages?.firstOrNull())
        assertEquals(ChapterCacheSource.MEMORY_RAW, pipeline.windowState.value.currentChapter?.cacheSource)
        assertEquals(1L, pipeline.windowState.value.generation)

        // Release old gate and confirm state stays on generation 1.
        oldPlanGate.complete(Unit)
        advanceUntilIdle()
        assertEquals("DARK:raw-2", pipeline.windowState.value.currentChapter?.pages?.firstOrNull())
        assertEquals(1L, pipeline.windowState.value.generation)
    }

    @Test
    fun `disk cache hit skips remote fetcher and remote miss persists for next session`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cacheDir = tempFolder.newFolder("book_cache")
        val diskCache = ChapterDiskCache(cacheDir, syncOnWrite = false)
        val ch3 = chapterRef(3)
        diskCache.write(ch3.toCacheBookKey(), ch3.toCacheChapterKey(), "disk-cached-ch3")

        val remoteCalls = Collections.synchronizedList(mutableListOf<Int>())
        val pipeline1 = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx in 0..10) chapterRef(idx, bookId) else null },
            fetcher = { ch ->
                remoteCalls.add(ch.chapterIndex)
                "remote-ch${ch.chapterIndex}"
            },
            planner = { _, raw, _ -> raw },
            paginator = { _, plan, _, _, onFirstPage ->
                onFirstPage(plan, 0)
                PaginatedChapterResult(listOf(plan), 0)
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )

        pipeline1.openBook("b1", 3)
        advanceUntilIdle()

        assertEquals(ChapterCacheSource.DISK, pipeline1.windowState.value.currentChapter?.cacheSource)
        assertEquals("disk-cached-ch3", pipeline1.windowState.value.currentChapter?.pages?.firstOrNull())
        assertFalse("chapter 3 should not hit remote fetcher", 3 in remoteCalls)
        assertTrue("chapter 4 should be fetched remotely", 4 in remoteCalls)
        assertTrue("chapter 2 should be fetched remotely", 2 in remoteCalls)

        // Verify chapter 4 was persisted atomically and hits DISK in a cold pipeline.
        val ch4 = chapterRef(4)
        assertTrue(diskCache.contains(ch4.toCacheBookKey(), ch4.toCacheChapterKey()))
        val remoteCalls2 = AtomicInteger(0)
        val pipeline2 = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx in 0..10) chapterRef(idx, bookId) else null },
            fetcher = {
                remoteCalls2.incrementAndGet()
                "should-not-fetch"
            },
            planner = { _, raw, _ -> raw },
            paginator = { _, plan, _, _, onFirstPage ->
                onFirstPage(plan, 0)
                PaginatedChapterResult(listOf(plan), 0)
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
        )
        pipeline2.openBook("b1", 3)
        advanceUntilIdle()
        assertEquals(0, remoteCalls2.get())
        assertEquals(ChapterCacheSource.DISK, pipeline2.windowState.value.nextChapter?.cacheSource)
    }

    @Test
    fun `first screen page emits before remaining chapter pagination completes`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("book_cache"), syncOnWrite = false)
        val remainingPagesGate = CompletableDeferred<Unit>()
        val firstPages = Collections.synchronizedList(mutableListOf<PreparedChapter<String>>())
        val logs = Collections.synchronizedList(mutableListOf<String>())
        var fakeClockNanos = 100_000_000L

        val tracker = ReaderFirstFrameTracker(
            startedAtNanos = fakeClockNanos,
            debugEnabled = true,
            nanoTime = { fakeClockNanos },
            logInfo = { _, msg -> logs.add(msg) },
        )

        val pipeline = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx == 0) chapterRef(idx, bookId) else null },
            fetcher = { "long-chapter" },
            planner = { _, raw, _ -> raw },
            paginator = { ch, plan, _, _, onFirstPage ->
                fakeClockNanos += 12_000_000L // 12ms to first screen
                onFirstPage("$plan#p0", 0)
                if (ch.chapterIndex == 0) {
                    remainingPagesGate.await()
                }
                PaginatedChapterResult(listOf("$plan#p0", "$plan#p1", "$plan#p2"), 0)
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
            firstFrameTracker = tracker,
            onFirstPageReady = { firstPages.add(it) },
        )

        pipeline.openBook("b1", 0)
        testScheduler.runCurrent()

        val partial = pipeline.windowState.value.currentChapter
        assertNotNull("First screen must be published before full pagination completes", partial)
        assertFalse(partial!!.isComplete)
        assertEquals(listOf("long-chapter#p0"), partial.pages)
        assertFalse(pipeline.windowState.value.isLoading)
        assertEquals(1, firstPages.size)
        assertTrue(logs.any { it.contains("phase=content") && it.contains("durationMs=12.0") })

        remainingPagesGate.complete(Unit)
        advanceUntilIdle()

        val complete = pipeline.windowState.value.currentChapter!!
        assertTrue(complete.isComplete)
        assertEquals(listOf("long-chapter#p0", "long-chapter#p1", "long-chapter#p2"), complete.pages)
    }

    @Test
    fun `layout LRU caps at 5 chapters and promotes in-flight prefetch on chapter flip`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diskCache = ChapterDiskCache(tempFolder.newFolder("book_cache"), syncOnWrite = false)
        val fetchCounts = HashMap<Int, AtomicInteger>()
        val ch1Gate = CompletableDeferred<Unit>()

        val pipeline = ChapterWindowPipeline<String, String>(
            scope = this,
            diskCache = diskCache,
            catalogResolver = { bookId, idx -> if (idx in 0..10) chapterRef(idx, bookId) else null },
            fetcher = { ch ->
                fetchCounts.getOrPut(ch.chapterIndex) { AtomicInteger(0) }.incrementAndGet()
                if (ch.chapterIndex == 1) ch1Gate.await()
                "body-${ch.chapterIndex}"
            },
            planner = { _, raw, _ -> raw },
            paginator = { _, plan, _, _, onFirstPage ->
                onFirstPage(plan, 0)
                PaginatedChapterResult(listOf(plan), 0)
            },
            initialLayoutConfig = baseConfig(),
            ioDispatcher = dispatcher,
            prefetchDispatcher = dispatcher,
            layoutDispatcher = dispatcher,
            maxLayoutChapters = 5,
            maxRawChapters = 5,
        )

        pipeline.openBook("b1", 0)
        testScheduler.runCurrent()
        // While chapter 1 prefetch is still in flight, flip to chapter 1.
        pipeline.openBook("b1", 1)
        testScheduler.runCurrent()
        assertEquals("Flipping to in-flight prefetch must not double-fetch", 1, fetchCounts[1]?.get())

        ch1Gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("body-1", pipeline.windowState.value.currentChapter?.pages?.firstOrNull())

        // Advance across enough chapters to exceed the 5-chapter LRU cap.
        pipeline.openBook("b1", 4)
        advanceUntilIdle()
        pipeline.openBook("b1", 7)
        advanceUntilIdle()
        assertTrue("Layout LRU must not exceed 5 chapters", pipeline.layoutCacheSize() <= 5)
        assertTrue("Raw LRU must not exceed 5 chapters", pipeline.rawCacheSize() <= 5)
    }
}
