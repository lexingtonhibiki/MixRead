package io.mixread.source.classics

import io.mixread.source.model.SourceBook
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the 4 preserved offline Wikisource public-domain classics:
 * - 《故乡》: 1 chapter
 * - 《三国演义》: 120 chapters
 * - 《西游记》: 100 chapters
 * - 《红楼梦》: 120 chapters
 * Total: 341 chapters, verifying byte-for-byte UTF-8 integrity for every single asset.
 */
class WikisourceClassicsTest {

    private val assetsRoot: File by lazy {
        val candidates = listOf(
            File("app/src/main/assets"),
            File("../app/src/main/assets"),
        )
        candidates.firstOrNull { File(it, WikisourceClassics.CATALOG_ASSET).isFile }
            ?: error("无法定位内置名著 assets 目录，当前工作目录: ${File(".").absolutePath}")
    }

    private fun newClassics(): WikisourceClassics = WikisourceClassics(
        assetOpener = { relative ->
            val file = File(assetsRoot, relative)
            if (file.isFile) file.inputStream() else null
        },
    )

    @Test
    fun catalogHasExact4BooksAnd341ByteIntactChapters() {
        val classics = newClassics()
        val source = WikisourceClassics.newSource()

        val expectedCounts = linkedMapOf(
            WikisourceClassics.GUXIANG_URL to 1,
            WikisourceClassics.SANGUO_URL to 120,
            WikisourceClassics.XIYOU_URL to 100,
            WikisourceClassics.HONGLOU_URL to 120,
        )

        assertEquals(4, classics.catalog.size)
        assertEquals(expectedCounts.keys, classics.catalog.map { it.url }.toSet())

        var totalChapters = 0
        for (edition in classics.catalog) {
            val expectedCount = expectedCounts.getValue(edition.url)
            assertEquals("《${edition.title}》章节数量不符", expectedCount, edition.chapters.size)
            assertTrue("书名不能为空", edition.title.isNotBlank())
            assertTrue("作者不能为空", edition.author.isNotBlank())

            val toc = classics.chapters(source, edition.url)
            assertNotNull(toc)
            assertEquals(expectedCount, toc!!.size)

            val uniqueUrls = HashSet<String>(expectedCount)
            edition.chapters.forEachIndexed { index, chapterSpec ->
                val assetRel = chapterSpec.asset
                assertNotNull("${edition.title}[$index] 缺少离线 asset 路径", assetRel)

                val assetFile = File(assetsRoot, assetRel!!)
                assertTrue("离线章节文件不存在: $assetRel", assetFile.isFile)

                val diskBytes = assetFile.readBytes()
                assertTrue("离线章节文件过小或为空: $assetRel (${diskBytes.size} B)", diskBytes.size >= 1024)

                val chapterUrl = chapterSpec.url(edition.url)
                assertTrue("发现重复章节 URL: $chapterUrl", uniqueUrls.add(chapterUrl))
                assertEquals(chapterUrl, toc[index].url)
                assertEquals(index, toc[index].index)

                val byUrl = classics.readOfflineChapter(edition.url, chapterUrl)
                val byIndex = classics.readOfflineChapterByIndex(edition.url, index)
                assertEquals(byUrl, byIndex)
                assertArrayEquals(
                    "章节字节与源文件不一致: $assetRel",
                    diskBytes,
                    byUrl.toByteArray(Charsets.UTF_8),
                )
                assertFalse("检测到 UTF-8 替换字符 U+FFFD: $assetRel", byUrl.contains('\uFFFD'))
                assertFalse("检测到 NUL 字节: $assetRel", byUrl.contains('\u0000'))
                totalChapters++
            }
        }

        assertEquals(WikisourceClassics.TOTAL_EXPECTED_CHAPTERS, totalChapters)
    }

    @Test
    fun sourceMetadataSearchFillAndReverseTocWorkOffline() {
        val classics = newClassics()
        val source = WikisourceClassics.newSource()

        assertEquals(WikisourceClassics.SOURCE_URL, source.bookSourceUrl)
        assertEquals(false, source.enabledCookieJar)
        assertTrue(classics.isCatalog(source, WikisourceClassics.CATALOG_URL))
        assertFalse(classics.isCatalog(source, "https://other.example.test"))
        assertTrue(classics.ownsBook(source, WikisourceClassics.GUXIANG_URL))
        assertFalse(classics.ownsBook(source, "https://other.example.test/book/1"))

        assertEquals(4, classics.allBooks(source).size)
        assertEquals(1, classics.findBooks(source, query = "鲁迅").size)
        assertEquals(1, classics.findBooks(source, query = "三國").size)
        assertEquals(1, classics.findBooks(source, query = "吴承恩").size)
        assertEquals(1, classics.findBooks(source, query = "红楼梦").size)
        assertTrue(classics.findBooks(source, query = "故乡", page = 2).isEmpty())
        assertEquals(2, classics.findBooks(source, query = "", shouldBreak = { it >= 2 }).size)

        val book = SourceBook(bookUrl = WikisourceClassics.SANGUO_URL, origin = source.bookSourceUrl, originName = source.bookSourceName)
        assertTrue(classics.fillBookInfo(source, book))
        assertEquals("三国演义", book.name)
        assertEquals(WikisourceClassics.SANGUO_URL, book.tocUrl)

        val forward = classics.chapters(source, book.bookUrl, reverseToc = false)!!
        val reversed = classics.chapters(source, book.bookUrl, reverseToc = true)!!
        assertEquals(forward.first().url, reversed.last().url)
        assertEquals(forward.last().url, reversed.first().url)
        assertEquals(0, reversed.first().index)
    }

    @Test
    fun parseChapterTextStripsWikiChromeAndNavigationParagraphs() {
        val html = """
            <html><body>
              <div id="mw-content-text">
                <div class="mw-parser-output">
                  <p><a href="/prev">上一回</a> <a href="/toc">回目录</a> <a href="/next">下一回</a></p>
                  <p>第一段正文<sup class="reference">[1]</sup><span class="mw-editsection">[编辑]</span>。</p>
                  <p>第二段&nbsp;正文&mdash;完整。</p>
                  <script>alert('x');</script>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val text = WikisourceClassics.parseChapterText(html)
        assertTrue(text.contains("第一段正文。"))
        assertTrue(text.contains("第二段 正文—完整。"))
        assertFalse(text.contains("上一回"))
        assertFalse(text.contains("[1]"))
        assertFalse(text.contains("[编辑]"))
        assertFalse(text.contains("alert"))
    }
}
