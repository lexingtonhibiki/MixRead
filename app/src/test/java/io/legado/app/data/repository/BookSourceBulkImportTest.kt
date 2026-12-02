package io.legado.app.data.repository

import android.app.Application
import androidx.room.Room
import io.legado.app.data.AppDatabase
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.BookSource
import io.legado.app.ui.book.source.manage.skipEmptyBookSourceUrls
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BookSourceBulkImportTest {

    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `empty source URLs are counted without discarding valid sources`() {
        val rows = GSON.fromJsonArray<BookSource>(
            """[
                {"bookSourceUrl":"https://example.invalid/a"},
                {"bookSourceUrl":""},
                {"bookSourceUrl":"  "},
                {"bookSourceUrl":null},
                {},
                {"bookSourceUrl":"https://example.invalid/b"}
            ]"""
        ).getOrThrow()

        val (valid, skipped) = skipEmptyBookSourceUrls(rows)

        assertEquals(4, skipped)
        assertEquals(listOf("https://example.invalid/a", "https://example.invalid/b"), valid.map { it.bookSourceUrl })
    }

    @Test
    fun `large import checks existing sources in bounded batches by full URL`() = runBlocking {
        val first = source("Aa", "Old name", order = 12)
        val second = source("BB", "Another source", order = 34)
        assertEquals(first.hashCode(), second.hashCode())

        val stored = listOf(first, second) + List(3_100) { source(it.toString()) }
        database.bookSourceDao.insert(*stored.toTypedArray())
        val input = stored.map { it.copy(bookSourceName = "Imported name") } +
            listOf(first.copy(), source("new"))

        val batches = mutableListOf<List<String>>()
        val countingDao = Proxy.newProxyInstance(
            BookSourceDao::class.java.classLoader,
            arrayOf(BookSourceDao::class.java),
        ) { _, method, arguments ->
            check(method.name == "getBookSources")
            @Suppress("UNCHECKED_CAST")
            val urls = arguments.single() as List<String>
            batches.add(urls)
            database.bookSourceDao.getBookSources(urls)
        } as BookSourceDao

        val existing = BookSourceRepository(countingDao).findExistingForImport(input)

        assertEquals(13, batches.size)
        assertTrue(batches.all { it.size in 1..250 })
        assertEquals(input.map { it.bookSourceUrl }.distinct(), batches.flatten())
        assertEquals(stored.size, existing.size)
        assertEquals("Old name", existing.getValue(first.bookSourceUrl).bookSourceName)
        assertEquals(34, existing.getValue(second.bookSourceUrl).customOrder)
        assertFalse(existing.containsKey(source("new").bookSourceUrl))
    }

    private fun source(path: String, name: String = path, order: Int = 0) = BookSource(
        bookSourceUrl = "https://example.invalid/$path",
        bookSourceName = name,
        customOrder = order,
    )
}
