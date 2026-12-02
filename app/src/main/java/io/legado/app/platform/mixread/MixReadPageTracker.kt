package io.legado.app.platform.mixread

import io.legado.app.feature.mixread.MixReadIntent
import io.legado.app.feature.mixread.MixReadReviewPolicy
import io.legado.app.feature.mixread.MixReadVisibleWord
import io.legado.app.feature.reader.core.gesture.ReaderPagePlacement
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import java.time.LocalDate

/** Records time only between consecutive observations of the same laid-out page and words. */
class MixReadPageTracker {
    private data class Token(val id: String, val top: Float, val bottom: Float, val contextOffset: Int) {
        fun isVisible(page: ReaderPage, offsetY: Float): Boolean =
            top + offsetY >= page.contentTopPx && bottom + offsetY <= page.contentBottomPx
    }

    private class Dwell(val book: String, val date: LocalDate, val page: ReaderPage) {
        val key: String
        val chars: Int
        val context: String
        val tokens: List<Token>
        val weight: Double
        var seconds = 0.0
        var lastOffsetY: Float? = null
        val words = linkedMapOf<String, MixReadVisibleWord>()

        init {
            val body = StringBuilder()
            val tokens = mutableListOf<Token>()
            var start = Int.MAX_VALUE
            var chars = 0
            for (element in page.elements) {
                if (element !is ReaderElement.Text || element.emphasized) continue
                start = minOf(start, element.chapterPosition)
                val original = element.originalText ?: element.value
                chars += original.count { it in '\u3400'..'\u9fff' }
                element.mixTokenId?.let {
                    tokens += Token(it, element.bounds.top, element.bounds.bottom, body.length)
                }
                body.append(original)
            }
            key = "$book:${page.id.chapterIndex}:${if (start == Int.MAX_VALUE) 0 else start}:$date"
            this.chars = chars
            context = if (tokens.isEmpty()) "" else body.toString()
            this.tokens = tokens
            weight = MixReadReviewPolicy.qualificationSeconds(chars)
        }

        fun observe(offsetY: Float, elapsed: Double) {
            val previous = lastOffsetY
            lastOffsetY = offsetY
            if (previous == null || elapsed <= 0.0) return
            seconds += elapsed
            if (tokens.isEmpty()) return

            val counted = hashSetOf<String>()
            for (token in tokens) {
                if (token.isVisible(page, previous) && token.isVisible(page, offsetY) && counted.add(token.id)) {
                    words[token.id] = MixReadVisibleWord(
                        token.id, context, (words[token.id]?.visibleSeconds ?: 0.0) + elapsed, token.contextOffset,
                    )
                }
            }
        }

        fun reading(prompt: Boolean) = MixReadIntent.RecordPageReading(
            key, chars, seconds, words.values.toList(), allowReviewPrompt = prompt,
        )
    }

    private var pages = emptyMap<ReaderPageId, Dwell>()

    fun sample(
        book: String,
        placements: List<ReaderPagePlacement>,
        seconds: Double,
    ): List<MixReadIntent.RecordPageReading> {
        val date = LocalDate.now()
        val current = linkedMapOf<ReaderPageId, Dwell>()
        val visible = placements.filter {
            !it.page.isPlaceholder && it.offsetY < it.page.contentBottomPx &&
                it.offsetY + it.page.scrollExtentPx > it.page.contentTopPx
        }.distinctBy { it.page.id }
        for ((page, _) in visible) {
            current[page.id] = pages[page.id]?.takeIf {
                it.book == book && it.date == date && it.page.elements === page.elements &&
                    it.page.contentTopPx == page.contentTopPx && it.page.contentBottomPx == page.contentBottomPx
            } ?: Dwell(book, date, page)
        }

        val elapsed = seconds.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val finished = pages.values.mapNotNull {
            if (it.seconds <= 0.0 || current[it.page.id] === it) {
                null
            } else {
                it.reading(elapsed > 0.0 && visible.isNotEmpty() && it.book == book &&
                    it.date == date && it.page.id !in current)
            }
        }
        val allocated = allocateMixReadDwell(current.values.map { it.weight }, elapsed)
        visible.forEachIndexed { index, placement ->
            current.getValue(placement.page.id).observe(placement.offsetY, allocated[index])
        }
        pages = current
        return finished
    }

    /** Checkpoint complete pages and keep partial dwell while this reader remains in memory. */
    fun pause(): List<MixReadIntent.RecordPageReading> {
        val completed = mutableListOf<MixReadIntent.RecordPageReading>()
        pages = pages.filterValues { dwell ->
            dwell.lastOffsetY = null
            // Once a page key is saved, later words on that page cannot earn exposure.
            val allWordsSeen = dwell.tokens.all { token ->
                (dwell.words[token.id]?.visibleSeconds ?: 0.0) >= MixReadReviewPolicy.MIN_WORD_VISIBLE_SECONDS
            }
            if (MixReadReviewPolicy.qualifiedPage(dwell.chars, dwell.seconds) && allWordsSeen) {
                completed += dwell.reading(prompt = false)
                false
            } else {
                true
            }
        }
        return completed
    }

    fun flush(): List<MixReadIntent.RecordPageReading> =
        pages.values.mapNotNull { it.takeIf { dwell -> dwell.seconds > 0.0 }?.reading(prompt = false) }
            .also { pages = emptyMap() }
}

/** Weight by qualification time while conserving the observed wall-clock interval. */
internal fun allocateMixReadDwell(weights: List<Double>, seconds: Double): List<Double> {
    val total = weights.sum()
    return if (total <= 0.0) weights.map { 0.0 } else weights.map { seconds * it / total }
}
