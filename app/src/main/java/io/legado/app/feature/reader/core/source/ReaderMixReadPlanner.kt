package io.legado.app.feature.reader.core.source

import io.legado.app.domain.mixread.MixReadVocabulary
import io.legado.app.mixread.HintPolicy
import io.legado.app.mixread.HintStage
import io.legado.app.mixread.MixReadEngine
import io.legado.app.mixread.MixReadLexicon
import io.legado.app.mixread.WordState

/** Stable chapter-derived units share a density budget across short paragraphs. */
object ReaderMixReadPlanner {
    private val engines = MixReadVocabulary.entries.associateWith { vocabulary ->
        lazy { MixReadEngine(MixReadLexicon.entriesFor(vocabulary)) }
    }

    fun plan(
        content: String,
        level: Int,
        hints: Boolean,
        protectedWords: Collection<String>,
        domain: String,
        states: Map<String, WordState> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
        hintScale: Float = 0.40f,
        hintSpacingEm: Float = 0.02f,
    ): List<ReaderMixReadReplacement> {
        val vocabulary = MixReadVocabulary.resolve(domain)
        val engine = engines.getValue(vocabulary).value
        val castMarkers = Regex("<<[^>]*>>").findAll(content).map { it.value }.toList()
        val protected = protectedWords + castMarkers
        return units(content, protected).flatMap { range ->
            val start = range.first
            engine.mix(content.substring(start, range.last + 1), level, protected, vocabulary.domain, states, nowMillis)
                .matches.map { match ->
                    val hint = HintPolicy.forWord(match.word, states[match.word.id], hints)
                    ReaderMixReadReplacement(
                        originalStart = start + match.originalStart,
                        originalEnd = start + match.originalEnd,
                        value = match.word.en,
                        tokenId = match.word.id,
                        hint = hint.chinese.takeIf { hint.stage != HintStage.HIDDEN },
                        hintOpacity = hint.opacity,
                        hintScale = hintScale.takeIf { it.isFinite() }?.coerceIn(0.30f, 0.60f) ?: 0.40f,
                        hintSpacingEm = hintSpacingEm.takeIf { it.isFinite() }?.coerceIn(0f, 0.25f) ?: 0.02f,
                    )
                }
        }
    }

    /** Prefer paragraph/sentence ends near 650 UTF-16 units; never split a quote or protected term. */
    internal fun units(content: String, protectedWords: Collection<String>): List<IntRange> {
        if (content.isEmpty()) return emptyList()
        val protectedRanges = quoteRanges(content).toMutableList()
        for (term in protectedWords.filter { it.isNotEmpty() }) {
            var at = content.indexOf(term)
            while (at >= 0) {
                protectedRanges += at until at + term.length
                at = content.indexOf(term, at + 1)
            }
        }
        return buildList {
            var start = 0
            while (start < content.length) {
                var end = (start + 650).coerceAtMost(content.length)
                if (end < content.length) {
                    val preferred = (end - 1 downTo (start + 500).coerceAtMost(end - 1))
                        .firstOrNull { content[it] in "\n。！？!?；;" }
                    if (preferred != null) end = preferred + 1
                    var moved: Boolean
                    do {
                        moved = false
                        protectedRanges.firstOrNull { end > it.first && end <= it.last }?.let {
                            end = it.last + 1
                            moved = true
                        }
                    } while (moved)
                    if (end < content.length && content[end].isLowSurrogate() && content[end - 1].isHighSurrogate()) end++
                }
                add(start until end)
                start = end
            }
        }
    }

    private fun quoteRanges(content: String): List<IntRange> = buildList {
        val pairs = mapOf('“' to '”', '「' to '」', '『' to '』', '‘' to '’', '"' to '"',
            '《' to '》', '〈' to '〉')
        var at = 0
        fun escaped(index: Int): Boolean {
            var backslashes = 0
            var i = index - 1
            while (i >= 0 && content[i--] == '\\') backslashes++
            return backslashes % 2 == 1
        }
        while (at < content.length) {
            val open = content[at]
            val close = pairs[open]
            if (close == null || (open == '"' && escaped(at))) { at++; continue }
            val start = at++
            var depth = 1
            while (at < content.length) {
                if (open == '"' && content[at] in "\r\n") break
                if (open != close && content[at] == open) depth++
                if (content[at] == close && (close != '"' || !escaped(at))) {
                    depth--
                    if (depth == 0) { at++; break }
                }
                at++
            }
            add(start until at)
        }
    }
}
