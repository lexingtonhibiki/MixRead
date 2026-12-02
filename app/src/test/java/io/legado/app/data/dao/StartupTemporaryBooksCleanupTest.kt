package io.legado.app.data.dao

import androidx.room.Room
import io.legado.app.constant.BookType
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class StartupTemporaryBooksCleanupTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(), AppDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun cleanupPrunesEmptyTemporaryBookButPreservesChaptersAndProgress() {
        val temporary = BookType.text or BookType.notShelf
        db.bookDao.insert(
            Book(bookUrl = "empty", type = temporary),
            Book(bookUrl = "chapters", type = temporary),
            Book(bookUrl = "index", type = temporary, durChapterIndex = 607),
            Book(bookUrl = "position", type = temporary, durChapterPos = 25),
            Book(bookUrl = "title", type = temporary, durChapterTitle = "Chapter 1"),
            Book(bookUrl = "count", type = temporary, totalChapterNum = 836),
            Book(bookUrl = "shelf", type = BookType.text),
        )
        db.bookChapterDao.insert(*(0 until 836).map { index ->
            BookChapter(url = "chapter-$index", bookUrl = "chapters", index = index)
        }.toTypedArray())

        db.bookDao.deleteNotShelfBook()

        assertNull(db.bookDao.getBook("empty"))
        listOf("chapters", "index", "position", "title", "count", "shelf").forEach {
            assertNotNull("book $it should survive", db.bookDao.getBook(it))
        }
        assertEquals(836, db.bookChapterDao.getChapterCount("chapters"))
        assertEquals(607, db.bookDao.getBook("index")!!.durChapterIndex)
        assertEquals(25, db.bookDao.getBook("position")!!.durChapterPos)
    }
}
