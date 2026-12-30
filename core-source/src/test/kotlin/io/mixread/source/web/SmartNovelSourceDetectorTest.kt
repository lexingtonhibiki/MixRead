package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.model.BookSource
import io.mixread.source.model.BookSourceJsonCodec
import io.mixread.source.model.SourceBook
import io.mixread.source.rule.AnalyzeRule
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress

class SmartNovelSourceDetectorTest {

    private inline fun withLocalHtmlServer(
        routes: Map<String, String>,
        block: (baseUrl: String, client: MixReadHttpClient) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            for ((path, html) in routes) {
                server.createContext(path) { exchange ->
                    val bytes = html.toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            }
            server.start()
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            block(baseUrl, MixReadHttpClient())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun detectFromHtmlParsesChineseNovelTocResolvesRelativeUrlsKeepsAllChaptersAndPrefixesCss() {
        val tocUrl = "https://www.biquge.test/book/42/index.html"
        val html = """
            <!doctype html>
            <html>
              <head>
                <meta property="og:novel:book_name" content="凡人修仙传" />
                <meta property="og:novel:author" content="忘语" />
                <meta property="og:site_name" content="笔趣阁测试站" />
                <title>凡人修仙传最新章节_笔趣阁测试站</title>
              </head>
              <body>
                <nav class="top-nav">
                  <a href="/">首页</a>
                  <a href="/xuanhuan/">玄幻</a>
                  <a href="/xiuzhen/">修真</a>
                  <a href="/rank/">排行榜</a>
                </nav>
                <div id="info">
                  <h1>凡人修仙传</h1>
                </div>
                <div id="list">
                  <dl>
                    <dt>正文目录</dt>
                    <dd><a href="1.html">第一章 山边小村</a></dd>
                    <dd><a href="/book/42/2.html">第二章 青牛镇</a></dd>
                    <dd><a href="../42/3.html">第三章 七玄门</a></dd>
                    <dd><a href="//cdn.biquge.test/book/42/4.html">第四章 墨大夫</a></dd>
                    <dd><a href="?chapter=5">第五章 长春功</a></dd>
                    <dd><a href="https://www.biquge.test/book/42/6.html">第六章 神秘小瓶</a></dd>
                    <dd><a href="javascript:void(0)">第七章 无效脚本链接</a></dd>
                    <dd><a href="7.html">第七章 绿液奇效</a></dd>
                    <dd><a href="8.html">第八章 眨眼剑法</a></dd>
                    <dd><a href="9.html">第九章 厉飞雨</a></dd>
                    <dd><a href="10.html">第十章 抽髓丸</a></dd>
                    <dd><a href="11.html">第十一章 夺舍风波</a></dd>
                    <dd><a href="12.html">第十二章 离开七玄门</a></dd>
                  </dl>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detected = SmartNovelSourceDetector.detectFromHtml(tocUrl, html)

        assertEquals("凡人修仙传", detected.detectedTitle)
        assertEquals("忘语", detected.detectedAuthor)
        assertTrue(detected.detectedTocSelector.isNotBlank())
        assertEquals("", detected.detectedContentSelector)
        assertEquals(10, detected.sampleChapters.size)
        assertEquals(12, detected.allChapters.size)

        // Verify RFC 3986 relative URL resolution across every relative form.
        assertEquals("第一章 山边小村" to "https://www.biquge.test/book/42/1.html", detected.sampleChapters[0])
        assertEquals("第二章 青牛镇" to "https://www.biquge.test/book/42/2.html", detected.sampleChapters[1])
        assertEquals("第三章 七玄门" to "https://www.biquge.test/book/42/3.html", detected.sampleChapters[2])
        assertEquals("第四章 墨大夫" to "https://cdn.biquge.test/book/42/4.html", detected.sampleChapters[3])
        assertEquals("第五章 长春功" to "https://www.biquge.test/book/42/index.html?chapter=5", detected.sampleChapters[4])
        assertEquals("第六章 神秘小瓶" to "https://www.biquge.test/book/42/6.html", detected.sampleChapters[5])
        assertEquals("第七章 绿液奇效" to "https://www.biquge.test/book/42/7.html", detected.sampleChapters[6])
        assertEquals("第十二章 离开七玄门" to "https://www.biquge.test/book/42/12.html", detected.allChapters[11])

        // Verify emitted BookSource contract uses @CSS: prefixing safely.
        val source = detected.source
        assertEquals(BookSource.TYPE_TEXT, source.bookSourceType)
        assertTrue(source.enabled)
        assertEquals("https://www.biquge.test", source.bookSourceUrl)
        assertEquals("笔趣阁测试站", source.bookSourceName)
        assertEquals("@CSS:${detected.detectedTocSelector}", source.ruleToc?.chapterList)
        assertEquals("text", source.ruleToc?.chapterName)
        assertEquals("href", source.ruleToc?.chapterUrl)
        assertNotNull(source.ruleContent?.content)
        assertTrue(source.ruleContent!!.content!!.startsWith("@CSS:"))
        assertTrue(detected.confidenceNote.contains("目录"))
        assertTrue(detected.confidenceNote.contains(detected.detectedTocSelector))

        // Verify emitted TOC selector works in both Jsoup and MixRead AnalyzeRule end-to-end.
        val jsoupLinks = Jsoup.parse(html, tocUrl).select(detected.detectedTocSelector)
        assertTrue(jsoupLinks.size >= 12)

        val analyzeRule = AnalyzeRule(source = source).setContent(html, tocUrl)
        analyzeRule.setRedirectUrl(tocUrl)
        val ruleElements = analyzeRule.getElements(source.ruleToc!!.chapterList!!)
        assertEquals(jsoupLinks.size, ruleElements.size)
        assertEquals("第一章 山边小村", analyzeRule.getString(source.ruleToc.chapterName, mContent = ruleElements[0]))
        assertEquals(
            "https://www.biquge.test/book/42/1.html",
            analyzeRule.getString(source.ruleToc.chapterUrl, mContent = ruleElements[0], isUrl = true),
        )

        // Verify BookSource JSON serialization round-trip succeeds cleanly.
        val encoded = BookSourceJsonCodec.encodeSingle(source)
        val decoded = BookSourceJsonCodec.decodeSingle(encoded).getOrThrow()
        assertEquals(source.bookSourceUrl, decoded.bookSourceUrl)
        assertEquals(source.ruleToc, decoded.ruleToc)
        assertEquals(source.ruleContent, decoded.ruleContent)
    }

    @Test
    fun detectFromHtmlDedupsLatestChaptersKeepingChapter1First() {
        val tocUrl = "https://www.novel-dup.test/book/7/"
        val bodyItems = (1..15).joinToString("\n") { i ->
            """<dd><a href="$i.html">第${i}章 章节标题$i</a></dd>"""
        }
        val html = """
            <!doctype html>
            <html>
              <head><title>大道朝天 - 测试站</title></head>
              <body>
                <div id="list">
                  <dl>
                    <dt>最新章节</dt>
                    <dd><a href="15.html">第15章 章节标题15</a></dd>
                    <dd><a href="14.html">第14章 章节标题14</a></dd>
                    <dt>正文目录</dt>
                    $bodyItems
                  </dl>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detected = SmartNovelSourceDetector.detectFromHtml(tocUrl, html)
        assertEquals(15, detected.allChapters.size)
        assertEquals("第1章 章节标题1" to "https://www.novel-dup.test/book/7/1.html", detected.allChapters[0])
        assertEquals("第15章 章节标题15" to "https://www.novel-dup.test/book/7/15.html", detected.allChapters[14])
    }

    @Test
    fun detectFromHtmlDetectsChapterContentAndSeparatesIntraPageVsNextChapter() {
        val chapterUrl = "https://m.novel.test/read/88/101.html"
        val html = """
            <!doctype html>
            <html>
              <head>
                <meta property="og:title" content="诡秘之主" />
                <title>第一章 绯红 - 诡秘之主</title>
              </head>
              <body>
                <div class="chapter-header">
                  <h1>第一章 绯红</h1>
                </div>
                <div id="chaptercontent">
                  <p>痛！好痛！头好痛！</p>
                  <p>光怪陆离满是低语的梦境迅速支离破碎，熟睡中的周明瑞只觉得脑袋抽痛异常，仿佛被人用棒子狠狠抡了一下。</p>
                  <p>他挣扎着睁开双眼，窗外是一轮诡异的绯红之月，静静悬在深沉的夜幕之上。</p>
                </div>
                <div class="pager">
                  <a href="100.html">上一章</a>
                  <a href="/read/88/">返回目录</a>
                  <a href="101_2.html">下一页</a>
                  <a href="102.html">下一章</a>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detected = SmartNovelSourceDetector.detectFromHtml(chapterUrl, html)

        assertEquals("诡秘之主", detected.detectedTitle)
        assertEquals("", detected.detectedTocSelector)
        assertTrue(detected.sampleChapters.isEmpty())
        assertEquals("#chaptercontent", detected.detectedContentSelector)
        assertEquals("@CSS:#chaptercontent@html", detected.source.ruleContent?.content)
        assertEquals("@CSS:a:contains(下一页)@href", detected.source.ruleContent?.nextContentUrl)
        assertEquals("https://m.novel.test/read/88/", detected.detectedTocPageUrl)
        assertEquals("https://m.novel.test/read/88/102.html", detected.detectedNextChapterUrl)
        assertEquals("https://m.novel.test/read/88/100.html", detected.detectedPrevChapterUrl)
        assertEquals("https://m.novel.test", detected.source.bookSourceUrl)

        // Verify AnalyzeRule evaluates the emitted @CSS: content and nextContentUrl rules end-to-end.
        val rule = AnalyzeRule(source = detected.source).setContent(html, chapterUrl)
        rule.setRedirectUrl(chapterUrl)
        val rawBody = rule.getString(detected.source.ruleContent?.content, unescape = false)
        val plainBody = HtmlContentFormatter.formatPlain(rawBody)
        assertTrue(plainBody.contains("绯红之月"))
        val nextUrls = rule.getStringList(detected.source.ruleContent?.nextContentUrl, isUrl = true)
        assertEquals(listOf("https://m.novel.test/read/88/101_2.html"), nextUrls)
    }

    @Test
    fun detectFromHtmlHandlesCombinedEnglishTocAndContentWithoutConfusingNextChapterForNextPage() {
        val url = "https://fiction.example.test/series/starlight/"
        val html = """
            <!doctype html>
            <html>
              <head>
                <title>Starlight Chronicles - FictionHub</title>
              </head>
              <body>
                <h1>Starlight Chronicles</h1>
                <ul class="chapter-list">
                  <li><a href="ch-1">Chapter 1: Into the Void</a></li>
                  <li><a href="ch-2">Chapter 2: Signal Lost</a></li>
                  <li><a href="ch-3">Chapter 3: The Relay</a></li>
                </ul>
                <div class="read-content">
                  <p>The orbital beacon flickered twice before locking onto the southern horizon, casting silver arcs across the ice shelf.</p>
                  <p>Elena checked her telemetry slate, noting that the reserve cells had barely twelve hours left before sunset.</p>
                </div>
                <div class="nav-bottom">
                  <a href="ch-2">下一章</a>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detected = SmartNovelSourceDetector.detectFromHtml(url, html)

        assertEquals("Starlight Chronicles", detected.detectedTitle)
        assertEquals("ul.chapter-list li a", detected.detectedTocSelector)
        assertEquals("@CSS:ul.chapter-list li a", detected.source.ruleToc?.chapterList)
        assertEquals(".read-content", detected.detectedContentSelector)
        assertEquals("@CSS:.read-content@html", detected.source.ruleContent?.content)
        // Inter-chapter "下一章" must NOT pollute intra-chapter nextContentUrl.
        assertNull(detected.source.ruleContent?.nextContentUrl)
        assertEquals("https://fiction.example.test/series/starlight/ch-2", detected.detectedNextChapterUrl)
        assertEquals(3, detected.allChapters.size)
        assertEquals(
            "Chapter 1: Into the Void" to "https://fiction.example.test/series/starlight/ch-1",
            detected.sampleChapters[0],
        )
        assertTrue(detected.confidenceNote.contains("高置信度"))
    }

    @Test
    fun detectFromHtmlFallsBackToHighestScoringProseBlockWhenNoKnownContentSelectorExists() {
        val url = "https://custom.novel.test/ch/9"
        val html = """
            <!doctype html>
            <html>
              <head><title>长夜余火_自定义书站</title></head>
              <body>
                <aside class="sidebar">
                  <p>广告与侧边栏推荐文案，包含大量跳转链接。</p>
                  <a href="/ad1">点击下载</a>
                  <a href="/ad2">立即试玩</a>
                </aside>
                <div class="story-canvas">
                  <p>旧世界毁灭后的第一百年，灰土荒原上的风依然带着刺骨的寒意，吹过锈蚀的高架桥遗迹。</p>
                  <p>商见曜背着沉重的行囊走在小队最前方，手里的战术手电在浓雾中照出一道昏黄的光柱。</p>
                  <p>远处的废墟里隐约传来金属摩擦的声响，所有人立刻停下脚步，屏住呼吸警惕地望向黑暗深处。</p>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detected = SmartNovelSourceDetector.detectFromHtml(url, html)

        assertEquals("长夜余火", detected.detectedTitle)
        assertEquals("div.story-canvas", detected.detectedContentSelector)
        assertEquals("@CSS:div.story-canvas@html", detected.source.ruleContent?.content)

        val rule = AnalyzeRule(source = detected.source).setContent(html, url)
        val extracted = HtmlContentFormatter.formatPlain(rule.getString(detected.source.ruleContent?.content, unescape = false))
        assertTrue(extracted.contains("商见曜"))
        assertFalse(extracted.contains("点击下载"))
    }

    @Test
    fun resolveNovelFromTocProbesChapter1AndRunsEndToEndWithMixReadWebBook() = runTest {
        val tocHtml = """
            <!doctype html>
            <html>
              <head><meta property="og:novel:book_name" content="修仙测试传" /><meta property="og:novel:author" content="佚名" /></head>
              <body>
                <ul class="toc-list">
                  ${(1..12).joinToString("\n") { """<li><a href="ch$it.html">第${it}章 试炼$it</a></li>""" }}
                </ul>
              </body>
            </html>
        """.trimIndent()
        val ch1Html = """
            <!doctype html>
            <html>
              <head><title>第1章 试炼1 - 修仙测试传</title></head>
              <body>
                <h1>第1章 试炼1</h1>
                <div id="BookText">
                  <p>山风吹过青云峰，少年站在石阶上凝望远方的云海，心中默默运转刚刚领悟的心法口诀。</p>
                  <p>天际缓缓亮起一道金光，灵气如潮水般涌入经脉之中，令他精神一振，迈步走向山门之外。</p>
                </div>
              </body>
            </html>
        """.trimIndent()

        withLocalHtmlServer(mapOf("/book/1/" to tocHtml, "/book/1/ch1.html" to ch1Html)) { base, client ->
            val tocUrl = "$base/book/1/"
            val resolved = SmartNovelSourceDetector.resolveNovelFromUrl(tocUrl, client)

            assertNotNull(resolved)
            resolved!!
            assertEquals("修仙测试传", resolved.title)
            assertEquals("佚名", resolved.author)
            assertEquals(12, resolved.chapters.size)
            assertEquals(0, resolved.startChapterIndex)
            assertEquals("#BookText", resolved.detectedContentSelector)
            assertEquals("@CSS:#BookText@html", resolved.source.ruleContent?.content)

            // End-to-end execution through MixReadWebBook using the emitted @CSS: rules.
            val webBook = MixReadWebBook(httpClient = client)
            val sb = SourceBook(bookUrl = tocUrl, tocUrl = tocUrl, origin = resolved.source.bookSourceUrl)
            val webChapters = webBook.getChapterList(resolved.source, sb)
            assertEquals(12, webChapters.size)
            val ch1Content = webBook.getChapterContent(resolved.source, sb, webChapters[0])
            assertTrue(ch1Content.contains("青云峰"))
        }
    }

    @Test
    fun resolveNovelFromChapterHopsToTocMergesRulesAndPositionsStartChapter() = runTest {
        val ch3Html = """
            <!doctype html>
            <html>
              <head><title>第三章 云深处 - 沧海记</title></head>
              <body>
                <h1>第三章 云深处</h1>
                <div class="story-body">
                  <p>夜雨敲打着青瓦屋檐，灯火在风中微微摇晃。他收起竹简，起身推开了木窗望向长街尽头。</p>
                  <p>远处传来更鼓声，街角石桥上立着一位身披蓑衣的旅人，正静静等候渡船靠岸。</p>
                  <p>雾气顺着石阶缓缓漫上来，江面上的渔火明灭不定，仿佛预示着这场漫长的旅途才刚刚拉开序幕。</p>
                </div>
                <div class="chapter-nav">
                  <a href="2.html">上一章</a>
                  <a href="/novel/9/">返回目录</a>
                  <a href="4.html">下一章</a>
                </div>
              </body>
            </html>
        """.trimIndent()
        val tocHtml = """
            <!doctype html>
            <html>
              <head><meta property="og:novel:book_name" content="沧海记" /></head>
              <body>
                <div id="catalog">
                  <a href="1.html">第一章 出海</a>
                  <a href="2.html">第二章 雾岛</a>
                  <a href="3.html">第三章 云深处</a>
                  <a href="4.html">第四章 归途</a>
                </div>
              </body>
            </html>
        """.trimIndent()

        withLocalHtmlServer(mapOf("/novel/9/3.html" to ch3Html, "/novel/9/" to tocHtml)) { base, client ->
            val tocUrl = "$base/novel/9/"
            val ch3Url = "$base/novel/9/3.html"
            val resolved = SmartNovelSourceDetector.resolveNovelFromUrl(ch3Url, client)

            assertNotNull(resolved)
            resolved!!
            assertTrue(resolved.usedTocHop)
            assertFalse(resolved.isChainOnly)
            assertEquals(tocUrl, resolved.bookUrl)
            assertEquals("沧海记", resolved.title)
            assertEquals(4, resolved.chapters.size)
            assertEquals(2, resolved.startChapterIndex)
            assertEquals("@CSS:div.story-body@html", resolved.source.ruleContent?.content)
            assertTrue(resolved.source.ruleToc!!.chapterList!!.startsWith("@CSS:"))
        }
    }

    @Test
    fun resolveNovelFromChapterChainWithoutTocReturnsStarterTwoChapterChain() = runTest {
        val ch1Html = """
            <!doctype html>
            <html>
              <head><title>孤本连载</title></head>
              <body>
                <h1>第一章 启程</h1>
                <div id="nr1">
                  <p>晨光洒在石板路上，驿站门前的骏马轻轻刨动前蹄，等待远行的旅人整装上马。</p>
                  <p>他检查了行囊里的水囊与地图，翻身跃上马背，沿着古道向北方的群山疾驰而去。</p>
                </div>
                <a href="/read/2">下一章</a>
              </body>
            </html>
        """.trimIndent()

        withLocalHtmlServer(mapOf("/read/1" to ch1Html)) { base, client ->
            val ch1Url = "$base/read/1"
            val ch2Url = "$base/read/2"
            val resolved = SmartNovelSourceDetector.resolveNovelFromUrl(ch1Url, client)

            assertNotNull(resolved)
            resolved!!
            assertTrue(resolved.isChainOnly)
            assertEquals(2, resolved.chapters.size)
            assertEquals(ch1Url, resolved.chapters[0].second)
            assertEquals(ch2Url, resolved.chapters[1].second)
            assertEquals(0, resolved.startChapterIndex)
        }
    }

    @Test
    fun resolveNovelFromPlainBlogArticleReturnsNull() = runTest {
        val html = """
            <!doctype html>
            <html>
              <head><title>Kotlin 性能调优笔记</title></head>
              <body>
                <article>
                  <h1>Kotlin 性能调优笔记</h1>
                  <p>本文总结了日常编写 Kotlin 服务时减少内存分配与提升可读性的几个常见技巧。</p>
                  <p>优先使用不可变数据结构，并在热路径上避免无意义的集合拷贝与装箱操作。</p>
                </article>
              </body>
            </html>
        """.trimIndent()

        withLocalHtmlServer(mapOf("/posts/kotlin-tips" to html)) { base, client ->
            assertNull(SmartNovelSourceDetector.resolveNovelFromUrl("$base/posts/kotlin-tips", client))
        }
    }

    @Test
    fun detectFromHtmlPreservesNonDefaultPortAndResolvesBaseHref() {
        val url = "http://novel.local:8080/books/9/toc.html"
        val html = """
            <!doctype html>
            <html>
              <head>
                <base href="/mirror/9/" />
                <title>镜中世界</title>
              </head>
              <body>
                <div id="chapters">
                  <a href="c1.html">第一回 镜湖初雪</a>
                  <a href="c2.html">第二回 青石古道</a>
                </div>
              </body>
            </html>
        """.trimIndent()

        val detected = SmartNovelSourceDetector.detectFromHtml(url, html)

        assertEquals("http://novel.local:8080", detected.source.bookSourceUrl)
        assertEquals("镜中世界", detected.detectedTitle)
        assertEquals(2, detected.allChapters.size)
        assertEquals("第一回 镜湖初雪" to "http://novel.local:8080/mirror/9/c1.html", detected.sampleChapters[0])
        assertEquals("第二回 青石古道" to "http://novel.local:8080/mirror/9/c2.html", detected.sampleChapters[1])
    }

    @Test
    fun fetchAndDetectRejectsInvalidOrNonHttpUrlsWithoutNetworkCall() = runTest {
        val httpClient = MixReadHttpClient()
        val invalidUrls = listOf(
            "",
            "   ",
            "ftp://novel.test/book/1",
            "file:///C:/books/1.html",
            "javascript:void(0)",
            "novel.test/book/1",
        )

        for (badUrl in invalidUrls) {
            try {
                SmartNovelSourceDetector.fetchAndDetect(badUrl, httpClient)
                fail("Expected IllegalArgumentException for invalid URL: '$badUrl'")
            } catch (_: IllegalArgumentException) {
                // Expected fail-fast validation before any network call.
            }
        }
    }
}
