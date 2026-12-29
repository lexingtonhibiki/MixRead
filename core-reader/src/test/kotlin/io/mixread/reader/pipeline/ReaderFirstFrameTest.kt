package io.mixread.reader.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderFirstFrameTest {
    @Test
    fun `log message matches legacy prefix format and supports optional metadata`() {
        assertEquals(
            "renderer=native-view phase=content durationMs=12.5",
            readerFirstFrameLogMessage(12.5f),
        )
        assertEquals(
            "renderer=native-view phase=loading durationMs=3.0",
            readerFirstFrameLogMessage(3f, ReaderStartupFramePhase.LOADING),
        )
        assertEquals(
            "renderer=native-view phase=content durationMs=42.25 chapterIndex=607 cacheSource=disk",
            readerFirstFrameLogMessage(
                durationMillis = 42.25f,
                phase = ReaderStartupFramePhase.CONTENT,
                chapterIndex = 607,
                cacheSource = ChapterCacheSource.DISK,
            ),
        )
    }

    @Test
    fun `reports loading and content independently once each`() {
        var nowNanos = 1_000_000_000L
        val logs = mutableListOf<Pair<String, String>>()
        val tracker = ReaderFirstFrameTracker(
            startedAtNanos = 1_000_000_000L,
            debugEnabled = true,
            nanoTime = { nowNanos },
            isLoggable = { false },
            logInfo = { tag, msg -> logs.add(tag to msg) },
        )

        nowNanos += 4_000_000L
        assertTrue(tracker.report(ReaderStartupFramePhase.LOADING, chapterIndex = 607))
        assertFalse(tracker.report(ReaderStartupFramePhase.LOADING, chapterIndex = 607))

        nowNanos += 15_000_000L
        assertTrue(
            tracker.report(
                ReaderStartupFramePhase.CONTENT,
                chapterIndex = 607,
                cacheSource = ChapterCacheSource.DISK,
            ),
        )
        assertFalse(tracker.report(ReaderStartupFramePhase.CONTENT, chapterIndex = 607))

        assertEquals(2, logs.size)
        assertEquals(READER_FIRST_FRAME_TAG, logs[0].first)
        assertEquals("renderer=native-view phase=loading durationMs=4.0 chapterIndex=607", logs[0].second)
        assertEquals(
            "renderer=native-view phase=content durationMs=19.0 chapterIndex=607 cacheSource=disk",
            logs[1].second,
        )
    }

    @Test
    fun `suppresses late loading report after content and respects loggable gate`() {
        val logs = mutableListOf<String>()
        val gated = ReaderFirstFrameTracker(
            startedAtNanos = 100L,
            debugEnabled = false,
            nanoTime = { 2_100_000L },
            isLoggable = { false },
            logInfo = { _, msg -> logs.add(msg) },
        )
        assertFalse(gated.report(ReaderStartupFramePhase.CONTENT))
        assertTrue(logs.isEmpty())

        val tracker = ReaderFirstFrameTracker(
            startedAtNanos = 5_000_000L,
            debugEnabled = false,
            nanoTime = { 1_000_000L }, // negative delta clamped to 0.0
            isLoggable = { true },
            logInfo = { _, msg -> logs.add(msg) },
        )
        assertTrue(tracker.report(ReaderStartupFramePhase.CONTENT))
        assertFalse(tracker.report(ReaderStartupFramePhase.LOADING))
        assertEquals(listOf("renderer=native-view phase=content durationMs=0.0"), logs)
    }
}
