package io.legado.app.feature.reader.core.source

/** Offsets refer to the original chapter's semanticContent, never the displayed English. */
data class ReaderMixReadReplacement(
    val originalStart: Int,
    val originalEnd: Int,
    val value: String,
    val tokenId: String,
    val hint: String? = null,
    val hintOpacity: Float = 1f,
    val hintScale: Float = 0.40f,
    val hintSpacingEm: Float = 0.02f,
)

object ReaderMixReadTransformer {
    fun transform(
        source: ReaderChapterSource,
        replacements: List<ReaderMixReadReplacement>,
    ): ReaderChapterSource {
        if (replacements.isEmpty()) return source
        val ordered = replacements.sortedBy { it.originalStart }
        require(ordered.all {
            it.originalStart >= 0 && it.originalEnd > it.originalStart &&
                it.originalEnd <= source.semanticContent.length && it.value.isNotEmpty()
        })
        require(ordered.zipWithNext().all { (first, second) -> first.originalEnd <= second.originalStart })
        return source.copy(
            blocks = source.blocks.map { block ->
                if (block is ReaderChapterSourceBlock.Paragraph) {
                    block.copy(items = transformItems(block.items, ordered))
                } else block
            },
            // HTML is resolved later with its margins and styles; its inline items use the same plan.
            mixReadReplacements = ordered,
        )
    }

    fun transformItems(
        items: List<ReaderChapterInlineSource>,
        replacements: List<ReaderMixReadReplacement>,
    ): List<ReaderChapterInlineSource> = items.flatMap { item ->
        if (item !is ReaderChapterInlineSource.Text || item.mixTokenId != null || item.style.link != null) {
            listOf(item)
        } else {
            val end = item.chapterPosition + item.value.length
            // A replacement crossing an image/style run is left unchanged, retaining that style.
            val matches = replacements.filter {
                it.originalStart >= item.chapterPosition && it.originalEnd <= end
            }
            if (matches.isEmpty()) listOf(item) else buildList {
                var offset = 0
                for (match in matches) {
                    val from = match.originalStart - item.chapterPosition
                    val until = match.originalEnd - item.chapterPosition
                    if (from > offset) add(item.copy(
                        value = item.value.substring(offset, from),
                        chapterPosition = item.chapterPosition + offset,
                        semanticLength = from - offset,
                    ))
                    add(item.copy(
                        value = match.value,
                        chapterPosition = match.originalStart,
                        mixTokenId = match.tokenId,
                        hint = match.hint,
                        hintOpacity = match.hintOpacity,
                        hintScale = match.hintScale,
                        hintSpacingEm = match.hintSpacingEm,
                        originalText = item.value.substring(from, until),
                        semanticLength = until - from,
                    ))
                    offset = until
                }
                if (offset < item.value.length) add(item.copy(
                    value = item.value.substring(offset),
                    chapterPosition = item.chapterPosition + offset,
                    semanticLength = item.value.length - offset,
                ))
            }
        }
    }
}
