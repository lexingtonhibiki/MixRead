package io.legado.app.platform.mixread

import io.legado.app.feature.mixread.MixReadIntent
import io.legado.app.feature.mixread.MixReadVisibleWord
import io.legado.app.feature.reader.core.gesture.ReaderPagePlacement
import io.legado.app.feature.reader.core.model.ReaderElement

/** Samples the renderer's actual viewport; no background or overlay time enters this adapter. */
class MixReadPageTracker {
    private data class Dwell(val key: String, val chars: Int, var seconds: Double = 0.0,
        val words: MutableMap<String, MixReadVisibleWord> = linkedMapOf())
    private val pages = linkedMapOf<String, Dwell>()

    fun sample(book: String, placements: List<ReaderPagePlacement>, seconds: Double): List<MixReadIntent.RecordPageReading> {
        val visible = placements.filter { !it.page.isPlaceholder &&
            it.offsetY < it.page.contentBottomPx && it.offsetY + it.page.scrollExtentPx > it.page.contentTopPx }
        val keys = visible.map { placement ->
            val page = placement.page
            val start = page.elements.filterIsInstance<ReaderElement.Text>().filterNot { it.emphasized }
                .minOfOrNull { it.chapterPosition } ?: 0
            "$book:${page.id.chapterIndex}:$start:${java.time.LocalDate.now()}"
        }
        val finished = pages.keys.filterNot { it in keys }.map { key -> reading(pages.remove(key)!!, true) }
        if (visible.isEmpty() || seconds <= 0) return finished
        // Allocate each interval in proportion to each page's qualification cost.
        // The 4-second minimum matters for very short pages too.
        val weights = visible.map { placement ->
            val chars = placement.page.elements.filterIsInstance<ReaderElement.Text>()
                .filterNot { it.emphasized }.sumOf { element ->
                    (element.originalText ?: element.value).count { it in '\u3400'..'\u9fff' }
                }
            maxOf(4.0, chars / 15.0)
        }
        val allocatedSeconds = allocateMixReadDwell(weights, seconds)
        visible.forEachIndexed { index, placement ->
            val page = placement.page
            val body = page.elements.filterIsInstance<ReaderElement.Text>().filterNot { it.emphasized }
            val key = keys[index]
            val dwell = pages.getOrPut(key) { Dwell(key, body.sumOf { element ->
                (element.originalText ?: element.value).count { it in '\u3400'..'\u9fff' }
            }) }
            // Divide simultaneous page time instead of counting the same second twice.
            dwell.seconds += allocatedSeconds[index]
            // Keep context in the original body's UTF-16 coordinate space. The
            // page's aggregate text can include a title and earlier occurrences.
            val context = StringBuilder()
            val contextOffsets = IntArray(body.size)
            body.forEachIndexed { bodyIndex, element ->
                contextOffsets[bodyIndex] = context.length
                context.append(element.originalText ?: element.value)
            }
            body.withIndex().filter { (_, token) ->
                token.mixTokenId != null && token.bounds.top + placement.offsetY >= page.contentTopPx &&
                    token.bounds.bottom + placement.offsetY <= page.contentBottomPx
            }
                // Repeated occurrences are one word's visibility during the same elapsed interval.
                .distinctBy { it.value.mixTokenId }.forEach { (bodyIndex, token) ->
                val id = token.mixTokenId!!
                val old = dwell.words[id]
                dwell.words[id] = MixReadVisibleWord(id, context.toString(),
                    (old?.visibleSeconds ?: 0.0) + allocatedSeconds[index], contextOffsets[bodyIndex])
            }
        }
        return finished
    }

    fun flush(): List<MixReadIntent.RecordPageReading> = pages.values.map { reading(it, false) }.also { pages.clear() }
    private fun reading(dwell: Dwell, prompt: Boolean) = MixReadIntent.RecordPageReading(
        dwell.key, dwell.chars, dwell.seconds, dwell.words.values.toList(), allowReviewPrompt = prompt,
    )
}

/** Weight by qualification time while conserving the observed wall-clock interval. */
internal fun allocateMixReadDwell(weights: List<Double>, seconds: Double): List<Double> {
    val total = weights.sum()
    return if (total <= 0.0) weights.map { 0.0 } else weights.map { seconds * it / total }
}
