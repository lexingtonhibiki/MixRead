package io.legado.app.model.webBook

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.time.ZonedDateTime

class WikisourceClassicsTest {
    private val assets = File("src/main/assets")
    private val catalog by lazy {
        WikisourceClassics.parseCatalog(assets.resolve(WikisourceClassics.catalogAsset).readText())
    }

    @Test
    fun bundledEditionsHaveStableDistinctChapterPaths() {
        val classics = catalog.filter { it.path != "故鄉" }
        assertEquals(
            mapOf("三國演義" to 120, "西遊記" to 100, "紅樓夢" to 120),
            classics.associate { it.path to it.chapters.size }
        )
        for (edition in classics) {
            assertTrue(edition.revision.all(Char::isDigit) && edition.revision.isNotBlank())
            assertEquals(
                (1..edition.chapters.size).map { "第${it.toString().padStart(3, '0')}回" },
                edition.chapters.map { it.path },
            )
            assertTrue(edition.chapters.all { it.title.length > it.path.length })
        }
    }

    @Test
    fun everyClassicChapterMatchesItsPinnedOfflineText() {
        val provenance = JsonParser.parseString(assets.resolve("mixread/classics/provenance.json").readText())
            .asJsonObject.getAsJsonArray("works")
        assertEquals(
            listOf("三國演義", "西遊記", "紅樓夢"),
            provenance.map { it.asJsonObject.get("path").asString }
        )
        for (work in provenance) {
            val edition = catalog.single { it.path == work.asJsonObject.get("path").asString }
            val pinnedChapters = work.asJsonObject.getAsJsonArray("chapters")
            assertEquals(edition.chapters.size, pinnedChapters.size())
            for ((chapter, pinned) in edition.chapters.zip(pinnedChapters)) {
                val metadata = pinned.asJsonObject
                val asset = requireNotNull(chapter.asset)
                assertEquals(chapter.path, metadata.get("path").asString)
                assertEquals(asset, metadata.get("asset").asString)
                val content = assets.resolve(asset).readBytes()
                val hash = MessageDigest.getInstance("SHA-256").digest(content)
                    .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                assertEquals(asset, metadata.get("bytes").asInt, content.size)
                assertEquals(asset, metadata.get("textSha256").asString, hash)
                val text = content.decodeToString(throwOnInvalidSequence = true)
                assertTrue(asset, text.length >= 1200)
                assertFalse(asset, text.contains("回目录") || text.contains('|') || text.contains('\uFFFD'))
            }
        }
    }

    @Test
    fun classicSnapshotsContainOriginalTextAtOpeningMiddleAndEnding() {
        val samples = mapOf(
            "三國演義" to listOf(1 to "滚滚长江东逝水", 60 to "却说那进计于刘璋者", 120 to "鼎足三分已成梦"),
            "西遊記" to listOf(1 to "混沌未分天地乱", 50 to "心地频频扫", 100 to "《西游记》至此终。"),
            "紅樓夢" to listOf(1 to "因曾历过一番梦幻之后", 60 to "话说袭人因问平儿", 120 to "由来同一梦"),
        )
        for ((path, chapters) in samples) {
            val edition = catalog.single { it.path == path }
            for ((number, marker) in chapters) {
                val asset = requireNotNull(edition.chapters[number - 1].asset)
                assertTrue(asset, marker in assets.resolve(asset).readText())
            }
        }
        val lastSanguo = requireNotNull(catalog.single { it.path == "三國演義" }.chapters.last().asset)
        assertTrue("孙𩅦" in assets.resolve(lastSanguo).readText())
    }

    @Test
    fun offlineStoryIncludesTheCompletePinnedText() {
        val edition = catalog.single { it.title == "故乡" }
        val chapter = edition.chapters.single()
        assertEquals(edition.url, chapter.url(edition.url))
        val text = assets.resolve(requireNotNull(chapter.asset)).readLines()
        assertEquals(89, text.size)
        assertTrue(text.first().startsWith("我冒了严寒"))
        assertEquals("（一九二一年一月。）", text.last())
    }

    @Test
    fun searchesSimplifiedTraditionalAndAuthorAliasesWithoutNetwork() {
        for (query in listOf("红楼", "紅樓夢", "曹雪芹", "石 頭 記")) {
            assertEquals(listOf("红楼梦"), catalog.filter { it.matches(query) }.map { it.title })
        }
        assertTrue(catalog.none { it.matches("没有这本书") })
    }

    @Test
    fun chapterParserKeepsParagraphsAndVerseLinesInOrder() {
        val html = """
            <div id="mw-content-text"><div class="mw-parser-output">
            <div class="ws-header"><p>跳过</p></div>
            <p><a href="/toc">回目录</a>　<a href="/next">下一回</a></p>
            <p>第一段<sup class="reference">脚注</sup></p><dl><dd>其一<br>其二</dd></dl>
            <div class="prp-pages-output"><div class="poem"><p>另一首</p></div></div>
            <p>结<a href="/wiki/尾">尾</a></p>
            <div class="ws-footer"><p>下一回导航</p></div>
            </div></div>
        """.trimIndent()
        assertEquals(
            listOf("第一段", "其一", "其二", "另一首", "结尾"),
            WikisourceClassics.parseChapterText(html).lineSequence().map(String::trim).toList(),
        )
    }

    @Test
    fun chapterParserRejectsServerPageWithoutNovelContent() {
        assertTrue(WikisourceClassics.parseChapterText("<html><p>服务器提示</p></html>").isBlank())
    }

    @Test
    fun chapterParserSupportsMinervaSectionsSeenOnAndroid() {
        val html = """
            <div id="mw-content-text"><div class="mw-parser-output">
            <section id="mf-section-0">
            <div class="ws-header"><p>导航</p></div>
            <div class="prose">
            <p>词曰：</p><dl><dd>第一行<br>第二行</dd></dl>
            <p>话说天下大势。</p>
            </div></section><section id="mf-section-1">
            <div class="prp-pages-output"><p>下一段。</p></div>
            <div class="ws-footer"><p>版权提示</p></div>
            </section></div></div>
        """.trimIndent()
        assertEquals(
            listOf("词曰：", "第一行", "第二行", "话说天下大势。", "下一段。"),
            WikisourceClassics.parseChapterText(html).lineSequence().map(String::trim).toList(),
        )
    }

    @Test
    fun observesRetryAfterSecondsAndHttpDate() {
        val now = ZonedDateTime.parse("2026-11-11T09:00:00Z")
        assertEquals(30L, WikisourceClassics.retryDelaySeconds("30", now))
        assertEquals(75L, WikisourceClassics.retryDelaySeconds("Wed, 11 Nov 2026 09:01:15 GMT", now))
        assertEquals(60L, WikisourceClassics.retryDelaySeconds("invalid", now))
    }
}
