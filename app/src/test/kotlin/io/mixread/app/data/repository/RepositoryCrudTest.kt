package io.mixread.app.data.repository

import io.mixread.app.data.db.BookDao
import io.mixread.app.data.db.BookEntity
import io.mixread.app.data.db.BookSourceDao
import io.mixread.app.data.db.BookSourceEntity
import io.mixread.app.data.db.BookmarkDao
import io.mixread.app.data.db.BookmarkEntity
import io.mixread.app.data.db.ChapterDao
import io.mixread.app.data.db.ChapterEntity
import io.mixread.app.data.db.DailyStatDao
import io.mixread.app.data.db.DailyStatEntity
import io.mixread.app.data.db.ReadingReceiptDao
import io.mixread.app.data.db.ReadingReceiptEntity
import io.mixread.app.data.db.WordStateDao
import io.mixread.app.data.db.WordStateEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryCrudTest {

    private class FakeBookDao : BookDao {
        private val map = linkedMapOf<String, BookEntity>()
        private val flow = MutableStateFlow<List<BookEntity>>(emptyList())
        private fun emit() { flow.value = map.values.sortedWith(compareByDescending<BookEntity> { it.pinned }.thenByDescending { it.durChapterTime }.thenBy { it.sortOrder }) }
        override fun observeShelf(): Flow<List<BookEntity>> = flow
        override suspend fun getAll(): List<BookEntity> = flow.value
        override suspend fun getSampleBooks(): List<BookEntity> = map.values.filter { it.isSample }
        override suspend fun findByUrl(bookUrl: String): BookEntity? = map[bookUrl]
        override suspend fun getMostRecentBook(): BookEntity? = map.values.filter { !it.isSample }.maxByOrNull { it.durChapterTime }
        override suspend fun count(): Int = map.size
        override suspend fun upsert(book: BookEntity) { map[book.bookUrl] = book; emit() }
        override suspend fun upsertAll(books: List<BookEntity>) { books.forEach { map[it.bookUrl] = it }; emit() }
        override suspend fun updateProgress(bookUrl: String, chapterIndex: Int, chapterPos: Int, chapterTitle: String?, timeMillis: Long) {
            map[bookUrl]?.let { map[bookUrl] = it.copy(durChapterIndex = chapterIndex, durChapterPos = chapterPos, durChapterTitle = chapterTitle, durChapterTime = timeMillis); emit() }
        }
        override suspend fun updatePinned(bookUrl: String, pinned: Boolean) {
            map[bookUrl]?.let { map[bookUrl] = it.copy(pinned = pinned); emit() }
        }
        override suspend fun deleteByUrl(bookUrl: String) { map.remove(bookUrl); emit() }
        override suspend fun deleteAll() { map.clear(); emit() }
    }

    private class FakeChapterDao : ChapterDao {
        private val map = linkedMapOf<Pair<String, Int>, ChapterEntity>()
        override suspend fun getByBook(bookUrl: String): List<ChapterEntity> = map.values.filter { it.bookUrl == bookUrl }.sortedBy { it.chapterIndex }
        override suspend fun getChapter(bookUrl: String, index: Int): ChapterEntity? = map[bookUrl to index]
        override suspend fun countByBook(bookUrl: String): Int = map.values.count { it.bookUrl == bookUrl }
        override suspend fun insertAll(chapters: List<ChapterEntity>) { chapters.forEach { map[it.bookUrl to it.chapterIndex] = it } }
        override suspend fun deleteByBook(bookUrl: String) { map.keys.removeAll { it.first == bookUrl } }
    }

    private class FakeBookmarkDao : BookmarkDao {
        private val map = linkedMapOf<Long, BookmarkEntity>()
        private var nextId = 1L
        private val flow = MutableStateFlow<List<BookmarkEntity>>(emptyList())
        override fun observeByBook(bookUrl: String): Flow<List<BookmarkEntity>> = flow.map { list -> list.filter { it.bookUrl == bookUrl } }
        override suspend fun getAll(): List<BookmarkEntity> = map.values.toList()
        override suspend fun getByBook(bookUrl: String): List<BookmarkEntity> = map.values.filter { it.bookUrl == bookUrl }
        override suspend fun upsert(bookmark: BookmarkEntity): Long {
            val id = if (bookmark.id == 0L) nextId++ else bookmark.id
            map[id] = bookmark.copy(id = id)
            flow.value = map.values.toList()
            return id
        }
        override suspend fun upsertAll(bookmarks: List<BookmarkEntity>) { bookmarks.forEach { upsert(it) } }
        override suspend fun deleteById(id: Long) { map.remove(id); flow.value = map.values.toList() }
        override suspend fun deleteByBook(bookUrl: String) { map.values.removeAll { it.bookUrl == bookUrl }; flow.value = map.values.toList() }
        override suspend fun deleteAll() { map.clear(); flow.value = emptyList() }
    }

    private class FakeBookSourceDao : BookSourceDao {
        val chunkSizes = mutableListOf<Int>()
        private val map = linkedMapOf<String, BookSourceEntity>()
        private val flow = MutableStateFlow<List<BookSourceEntity>>(emptyList())
        override fun observeAll(): Flow<List<BookSourceEntity>> = flow
        override suspend fun getAll(): List<BookSourceEntity> = map.values.toList()
        override suspend fun getEnabled(): List<BookSourceEntity> = map.values.filter { it.enabled }
        override suspend fun getEnabledExplore(): List<BookSourceEntity> = map.values.filter { it.enabled && it.enabledExplore }
        override suspend fun findByUrl(url: String): BookSourceEntity? = map[url]
        override suspend fun count(): Int = map.size
        override suspend fun countEnabled(): Int = map.values.count { it.enabled }
        override suspend fun upsert(source: BookSourceEntity) { map[source.bookSourceUrl] = source; flow.value = map.values.toList() }
        override suspend fun upsertAll(sources: List<BookSourceEntity>) {
            chunkSizes += sources.size
            sources.forEach { map[it.bookSourceUrl] = it }
            flow.value = map.values.toList()
        }
        override suspend fun setEnabled(url: String, enabled: Boolean) { map[url]?.let { map[url] = it.copy(enabled = enabled) } }
        override suspend fun updateRespondTime(url: String, respondTime: Long) { map[url]?.let { map[url] = it.copy(respondTime = respondTime) } }
        override suspend fun deleteByUrl(url: String) { map.remove(url) }
        override suspend fun deleteAll() { map.clear() }
    }

    private class FakeWordStateDao : WordStateDao {
        private val map = linkedMapOf<String, WordStateEntity>()
        private val flow = MutableStateFlow<List<WordStateEntity>>(emptyList())
        override fun observeAll(): Flow<List<WordStateEntity>> = flow
        override suspend fun getAll(): List<WordStateEntity> = map.values.toList()
        override suspend fun findById(wordId: String): WordStateEntity? = map[wordId]
        override suspend fun getMutedIds(): List<String> = map.values.filter { it.muted }.map { it.wordId }
        override suspend fun getRecentFootprints(limit: Int): List<WordStateEntity> = map.values.filter { it.firstBookTitle.isNotBlank() }.sortedByDescending { it.firstSeenMillis }.take(limit)
        override suspend fun countEncountered(): Int = map.values.count { it.exposures > 0 }
        override suspend fun countFamiliar(): Int = map.values.count { it.familiar && !it.muted }
        override suspend fun countMuted(): Int = map.values.count { it.muted }
        override suspend fun upsert(state: WordStateEntity) { map[state.wordId] = state; flow.value = map.values.toList() }
        override suspend fun upsertAll(states: List<WordStateEntity>) { states.forEach { map[it.wordId] = it }; flow.value = map.values.toList() }
        override suspend fun setMuted(wordId: String, muted: Boolean) { map[wordId]?.let { map[wordId] = it.copy(muted = muted) }; flow.value = map.values.toList() }
        override suspend fun deleteById(wordId: String) { map.remove(wordId) }
        override suspend fun deleteAll() { map.clear() }
    }

    private class FakeReceiptDao : ReadingReceiptDao {
        private val map = linkedMapOf<String, ReadingReceiptEntity>()
        private val flow = MutableStateFlow<List<ReadingReceiptEntity>>(emptyList())
        override fun observeRecent(limit: Int): Flow<List<ReadingReceiptEntity>> = flow.map { it.take(limit) }
        override suspend fun getRecent(limit: Int): List<ReadingReceiptEntity> = map.values.sortedByDescending { it.endedAtMillis }.take(limit)
        override suspend fun getAll(): List<ReadingReceiptEntity> = map.values.sortedByDescending { it.endedAtMillis }
        override suspend fun upsert(receipt: ReadingReceiptEntity) { map[receipt.receiptId] = receipt; flow.value = getAll() }
        override suspend fun upsertAll(receipts: List<ReadingReceiptEntity>) { receipts.forEach { map[it.receiptId] = it }; flow.value = getAll() }
        override suspend fun trimToLatest(keepCount: Int) {
            val keep = getAll().take(keepCount).map { it.receiptId }.toSet()
            map.keys.retainAll(keep)
            flow.value = getAll()
        }
        override suspend fun deleteAll() { map.clear(); flow.value = emptyList() }
    }

    private class FakeDailyStatDao : DailyStatDao {
        private val map = linkedMapOf<String, DailyStatEntity>()
        private val flow = MutableStateFlow<List<DailyStatEntity>>(emptyList())
        override fun observeRecent(limitDays: Int): Flow<List<DailyStatEntity>> = flow.map { it.take(limitDays) }
        override suspend fun getAll(): List<DailyStatEntity> = map.values.sortedByDescending { it.dateIso }
        override suspend fun findByDate(dateIso: String): DailyStatEntity? = map[dateIso]
        override suspend fun upsert(stat: DailyStatEntity) { map[stat.dateIso] = stat; flow.value = getAll() }
        override suspend fun upsertAll(stats: List<DailyStatEntity>) { stats.forEach { map[it.dateIso] = it }; flow.value = getAll() }
        override suspend fun deleteAll() { map.clear(); flow.value = emptyList() }
    }

    @Test
    fun bookRepositorySavesProgressAndCascadesDelete() = runTest {
        val repo = BookRepository(FakeBookDao(), FakeChapterDao(), FakeBookmarkDao())
        repo.saveBook(BookEntity(bookUrl = "b1", name = "故乡", isSample = true))
        repo.replaceChapters(
            "b1",
            listOf(ChapterEntity(bookUrl = "b1", chapterIndex = 0, title = "正文", url = "u0")),
        )
        repo.saveBookmark(BookmarkEntity(bookUrl = "b1", bookName = "故乡", chapterIndex = 0, chapterPos = 42))
        repo.saveProgress("b1", chapterIndex = 0, chapterPos = 99, chapterTitle = "正文", timeMillis = 1234L)

        val updated = repo.findBook("b1")
        assertNotNull(updated)
        assertEquals(99, updated!!.durChapterPos)
        assertEquals(1234L, updated.durChapterTime)

        repo.deleteBook("b1")
        assertNull(repo.findBook("b1"))
        assertTrue(repo.getChapters("b1").isEmpty())
        assertTrue(repo.getAllBookmarks().isEmpty())
    }

    @Test
    fun bookSourceRepositoryChunks2380SourcesSafely() = runTest {
        val dao = FakeBookSourceDao()
        val repo = BookSourceRepository(dao)
        val batch = (1..2380).map { i ->
            BookSourceEntity(bookSourceUrl = "https://s$i.test", bookSourceName = "源$i")
        }
        repo.upsertAll(batch)
        assertEquals(2380, repo.count())
        assertTrue(dao.chunkSizes.all { it <= 250 })
    }

    @Test
    fun learningRepositoryPreservesFirstFootprintMuteAndRollsUpReceipts() = runTest {
        val repo = LearningRepository(FakeWordStateDao(), FakeReceiptDao(), FakeDailyStatDao())
        repo.recordFirstEncounter("w1", "故乡", "正文", "我冒了严寒", nowMillis = 100L)
        repo.recordFirstEncounter("w1", "面壁者", "第575章", "另一段原话", nowMillis = 200L)

        val ws = repo.findWordState("w1")!!
        assertEquals(2, ws.exposures)
        assertEquals(100L, ws.firstSeenMillis)
        assertEquals("故乡", ws.firstBookTitle)
        assertEquals("我冒了严寒", ws.firstSnippet)

        repo.setWordMuted("w1", true)
        assertEquals(setOf("w1"), repo.getMutedWordIds())
        repo.setWordMuted("w2", true)
        assertEquals(setOf("w1", "w2"), repo.getMutedWordIds())

        for (i in 1..65) {
            repo.saveReceipt(
                ReadingReceiptEntity(
                    receiptId = "r-$i",
                    endedAtMillis = i.toLong(),
                    effectiveSeconds = 1800.0,
                    hanziCount = 4000,
                    encounterCount = 30,
                    newFamiliarCount = 3,
                    reviewedCount = 2,
                ),
            )
        }
        assertEquals(60, repo.getAllReceipts().size)

        val latest = repo.getRecentReceipts(1).single()
        repo.recordSessionRollup(latest, dateIso = "2026-12-29", reviewsAttempted = 4, reviewsCorrect = 3)
        val stat = repo.getAllDailyStats().single()
        assertEquals("2026-12-29", stat.dateIso)
        assertEquals(1800L, stat.readingSeconds)
        assertEquals(4000L, stat.hanziRead)
        assertEquals(30, stat.exposures)
        assertEquals(1, stat.sessionsCompleted)
        assertEquals(3, stat.newWords)
        assertEquals(2, stat.consolidatedWords)
        assertEquals(4, stat.reviewsAttempted)
        assertEquals(3, stat.reviewsCorrect)
    }
}
