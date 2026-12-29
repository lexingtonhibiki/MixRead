package io.mixread.app.data.repository

import io.mixread.app.data.db.DailyStatDao
import io.mixread.app.data.db.DailyStatEntity
import io.mixread.app.data.db.ReadingReceiptDao
import io.mixread.app.data.db.ReadingReceiptEntity
import io.mixread.app.data.db.WordStateDao
import io.mixread.app.data.db.WordStateEntity
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * Repository for word states (exposure, scaffolding stage, footprint, mute),
 * 30-minute reading micro-receipts, and daily learning timeline rollups.
 */
class LearningRepository(
    private val wordStateDao: WordStateDao,
    private val readingReceiptDao: ReadingReceiptDao,
    private val dailyStatDao: DailyStatDao,
) {
    fun observeWordStates(): Flow<List<WordStateEntity>> = wordStateDao.observeAll()

    fun observeRecentReceipts(limit: Int = MAX_RECEIPTS_KEPT): Flow<List<ReadingReceiptEntity>> =
        readingReceiptDao.observeRecent(limit)

    fun observeDailyStats(limitDays: Int = 90): Flow<List<DailyStatEntity>> =
        dailyStatDao.observeRecent(limitDays)

    suspend fun getAllWordStates(): List<WordStateEntity> = wordStateDao.getAll()

    suspend fun findWordState(wordId: String): WordStateEntity? = wordStateDao.findById(wordId)

    suspend fun getMutedWordIds(): Set<String> = wordStateDao.getMutedIds().toSet()

    suspend fun getRecentFootprints(limit: Int = 100): List<WordStateEntity> =
        wordStateDao.getRecentFootprints(limit)

    suspend fun upsertWordState(state: WordStateEntity) {
        wordStateDao.upsert(state)
    }

    suspend fun upsertWordStates(states: List<WordStateEntity>) {
        if (states.isNotEmpty()) {
            states.chunked(250).forEach { chunk ->
                wordStateDao.upsertAll(chunk)
            }
        }
    }

    /**
     * Write-once footprint recorder: preserves the very first book/chapter/snippet
     * where the reader encountered [wordId].
     */
    suspend fun recordFirstEncounter(
        wordId: String,
        bookTitle: String,
        chapterTitle: String,
        snippet: String,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (wordId.isBlank()) return
        val existing = wordStateDao.findById(wordId)
        if (existing == null) {
            wordStateDao.upsert(
                WordStateEntity(
                    wordId = wordId,
                    exposures = 1,
                    firstSeenMillis = nowMillis,
                    firstBookTitle = bookTitle,
                    firstChapterTitle = chapterTitle,
                    firstSnippet = snippet.take(MAX_SNIPPET_CHARS),
                ),
            )
        } else {
            wordStateDao.upsert(
                existing.copy(
                    exposures = existing.exposures + 1,
                    firstSeenMillis = if (existing.firstSeenMillis == 0L) nowMillis else existing.firstSeenMillis,
                    firstBookTitle = existing.firstBookTitle.ifBlank { bookTitle },
                    firstChapterTitle = existing.firstChapterTitle.ifBlank { chapterTitle },
                    firstSnippet = existing.firstSnippet.ifBlank { snippet.take(MAX_SNIPPET_CHARS) },
                ),
            )
        }
    }

    /** Permanent "太简单 · 不再出现" mute toggle. */
    suspend fun setWordMuted(wordId: String, muted: Boolean) {
        if (wordId.isBlank()) return
        val existing = wordStateDao.findById(wordId)
        if (existing == null) {
            wordStateDao.upsert(WordStateEntity(wordId = wordId, muted = muted))
        } else {
            wordStateDao.setMuted(wordId, muted)
        }
    }

    suspend fun saveReceipt(receipt: ReadingReceiptEntity) {
        readingReceiptDao.upsert(receipt)
        readingReceiptDao.trimToLatest(MAX_RECEIPTS_KEPT)
    }

    suspend fun getRecentReceipts(limit: Int = MAX_RECEIPTS_KEPT): List<ReadingReceiptEntity> =
        readingReceiptDao.getRecent(limit)

    suspend fun getAllReceipts(): List<ReadingReceiptEntity> = readingReceiptDao.getAll()

    suspend fun getAllDailyStats(): List<DailyStatEntity> = dailyStatDao.getAll()

    suspend fun updateDailyStat(
        dateIso: String = LocalDate.now().toString(),
        transform: (DailyStatEntity) -> DailyStatEntity,
    ) {
        val current = dailyStatDao.findByDate(dateIso) ?: DailyStatEntity(dateIso = dateIso)
        val next = transform(current).copy(dateIso = dateIso)
        dailyStatDao.upsert(next)
    }

    suspend fun recordSessionRollup(
        receipt: ReadingReceiptEntity,
        dateIso: String = LocalDate.now().toString(),
        reviewsAttempted: Int = 0,
        reviewsCorrect: Int = 0,
    ) {
        updateDailyStat(dateIso) { stat ->
            stat.copy(
                readingSeconds = stat.readingSeconds + receipt.effectiveSeconds.toLong().coerceAtLeast(0L),
                hanziRead = stat.hanziRead + receipt.hanziCount.toLong().coerceAtLeast(0L),
                exposures = stat.exposures + receipt.encounterCount.coerceAtLeast(0),
                reviewsAttempted = stat.reviewsAttempted + reviewsAttempted.coerceAtLeast(0),
                reviewsCorrect = stat.reviewsCorrect + reviewsCorrect.coerceAtLeast(0),
                sessionsCompleted = stat.sessionsCompleted + 1,
                consolidatedWords = stat.consolidatedWords + receipt.reviewedCount.coerceAtLeast(0),
                newWords = stat.newWords + receipt.newFamiliarCount.coerceAtLeast(0),
            )
        }
    }

    companion object {
        const val MAX_RECEIPTS_KEPT = 60
        const val MAX_SNIPPET_CHARS = 180
    }
}
