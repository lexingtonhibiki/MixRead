package io.mixread.core.engine

import io.mixread.core.model.QuotePolicy

/**
 * Quote and title span scanner with unclosed-quote runaway protection and R16 density-tiered
 * dialogue unlocking.
 *
 * - Closed quotes up to [MAX_CLOSED_QUOTE_CHARS] within a paragraph are tracked accurately.
 * - Unclosed non-ASCII quotes (present in ~70% of real web-novel chapters) cap at the first line
 *   break or [MAX_UNCLOSED_QUOTE_CHARS], preventing one stray `「`/`“` from swallowing the chapter.
 * - [QuotePolicy.BLOCK_ALL] protects all quote & title spans (used by density 1 极轻).
 * - [QuotePolicy.TITLE_AND_SHORT_6] always protects `《》`/`〈〉` and short quotes `<= 6` chars
 *   (names/nicknames/exclamations), unlocking longer dialogue bodies for densities 2–4.
 */
object MixReadQuoteScanner {
    const val MAX_CLOSED_QUOTE_CHARS = 1200
    const val MAX_UNCLOSED_QUOTE_CHARS = 160
    const val SHORT_QUOTE_MAX_CHARS = 6

    private val ALL_QUOTE_PAIRS = listOf(
        '“' to '”',
        '「' to '」',
        '『' to '』',
        '‘' to '’',
        '"' to '"',
        '《' to '》',
        '〈' to '〉',
    )

    fun quotedRanges(
        text: String,
        policy: QuotePolicy = QuotePolicy.BLOCK_ALL,
    ): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        val len = text.length
        for ((open, close) in ALL_QUOTE_PAIRS) {
            val isTitleMark = open == '《' || open == '〈'
            var at = 0
            while (at < len) {
                if (text[at] != open || (open == '"' && isEscaped(text, at))) {
                    at++
                    continue
                }
                val start = at++
                var depth = 1
                var closed = false
                var firstLineEnd = -1
                val scanLimit = (start + MAX_CLOSED_QUOTE_CHARS).coerceAtMost(len)
                while (at < scanLimit) {
                    val ch = text[at]
                    if ((ch == '\n' || ch == '\r') && firstLineEnd < 0) firstLineEnd = at
                    if (open == '"' && (ch == '\n' || ch == '\r')) break
                    if (isBlankLineBreak(text, at)) break
                    if (open != close && ch == open) depth++
                    if (ch == close && (close != '"' || !isEscaped(text, at))) {
                        depth--
                        if (depth == 0) {
                            at++
                            closed = true
                            break
                        }
                    }
                    at++
                }
                val end = if (closed) {
                    at
                } else {
                    val capEnd = if (firstLineEnd in (start + 1)..(start + MAX_UNCLOSED_QUOTE_CHARS)) {
                        firstLineEnd
                    } else {
                        (start + MAX_UNCLOSED_QUOTE_CHARS).coerceAtMost(at)
                    }
                    at = capEnd.coerceAtLeast(start + 1)
                    capEnd
                }
                val shouldProtect = when (policy) {
                    QuotePolicy.BLOCK_ALL -> true
                    QuotePolicy.TITLE_AND_SHORT_6 -> isTitleMark || (end - start) <= SHORT_QUOTE_MAX_CHARS
                }
                if (shouldProtect && end > start) {
                    result.add(start to end)
                }
            }
        }
        return result
    }

    private fun isBlankLineBreak(text: String, index: Int): Boolean {
        if (text[index] != '\n') return false
        val next = text.getOrNull(index + 1) ?: return false
        return next == '\n' || (next == '\r' && text.getOrNull(index + 2) == '\n')
    }

    private fun isEscaped(text: String, index: Int): Boolean {
        var slashes = 0
        var at = index - 1
        while (at >= 0 && text[at] == '\\') {
            slashes++
            at--
        }
        return slashes % 2 == 1
    }
}
