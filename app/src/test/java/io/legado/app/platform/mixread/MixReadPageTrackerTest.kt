package io.legado.app.platform.mixread

import io.legado.app.feature.reader.core.gesture.ReaderPagePlacement
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import io.legado.app.feature.reader.core.model.ReaderRect
import io.legado.app.feature.reader.core.model.ReaderTextStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadPageTrackerTest {
    @Test fun repeatedVisibleWordsCountElapsedTimeOnce() = runChecks()

    @Test
    fun newlyVisiblePagesAndWordsDoNotInheritTimeFromEarlierViewport() {
        val token = ReaderElement.Text(
            ReaderRect(0f, 110f, 20f, 130f), 125f, "dust", ReaderTextStyle(0xff111111.toInt(), 10f),
            selected = false, emphasized = false, chapterPosition = 0,
            mixTokenId = "dust", originalText = "灰尘", semanticLength = 2,
        )
        val page = ReaderPage(
            ReaderPageId(1, 0), "", "灰尘", 100, 100, 0f, 100f, listOf(token), 0,
        )
        val tracker = MixReadPageTracker()
        val hiddenWord = ReaderPagePlacement(page, 0f)
        val visibleWord = ReaderPagePlacement(page, -40f)

        assertTrue(tracker.sample("book", listOf(hiddenWord), 1.0).isEmpty())
        tracker.sample("book", listOf(hiddenWord), 1.0)
        tracker.sample("book", listOf(visibleWord), 1.0)
        tracker.sample("book", listOf(visibleWord), 1.0)

        val next = ReaderPagePlacement(page.copy(id = ReaderPageId(2, 0)), -40f)
        val completed = tracker.sample("book", listOf(next), 1.0).single()
        assertEquals(3.0, completed.foregroundSeconds, 0.0)
        assertEquals(1.0, completed.visibleWords.single().visibleSeconds, 0.0)
        assertTrue(tracker.flush().isEmpty())
    }

    @Test
    fun pausesKeepPartialReadingWithoutCountingTimeAway() {
        val word = ReaderElement.Text(
            ReaderRect(0f, 10f, 20f, 30f), 25f, "dust", ReaderTextStyle(0xff111111.toInt(), 10f),
            selected = false, emphasized = false, chapterPosition = 0,
            mixTokenId = "dust", originalText = "灰尘", semanticLength = 2,
        )
        val page = ReaderPage(
            ReaderPageId(1, 0), "", "灰尘", 100, 100, 0f, 100f, listOf(word), 0,
        )
        val viewport = listOf(ReaderPagePlacement(page, 0f))
        val tracker = MixReadPageTracker()
        tracker.sample("book", viewport, 0.0)
        tracker.sample("book", viewport, 2.0)
        assertTrue(tracker.pause().isEmpty())

        tracker.sample("book", viewport, 10.0)
        tracker.sample("book", viewport, 2.0)
        val reading = tracker.pause().single()
        assertEquals(4.0, reading.foregroundSeconds, 0.0)
        assertEquals(4.0, reading.visibleWords.single().visibleSeconds, 0.0)
        assertFalse(reading.allowReviewPrompt)
        assertTrue(tracker.flush().isEmpty())
    }

    @Test
    fun pausingAtTheTopDoesNotCreditAWordBelowTheViewportTooEarly() {
        val word = ReaderElement.Text(
            ReaderRect(0f, 110f, 20f, 130f), 125f, "dust", ReaderTextStyle(0xff111111.toInt(), 10f),
            selected = false, emphasized = false, chapterPosition = 0,
            mixTokenId = "dust", originalText = "灰尘", semanticLength = 2,
        )
        val page = ReaderPage(
            ReaderPageId(1, 0), "", "灰尘", 100, 100, 0f, 100f, listOf(word), 0,
        )
        val tracker = MixReadPageTracker()
        val top = listOf(ReaderPagePlacement(page, 0f))
        val lower = listOf(ReaderPagePlacement(page, -40f))
        tracker.sample("book", top, 0.0)
        tracker.sample("book", top, 4.0)
        assertTrue(tracker.pause().isEmpty())

        tracker.sample("book", lower, 0.0)
        tracker.sample("book", lower, 2.0)
        val reading = tracker.pause().single()
        assertEquals(6.0, reading.foregroundSeconds, 0.0)
        assertEquals(2.0, reading.visibleWords.single().visibleSeconds, 0.0)
        assertFalse(reading.allowReviewPrompt)
    }

    companion object {
        fun runChecks() {
            val token = ReaderElement.Text(
                ReaderRect(0f, 10f, 20f, 30f), 25f, "dust", ReaderTextStyle(0xff111111.toInt(), 10f),
                selected = false, emphasized = false, chapterPosition = 0,
                mixTokenId = "dust", originalText = "灰尘", semanticLength = 2,
            )
            val page = ReaderPage(ReaderPageId(1, 0), "", "灰尘灰尘", 100, 100, 0f, 100f,
                listOf(token, token.copy(bounds = ReaderRect(30f, 10f, 50f, 30f), chapterPosition = 2)), 0)
            val tracker = MixReadPageTracker()
            tracker.sample("book", listOf(ReaderPagePlacement(page, 0f)), 0.0)
            check(tracker.sample("book", listOf(ReaderPagePlacement(page, 0f)), 4.0).isEmpty())
            val reading = tracker.flush().single()
            val word = reading.visibleWords.single()
            // Independently expose the value rejected by the VM's elapsed-time validity guard.
            println("Repeated-word probe: foreground=${reading.foregroundSeconds}, visible=${word.visibleSeconds}, " +
                "withinElapsed=${word.visibleSeconds <= reading.foregroundSeconds}")
            check(reading.foregroundSeconds == 4.0)
            check(word.visibleSeconds == 4.0) { "Repeated word counted ${word.visibleSeconds}s during 4s of reading" }
            check(word.visibleSeconds <= reading.foregroundSeconds)
            check(reading.originalChineseChars == 4)
            check(!reading.allowReviewPrompt)
            check(tracker.flush().isEmpty())

            val single = MixReadPageTracker()
            val singlePlacement = listOf(ReaderPagePlacement(page.copy(elements = listOf(token)), 0f))
            single.sample("book", singlePlacement, 0.0)
            single.sample("book", singlePlacement, 4.0)
            check(single.flush().single().visibleWords.single().visibleSeconds == 4.0)

            val hidden = MixReadPageTracker()
            val hiddenPage = page.copy(elements = listOf(token,
                token.copy(bounds = ReaderRect(30f, 110f, 50f, 130f), chapterPosition = 2)))
            hidden.sample("book", listOf(ReaderPagePlacement(hiddenPage, 0f)), 0.0)
            hidden.sample("book", listOf(ReaderPagePlacement(hiddenPage, 0f)), 4.0)
            check(hidden.flush().single().visibleWords.single().visibleSeconds == 4.0)

            val simultaneous = MixReadPageTracker()
            val twoPages = listOf(ReaderPagePlacement(page, 0f),
                ReaderPagePlacement(page.copy(id = ReaderPageId(2, 0)), 0f))
            simultaneous.sample("book", twoPages, 0.0)
            simultaneous.sample("book", twoPages, 4.0)
            val readings = simultaneous.flush()
            check(readings.size == 2 && readings.sumOf { it.foregroundSeconds } == 4.0)
            check(readings.all { it.visibleWords.single().visibleSeconds == it.foregroundSeconds })

            val title = token.copy(value = "第一章 门上的灰尘", originalText = null, mixTokenId = null,
                emphasized = true, bounds = ReaderRect(0f, 0f, 80f, 10f))
            val firstDust = token.copy(bounds = ReaderRect(0f, -30f, 20f, -10f), chapterPosition = 3)
            val secondDust = token.copy(bounds = ReaderRect(0f, 30f, 20f, 50f), chapterPosition = 18)
            val before = token.copy(value = "窗边的", originalText = null, mixTokenId = null,
                bounds = ReaderRect(0f, -50f, 40f, -30f), chapterPosition = 0)
            val between = token.copy(value = "没有动。门锁上积着薄薄的", originalText = null, mixTokenId = null,
                chapterPosition = 5)
            val after = token.copy(value = "，他伸手拂去。", originalText = null, mixTokenId = null,
                chapterPosition = 20)
            val originalBody = "窗边的灰尘没有动。门锁上积着薄薄的灰尘，他伸手拂去。"
            val contextPage = page.copy(text = title.value + "\n" + originalBody,
                elements = listOf(title, before, firstDust, between, secondDust, after))
            val contextTracker = MixReadPageTracker()
            contextTracker.sample("book", listOf(ReaderPagePlacement(contextPage, 0f)), 0.0)
            contextTracker.sample("book", listOf(ReaderPagePlacement(contextPage, 0f)), 4.0)
            val visibleDust = contextTracker.flush().single().visibleWords.single()
            check(visibleDust.context == originalBody) { "Title leaked into word context: ${visibleDust.context}" }
            check(visibleDust.contextOffset == originalBody.lastIndexOf("灰尘")) {
                "Context offset pointed to an earlier occurrence: ${visibleDust.contextOffset}"
            }
            check(visibleDust.visibleSeconds == 4.0)
        }
    }
}
