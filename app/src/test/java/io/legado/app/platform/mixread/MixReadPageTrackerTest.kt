package io.legado.app.platform.mixread

import io.legado.app.feature.reader.core.gesture.ReaderPagePlacement
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import io.legado.app.feature.reader.core.model.ReaderRect
import io.legado.app.feature.reader.core.model.ReaderTextStyle
import org.junit.Test

class MixReadPageTrackerTest {
    @Test fun repeatedVisibleWordsCountElapsedTimeOnce() = runChecks()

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
            single.sample("book", listOf(ReaderPagePlacement(page.copy(elements = listOf(token)), 0f)), 4.0)
            check(single.flush().single().visibleWords.single().visibleSeconds == 4.0)

            val hidden = MixReadPageTracker()
            val hiddenPage = page.copy(elements = listOf(token,
                token.copy(bounds = ReaderRect(30f, 110f, 50f, 130f), chapterPosition = 2)))
            hidden.sample("book", listOf(ReaderPagePlacement(hiddenPage, 0f)), 0.0)
            hidden.sample("book", listOf(ReaderPagePlacement(hiddenPage, 0f)), 4.0)
            check(hidden.flush().single().visibleWords.single().visibleSeconds == 4.0)

            val simultaneous = MixReadPageTracker()
            simultaneous.sample("book", listOf(ReaderPagePlacement(page, 0f),
                ReaderPagePlacement(page.copy(id = ReaderPageId(2, 0)), 0f)), 4.0)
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
