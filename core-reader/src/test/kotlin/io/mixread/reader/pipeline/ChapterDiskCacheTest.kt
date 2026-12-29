package io.mixread.reader.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ChapterDiskCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `book folder and chapter filenames match legacy format exactly`() {
        val bookName = "面壁者:但元婴期/典藏版.v2"
        val bookUrl = "https://example.com/books/mianbizhe?id=607"
        val chapterTitle = "第575章 你知道江离不？"

        val expectedBookMd5 = legacyMd516(bookUrl)
        val expectedChapterMd5 = legacyMd516(chapterTitle)

        // Strip \ / : * ? " < > | . then take first 9 chars.
        assertEquals("面壁者但元婴期典藏$expectedBookMd5", ChapterDiskCache.bookFolderName(bookName, bookUrl))
        assertEquals("00607-$expectedChapterMd5.nb", ChapterDiskCache.chapterFileName(607, chapterTitle))
        assertEquals("00000-${legacyMd516("序章")}.nb", ChapterDiskCache.chapterFileName(0, "序章"))
    }

    @Test
    fun `reuses pre-existing legacy book_cache file and reads UTF-8`() {
        val externalFiles = tempFolder.newFolder("external")
        val cache = ChapterDiskCache.forExternalFiles(externalFiles, syncOnWrite = false)
        val book = CacheBookKey("面壁者，但元婴期", "https://example.com/book/1")
        val chapter = CacheChapterKey(607, "第575章 你知道江离不？")

        val expectedFile = File(
            externalFiles,
            "book_cache/${ChapterDiskCache.bookFolderName(book.name, book.url)}/" +
                ChapterDiskCache.chapterFileName(chapter.index, chapter.title),
        )
        expectedFile.parentFile!!.mkdirs()
        expectedFile.writeText("正文第一段。\n江离微笑着点了点头。", Charsets.UTF_8)

        assertTrue(cache.contains(book, chapter))
        assertEquals("正文第一段。\n江离微笑着点了点头。", cache.read(book, chapter))
    }

    @Test
    fun `atomic write creates clean nb file overwrites and leaves no tmp files`() {
        val cacheDir = tempFolder.newFolder("book_cache")
        val cache = ChapterDiskCache(cacheDir, syncOnWrite = false)
        val book = CacheBookKey("故乡", "wikisource://guxiang")
        val chapter = CacheChapterKey(0, "故乡")

        assertTrue(cache.write(book, chapter, "第一版内容"))
        assertEquals("第一版内容", cache.read(book, chapter))

        assertTrue(cache.write(book, chapter, "第二版完整UTF-8内容😀"))
        assertEquals("第二版完整UTF-8内容😀", cache.read(book, chapter))

        val dir = cache.bookDirectory(book)
        val files = dir.listFiles()!!.map { it.name }
        assertEquals(listOf(ChapterDiskCache.chapterFileName(0, "故乡")), files)
    }

    @Test
    fun `empty content is neither written nor returned as cache hit`() {
        val cacheDir = tempFolder.newFolder("book_cache")
        val cache = ChapterDiskCache(cacheDir, syncOnWrite = false)
        val book = CacheBookKey("三国演义", "wikisource://sanguo")
        val chapter = CacheChapterKey(1, "第一回")

        assertFalse(cache.write(book, chapter, ""))
        assertFalse(cache.contains(book, chapter))
        assertNull(cache.read(book, chapter))

        val file = cache.chapterFile(book, chapter)
        file.parentFile!!.mkdirs()
        file.writeText("", Charsets.UTF_8)
        assertFalse(cache.contains(book, chapter))
        assertNull(cache.read(book, chapter))
    }

    @Test
    fun `concurrent atomic writes never corrupt content or leave tmp files`() {
        val cacheDir = tempFolder.newFolder("book_cache")
        val cache = ChapterDiskCache(cacheDir, syncOnWrite = false)
        val book = CacheBookKey("西游记", "wikisource://xiyou")
        val chapter = CacheChapterKey(3, "第四回")
        val pool = Executors.newFixedThreadPool(4)
        val payloads = (0 until 40).map { i -> "PAYLOAD-$i-" + "中".repeat(256) }

        try {
            payloads.forEach { payload ->
                pool.submit {
                    assertTrue(cache.write(book, chapter, payload))
                }
            }
            pool.shutdown()
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        val finalText = cache.read(book, chapter)
        assertTrue(finalText in payloads)
        assertEquals(0, cache.purgeTempFiles(book))
    }

    @Test
    fun `deleteBook removes only target book and handles path traversal characters safely`() {
        val cacheDir = tempFolder.newFolder("book_cache")
        val cache = ChapterDiskCache(cacheDir, syncOnWrite = false)
        val bookA = CacheBookKey("../../evil/book", "https://example.com/a")
        val bookB = CacheBookKey("红楼梦", "wikisource://honglou")
        val ch0 = CacheChapterKey(0, "第一回")

        assertTrue(cache.write(bookA, ch0, "A-content"))
        assertTrue(cache.write(bookB, ch0, "B-content"))

        assertTrue(cache.bookDirectory(bookA).parentFile!!.canonicalFile == cacheDir.canonicalFile)
        assertTrue(cache.bookCacheSizeBytes(bookA) > 0L)

        assertTrue(cache.deleteBook(bookA))
        assertNull(cache.read(bookA, ch0))
        assertEquals("B-content", cache.read(bookB, ch0))

        assertTrue(cache.clearAll())
        assertTrue(cacheDir.exists())
        assertNull(cache.read(bookB, ch0))
    }

    private fun legacyMd516(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.substring(8, 24)
    }
}
