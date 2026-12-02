package io.legado.app.data.mixread

import io.legado.app.domain.mixread.MixReadReviewState
import io.legado.app.domain.mixread.MixReadSettings
import io.legado.app.domain.mixread.MixReadVocabulary
import io.legado.app.domain.mixread.MixReadWordState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer

@Serializable
internal data class MixReadBackupSnapshot(
    val version: Int,
    val settings: MixReadSettings,
    val wordStates: Map<String, MixReadWordState>,
    val reviewState: MixReadReviewState,
) {
    fun encode(): String {
        validate()
        return format.encodeToString(this).also {
            require(it.toByteArray().size <= MAX_BYTES) { "MixRead 备份数据过大" }
        }
    }

    private fun validate() {
        require(version == VERSION)
        require(settings.level in 1..4 && settings.reviewMinutes in 1..30)
        require(MixReadVocabulary.find(settings.domain) != null)
        require(settings.hintScale == MixReadSettings.normalizeHintScale(settings.hintScale))
        require(settings.hintSpacingEm == MixReadSettings.normalizeHintSpacingEm(settings.hintSpacingEm))
        require(wordStates.keys.none(String::isBlank))

        val review = reviewState
        require(review.queue.size <= 8 && review.pendingWords.size <= 100 && review.creditedPageKeys.size <= 256)
        require(review.effectiveSeconds.isFinite() && review.effectiveSeconds >= 0.0)
        require(review.skipCount in 0..4 && review.completed in 0..review.total)
        require(review.pendingWords.keys.none(String::isBlank))
        review.current?.let { require(it.phase in setOf("question", "revealed", "correction")) }
        val items = review.queue + listOfNotNull(review.current?.item)
        require(items.all { it.attemptId.isNotBlank() && it.wordId.isNotBlank() })
    }

    companion object {
        const val FILE_NAME = "mixread.json"
        const val VERSION = 1
        private const val MAX_BYTES = 2 * 1024 * 1024
        private val format = Json { encodeDefaults = true }

        fun readFrom(directory: File): MixReadBackupSnapshot? {
            val file = File(directory, FILE_NAME)
            if (!file.exists()) return null
            return try {
                require(file.isFile && file.length() in 1L..MAX_BYTES.toLong())
                val content = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.readBytes())).toString()
                val snapshot = format.decodeFromString<MixReadBackupSnapshot>(content)
                snapshot.validate()
                // A restore requires every field in v1, including default and nullable values.
                require(format.encodeToJsonElement(serializer(), snapshot) == format.parseToJsonElement(content))
                snapshot
            } catch (_: Exception) {
                // JSON parser errors may contain a passage from the reader.
                throw IllegalArgumentException("MixRead 备份文件损坏或版本不受支持")
            }
        }
    }
}
