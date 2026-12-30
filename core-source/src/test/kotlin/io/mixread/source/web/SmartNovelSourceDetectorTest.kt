package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import io.mixread.source.model.BookSource
import io.mixread.source.model.BookSourceJsonCodec
import io.mixread.source.rule.AnalyzeRule
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SmartNovelSourceDetectorTest {

    @Test
    fun detectFromHtmlParsesChineseNovelTocResolvesRelativeUrlsAndLimitsSamplesTo10() {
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
        assertTrue(detected.detectedTocSelector.isNotBlank())
        assertEquals("", detected.detectedContentSelector)
        assertEquals(10, detected.sampleChapters.size)

        // Verify RFC 3986 relative URL resolution across every relative form.
        assertEquals("第一章 山边小村" to "https://www.biquge.test/book/42/1.html", detected.sampleChapters[0])
        assertEquals("第二章 青牛镇" to "https://www.biquge.test/book/42/2.html", detected.sampleChapters[1])
        assertEquals("第三章 七玄门" to "https://www.biquge.test/book/42/3.html", detected.sampleChapters[2])
        assertEquals("第四章 墨大夫" to "https://cdn.biquge.test/book/42/4.html", detected.sampleChapters[3])
        assertEquals("第五章 长春功" to "https://www.biquge.test/book/42/index.html?chapter=5", detected.sampleChapters[4])
        assertEquals("第六章 神秘小瓶" to "https://www.biquge.test/book/42/6.html", detected.sampleChapters[5])
        assertEquals("第七章 绿液奇效" to "https://www.biquge.test/book/42/7.html", detected.sampleChapters[6])
        assertEquals("第十章 抽髓丸" to "https://www.biquge.test/book/42/10.html", detected.sampleChapters[9])

        // Verify emitted BookSource contract & debuggability.
        val source = detected.source
        assertEquals(BookSource.TYPE_TEXT, source.bookSourceType)
        assertTrue(source.enabled)
        assertEquals("https://www.biquge.test", source.bookSourceUrl)
        assertEquals("笔趣阁测试站", source.bookSourceName)
        assertEquals(detected.detectedTocSelector, source.ruleToc?.chapterList)
        assertEquals("text", source.ruleToc?.chapterName)
        assertEquals("href", source.ruleToc?.chapterUrl)
        assertNotNull(source.ruleContent?.content)
        assertTrue(detected.confidenceNote.contains("目录"))
        assertTrue(detected.confidenceNote.contains(detected.detectedTocSelector))

        // Verify emitted TOC selector works in both Jsoup and MixRead AnalyzeRule end-to-end.
        val jsoupLinks = Jsoup.parse(html, tocUrl).select(detected.detectedTocSelector)
        assertTrue(jsoupLinks.size >= 12)

        val analyzeRule = AnalyzeRule(source = source).setContent(html, tocUrl)
        analyzeRule.setRedirectUrl(tocUrl)
        val ruleElements = analyzeRule.getElements(source.ruleToc!!.chapterList!!)
        assertEquals(jsoupLinks.size, ruleElements.size)
        assertEquals("第一章 山边小村", analyzeRule.getString(source.ruleToc!!.chapterName, mContent = ruleElements[0]))
        assertEquals(
            "https://www.biquge.test/book/42/1.html",
            analyzeRule.getString(source.ruleToc!!.chapterUrl, mContent = ruleElements[0], isUrl = true),
        )

        // Verify BookSource JSON serialization round-trip succeeds cleanly.
        val encoded = BookSourceJsonCodec.encodeSingle(source)
        val decoded = BookSourceJsonCodec.decodeSingle(encoded).getOrThrow()
        assertEquals(source.bookSourceUrl, decoded.bookSourceUrl)
        assertEquals(source.ruleToc, decoded.ruleToc)
        assertEquals(source.ruleContent, decoded.ruleContent)
    }

    @Test
    fun detectFromHtmlDetectsChapterContentSelectorAndNextContentUrl() {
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
        assertEquals("#chaptercontent@html", detected.source.ruleContent?.content)
        assertEquals("a:contains(下一页)@href", detected.source.ruleContent?.nextContentUrl)
        assertEquals("https://m.novel.test", detected.source.bookSourceUrl)
        assertTrue(detected.confidenceNote.contains("#chaptercontent"))

        // Verify AnalyzeRule evaluates the emitted content and nextContentUrl rules end-to-end.
        val rule = AnalyzeRule(source = detected.source).setContent(html, chapterUrl)
        rule.setRedirectUrl(chapterUrl)
        val rawBody = rule.getString(detected.source.ruleContent?.content, unescape = false)
        val plainBody = HtmlContentFormatter.formatPlain(rawBody)
        assertTrue(plainBody.contains("绯红之月"))
        val nextUrls = rule.getStringList(detected.source.ruleContent?.nextContentUrl, isUrl = true)
        assertEquals(listOf("https://m.novel.test/read/88/101_2.html"), nextUrls)
    }

    @Test
    fun detectFromHtmlHandlesCombinedEnglishTocAndContentWithNextChapterLink() {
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
        assertEquals(".read-content", detected.detectedContentSelector)
        assertEquals("a:contains(下一章)@href", detected.source.ruleContent?.nextContentUrl)
        assertEquals(3, detected.sampleChapters.size)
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
        assertEquals("div.story-canvas@html", detected.source.ruleContent?.content)

        val rule = AnalyzeRule(source = detected.source).setContent(html, url)
        val extracted = HtmlContentFormatter.formatPlain(rule.getString(detected.source.ruleContent?.content, unescape = false))
        assertTrue(extracted.contains("商见曜"))
        assertFalse(extracted.contains("点击下载"))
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
        assertEquals(2, detected.sampleChapters.size)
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
