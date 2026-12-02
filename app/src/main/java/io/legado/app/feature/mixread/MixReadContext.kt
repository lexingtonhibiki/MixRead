package io.legado.app.feature.mixread

/** One sentence, at most 90 UTF-16 units; center a long sentence on the tapped word. */
internal fun mixReadContext(text: String, chinese: String, english: String, contextOffset: Int? = null): String {
    val flat = text.replace('\n', ' ').replace('\r', ' ')
    val leading = flat.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val normalized = flat.trim()
    val focus = contextOffset?.let { (it - leading).coerceIn(0, (normalized.length - 1).coerceAtLeast(0)) }
        ?: normalized.indexOf(chinese).takeIf { it >= 0 }
        ?: normalized.indexOf(english).takeIf { it >= 0 } ?: 0
    val separators = "。！？!?."
    val start = (focus - 1 downTo 0).firstOrNull { normalized[it] in separators }?.plus(1) ?: 0
    val end = (focus until normalized.length).firstOrNull { normalized[it] in separators }?.plus(1)
        ?: normalized.length
    val sentence = normalized.substring(start, end).trim()
    if (sentence.length <= 90) return sentence
    val focusInSentence = (focus - start).coerceAtLeast(0)
    var clipStart = (focusInSentence - 35).coerceIn(0, sentence.length - 90)
    if (clipStart > 0 && sentence[clipStart].isLowSurrogate()) clipStart++
    var clipEnd = (clipStart + 90).coerceAtMost(sentence.length)
    if (clipEnd < sentence.length && sentence[clipEnd - 1].isHighSurrogate()) clipEnd--
    return sentence.substring(clipStart, clipEnd)
}
