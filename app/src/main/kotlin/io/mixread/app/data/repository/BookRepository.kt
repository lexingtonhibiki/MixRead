package io.mixread.app.data.repository

import io.mixread.app.data.db.BookDao
import io.mixread.app.data.db.BookEntity
import io.mixread.app.data.db.BookmarkDao
import io.mixread.app.data.db.BookmarkEntity
import io.mixread.app.data.db.ChapterDao
import io.mixread.app.data.db.ChapterEntity
import kotlinx.coroutines.flow.Flow

/**
 * Shelf, reading position, TOC cache, and bookmark repository.
 */
class BookRepository(
    private val bookDao: BookDao,
    private val chapterDao: ChapterDao,
    private val bookmarkDao: BookmarkDao,
) {
    fun observeShelf(): Flow<List<BookEntity>> = bookDao.observeShelf()

    suspend fun getAllBooks(): List<BookEntity> = bookDao.getAll()

    suspend fun getSampleBooks(): List<BookEntity> = bookDao.getSampleBooks()

    suspend fun findBook(bookUrl: String): BookEntity? = bookDao.findByUrl(bookUrl)

    suspend fun getMostRecentBook(): BookEntity? = bookDao.getMostRecentBook()

    suspend fun saveBook(book: BookEntity) {
        bookDao.upsert(book)
    }

    suspend fun saveBooks(books: List<BookEntity>) {
        if (books.isNotEmpty()) {
            bookDao.upsertAll(books)
        }
    }

    suspend fun saveProgress(
        bookUrl: String,
        chapterIndex: Int,
        chapterPos: Int,
        chapterTitle: String?,
        timeMillis: Long = System.currentTimeMillis(),
    ) {
        bookDao.updateProgress(
            bookUrl = bookUrl,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            chapterPos = chapterPos.coerceAtLeast(0),
            chapterTitle = chapterTitle,
            timeMillis = timeMillis,
        )
    }

    suspend fun setPinned(bookUrl: String, pinned: Boolean) {
        bookDao.updatePinned(bookUrl, pinned)
    }

    suspend fun deleteBook(bookUrl: String) {
        chapterDao.deleteByBook(bookUrl)
        bookmarkDao.deleteByBook(bookUrl)
        bookDao.deleteByUrl(bookUrl)
    }

    suspend fun getChapters(bookUrl: String): List<ChapterEntity> = chapterDao.getByBook(bookUrl)

    suspend fun getChapter(bookUrl: String, chapterIndex: Int): ChapterEntity? =
        chapterDao.getChapter(bookUrl, chapterIndex)

    suspend fun replaceChapters(bookUrl: String, chapters: List<ChapterEntity>) {
        chapterDao.replaceForBook(bookUrl, chapters)
    }

    fun observeBookmarks(bookUrl: String): Flow<List<BookmarkEntity>> =
        bookmarkDao.observeByBook(bookUrl)

    suspend fun getAllBookmarks(): List<BookmarkEntity> = bookmarkDao.getAll()

    suspend fun saveBookmark(bookmark: BookmarkEntity): Long = bookmarkDao.upsert(bookmark)

    suspend fun deleteBookmark(id: Long) {
        bookmarkDao.deleteById(id)
    }
}
