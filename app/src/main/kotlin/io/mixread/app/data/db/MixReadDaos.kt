package io.mixread.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY pinned DESC, durChapterTime DESC, sortOrder ASC")
    fun observeShelf(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books ORDER BY pinned DESC, durChapterTime DESC, sortOrder ASC")
    suspend fun getAll(): List<BookEntity>

    @Query("SELECT * FROM books WHERE isSample = 1 ORDER BY sortOrder ASC, name ASC")
    suspend fun getSampleBooks(): List<BookEntity>

    @Query("SELECT * FROM books WHERE bookUrl = :bookUrl LIMIT 1")
    suspend fun findByUrl(bookUrl: String): BookEntity?

    @Query("SELECT * FROM books WHERE isSample = 0 ORDER BY durChapterTime DESC LIMIT 1")
    suspend fun getMostRecentBook(): BookEntity?

    @Query("SELECT COUNT(*) FROM books")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(book: BookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(books: List<BookEntity>)

    @Query(
        "UPDATE books SET durChapterIndex = :chapterIndex, durChapterPos = :chapterPos, " +
            "durChapterTitle = :chapterTitle, durChapterTime = :timeMillis WHERE bookUrl = :bookUrl",
    )
    suspend fun updateProgress(
        bookUrl: String,
        chapterIndex: Int,
        chapterPos: Int,
        chapterTitle: String?,
        timeMillis: Long,
    )

    @Query("UPDATE books SET pinned = :pinned WHERE bookUrl = :bookUrl")
    suspend fun updatePinned(bookUrl: String, pinned: Boolean)

    @Query("DELETE FROM books WHERE bookUrl = :bookUrl")
    suspend fun deleteByUrl(bookUrl: String)

    @Query("DELETE FROM books")
    suspend fun deleteAll()
}

@Dao
interface BookSourceDao {
    @Query("SELECT * FROM book_sources ORDER BY customOrder ASC, weight DESC, bookSourceName ASC")
    fun observeAll(): Flow<List<BookSourceEntity>>

    @Query("SELECT * FROM book_sources ORDER BY customOrder ASC, weight DESC, bookSourceName ASC")
    suspend fun getAll(): List<BookSourceEntity>

    @Query("SELECT * FROM book_sources WHERE enabled = 1 ORDER BY weight DESC, respondTime ASC, customOrder ASC")
    suspend fun getEnabled(): List<BookSourceEntity>

    @Query("SELECT * FROM book_sources WHERE enabled = 1 AND enabledExplore = 1 ORDER BY customOrder ASC, bookSourceName ASC")
    suspend fun getEnabledExplore(): List<BookSourceEntity>

    @Query("SELECT * FROM book_sources WHERE bookSourceUrl = :url LIMIT 1")
    suspend fun findByUrl(url: String): BookSourceEntity?

    @Query("SELECT COUNT(*) FROM book_sources")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM book_sources WHERE enabled = 1")
    suspend fun countEnabled(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(source: BookSourceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sources: List<BookSourceEntity>)

    @Query("UPDATE book_sources SET enabled = :enabled WHERE bookSourceUrl = :url")
    suspend fun setEnabled(url: String, enabled: Boolean)

    @Query("UPDATE book_sources SET respondTime = :respondTime WHERE bookSourceUrl = :url")
    suspend fun updateRespondTime(url: String, respondTime: Long)

    @Query("DELETE FROM book_sources WHERE bookSourceUrl = :url")
    suspend fun deleteByUrl(url: String)

    @Query("DELETE FROM book_sources")
    suspend fun deleteAll()
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE bookUrl = :bookUrl ORDER BY chapterIndex ASC")
    suspend fun getByBook(bookUrl: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE bookUrl = :bookUrl AND chapterIndex = :index LIMIT 1")
    suspend fun getChapter(bookUrl: String, index: Int): ChapterEntity?

    @Query("SELECT COUNT(*) FROM chapters WHERE bookUrl = :bookUrl")
    suspend fun countByBook(bookUrl: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chapters: List<ChapterEntity>)

    @Query("DELETE FROM chapters WHERE bookUrl = :bookUrl")
    suspend fun deleteByBook(bookUrl: String)

    @Transaction
    suspend fun replaceForBook(bookUrl: String, chapters: List<ChapterEntity>) {
        deleteByBook(bookUrl)
        if (chapters.isNotEmpty()) {
            insertAll(chapters)
        }
    }
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookUrl = :bookUrl ORDER BY chapterIndex ASC, chapterPos ASC, createdAtMillis DESC")
    fun observeByBook(bookUrl: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks ORDER BY createdAtMillis DESC")
    suspend fun getAll(): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE bookUrl = :bookUrl ORDER BY chapterIndex ASC, chapterPos ASC")
    suspend fun getByBook(bookUrl: String): List<BookmarkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bookmark: BookmarkEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(bookmarks: List<BookmarkEntity>)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM bookmarks WHERE bookUrl = :bookUrl")
    suspend fun deleteByBook(bookUrl: String)

    @Query("DELETE FROM bookmarks")
    suspend fun deleteAll()
}

@Dao
interface PurifyRuleDao {
    @Query("SELECT * FROM purify_rules ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<PurifyRuleEntity>>

    @Query("SELECT * FROM purify_rules ORDER BY sortOrder ASC, id ASC")
    suspend fun getAll(): List<PurifyRuleEntity>

    @Query("SELECT * FROM purify_rules WHERE enabled = 1 ORDER BY sortOrder ASC, id ASC")
    suspend fun getEnabled(): List<PurifyRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: PurifyRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rules: List<PurifyRuleEntity>)

    @Query("UPDATE purify_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM purify_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM purify_rules")
    suspend fun deleteAll()
}

@Dao
interface WordStateDao {
    @Query("SELECT * FROM word_states")
    fun observeAll(): Flow<List<WordStateEntity>>

    @Query("SELECT * FROM word_states")
    suspend fun getAll(): List<WordStateEntity>

    @Query("SELECT * FROM word_states WHERE wordId = :wordId LIMIT 1")
    suspend fun findById(wordId: String): WordStateEntity?

    @Query("SELECT wordId FROM word_states WHERE muted = 1")
    suspend fun getMutedIds(): List<String>

    @Query("SELECT * FROM word_states WHERE firstBookTitle != '' ORDER BY firstSeenMillis DESC LIMIT :limit")
    suspend fun getRecentFootprints(limit: Int = 100): List<WordStateEntity>

    @Query("SELECT COUNT(*) FROM word_states WHERE exposures > 0")
    suspend fun countEncountered(): Int

    @Query("SELECT COUNT(*) FROM word_states WHERE familiar = 1 AND muted = 0")
    suspend fun countFamiliar(): Int

    @Query("SELECT COUNT(*) FROM word_states WHERE muted = 1")
    suspend fun countMuted(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: WordStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(states: List<WordStateEntity>)

    @Query("UPDATE word_states SET muted = :muted WHERE wordId = :wordId")
    suspend fun setMuted(wordId: String, muted: Boolean)

    @Query("DELETE FROM word_states WHERE wordId = :wordId")
    suspend fun deleteById(wordId: String)

    @Query("DELETE FROM word_states")
    suspend fun deleteAll()
}

@Dao
interface ReadingReceiptDao {
    @Query("SELECT * FROM reading_receipts ORDER BY endedAtMillis DESC LIMIT :limit")
    fun observeRecent(limit: Int = 60): Flow<List<ReadingReceiptEntity>>

    @Query("SELECT * FROM reading_receipts ORDER BY endedAtMillis DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 60): List<ReadingReceiptEntity>

    @Query("SELECT * FROM reading_receipts ORDER BY endedAtMillis DESC")
    suspend fun getAll(): List<ReadingReceiptEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(receipt: ReadingReceiptEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(receipts: List<ReadingReceiptEntity>)

    @Query(
        "DELETE FROM reading_receipts WHERE receiptId NOT IN (" +
            "SELECT receiptId FROM reading_receipts ORDER BY endedAtMillis DESC LIMIT :keepCount)",
    )
    suspend fun trimToLatest(keepCount: Int = 60)

    @Query("DELETE FROM reading_receipts")
    suspend fun deleteAll()
}

@Dao
interface DailyStatDao {
    @Query("SELECT * FROM daily_stats ORDER BY dateIso DESC LIMIT :limitDays")
    fun observeRecent(limitDays: Int = 90): Flow<List<DailyStatEntity>>

    @Query("SELECT * FROM daily_stats ORDER BY dateIso DESC")
    suspend fun getAll(): List<DailyStatEntity>

    @Query("SELECT * FROM daily_stats WHERE dateIso = :dateIso LIMIT 1")
    suspend fun findByDate(dateIso: String): DailyStatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(stat: DailyStatEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(stats: List<DailyStatEntity>)

    @Query("DELETE FROM daily_stats")
    suspend fun deleteAll()
}
