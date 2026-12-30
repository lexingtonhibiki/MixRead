package io.mixread.source.web

import io.mixread.source.http.MixReadHttpClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UrlArticleExtractorTest {

    @Test
    fun isWeChatOfficialUrlMatchesHostAndSubdomainAndRejectsSpoofedOrInvalid() {
        assertTrue(UrlArticleExtractor.isWeChatOfficialUrl("https://mp.weixin.qq.com/s/abc123XYZ"))
        assertTrue(UrlArticleExtractor.isWeChatOfficialUrl("http://mp.weixin.qq.com/s?__biz=MzA1&mid=100"))
        assertTrue(UrlArticleExtractor.isWeChatOfficialUrl("https://MP.WEIXIN.QQ.COM/s/upperCase"))
        assertTrue(UrlArticleExtractor.isWeChatOfficialUrl("https://res.mp.weixin.qq.com/s/sub"))
        assertTrue(UrlArticleExtractor.isWeChatOfficialUrl("  https://mp.weixin.qq.com/s/trimmed  "))

        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("https://fakemp.weixin.qq.com/s/spoof"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("https://weixin.qq.com/s/root"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("https://evil.example/?u=https://mp.weixin.qq.com/s/1"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("ftp://mp.weixin.qq.com/s/1"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("javascript:alert('mp.weixin.qq.com')"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("file:///mp.weixin.qq.com/s/1"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("mp.weixin.qq.com/s/no-scheme"))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl(""))
        assertFalse(UrlArticleExtractor.isWeChatOfficialUrl("   "))
    }

    @Test
    fun extractFromHtmlParsesWeChatArticleAndStripsScriptsAndQrPromos() {
        val url = "https://mp.weixin.qq.com/s/MixReadDemo001"
        val html = """
            <!doctype html>
            <html>
              <head>
                <meta property="og:title" content="OG 备选标题" />
                <meta property="og:site_name" content="微信公众平台" />
                <title>页面标题</title>
              </head>
              <body>
                <h1 class="rich_media_title" id="activity-name">
                  深入理解沉浸式双语阅读体验
                </h1>
                <div id="meta_content">
                  <span class="rich_media_meta rich_media_meta_nickname">
                    <a id="js_name" href="javascript:void(0);"> 深度阅读实验室 </a>
                  </span>
                </div>
                <div class="rich_media_content" id="js_content" style="visibility: hidden;">
                  <style>.hidden-tip { color: red; }</style>
                  <script>console.log("wechat tracking");</script>
                  <section>
                    <p>第一段：在中文语境中穿插少量目标语言词汇，可以显著降低认知负荷。</p>
                    <section>
                      <p>第二段第一行<br/>第二段第二行，保留清晰段落换行。</p>
                    </section>
                    <p>第三段：借助间隔重复与自然语境复现，词汇记忆会更加牢固。</p>
                  </section>
                  <div class="qr_code_pc">
                    <p>微信扫一扫关注该公众号</p>
                  </div>
                  <div class="reward_area">赞赏作者</div>
                  <p>长按识别上方二维码，关注我们获取更多更新</p>
                  <p>点个在看，转发给更多朋友</p>
                </div>
              </body>
            </html>
        """.trimIndent()

        val article = UrlArticleExtractor.extractFromHtml(url, html)

        assertEquals(url, article.url)
        assertTrue(article.isWeChatOfficial)
        assertEquals("深入理解沉浸式双语阅读体验", article.title)
        assertEquals("深度阅读实验室", article.author)
        assertEquals("微信公众平台", article.siteName)

        val paragraphs = article.content.split("\n\n")
        assertEquals(4, paragraphs.size)
        assertEquals("第一段：在中文语境中穿插少量目标语言词汇，可以显著降低认知负荷。", paragraphs[0])
        assertEquals("第二段第一行", paragraphs[1])
        assertEquals("第二段第二行，保留清晰段落换行。", paragraphs[2])
        assertEquals("第三段：借助间隔重复与自然语境复现，词汇记忆会更加牢固。", paragraphs[3])

        assertFalse(article.content.contains("wechat tracking"))
        assertFalse(article.content.contains("hidden-tip"))
        assertFalse(article.content.contains("扫一扫"))
        assertFalse(article.content.contains("赞赏作者"))
        assertFalse(article.content.contains("二维码"))
        assertFalse(article.content.contains("点个在看"))
    }

    @Test
    fun extractFromHtmlWeChatFallsBackToOgTitleAndNicknameClass() {
        val url = "https://mp.weixin.qq.com/s/FallbackArticle"
        val html = """
            <!doctype html>
            <html>
              <head>
                <meta property="og:title" content="使用 OG 标题回退的公众号文章" />
                <title>忽略的 Title</title>
              </head>
              <body>
                <span class="rich_media_meta_nickname">备选公众号名</span>
                <div id="js_content">
                  <p>这是一段干净的正文内容，验证标题与作者的回退链路。</p>
                </div>
              </body>
            </html>
        """.trimIndent()

        val article = UrlArticleExtractor.extractFromHtml(url, html)

        assertTrue(article.isWeChatOfficial)
        assertEquals("使用 OG 标题回退的公众号文章", article.title)
        assertEquals("备选公众号名", article.author)
        assertEquals("微信公众号", article.siteName)
        assertTrue(article.content.contains("这是一段干净的正文内容"))
    }

    @Test
    fun extractFromHtmlParsesGenericTechBlogAndRemovesBoilerplateNoise() {
        val url = "https://engineering.example.test/posts/kotlin-coroutines"
        val html = """
            <!doctype html>
            <html>
              <head>
                <meta property="og:site_name" content="Example Engineering" />
                <meta name="author" content="Alice Chen" />
                <title>Kotlin Coroutines in Production - Example Engineering</title>
                <style>body { font-family: sans-serif; }</style>
              </head>
              <body>
                <header>
                  <nav>
                    <a href="/">Home</a>
                    <a href="/blog">Blog</a>
                    <a href="/about">About</a>
                  </nav>
                  <h1>Kotlin Coroutines in Production</h1>
                </header>
                <div class="ad">Limited offer: buy cloud credits now!</div>
                <div class="advertisement">Sponsored banner text</div>
                <aside class="sidebar">
                  <h3>Popular Posts</h3>
                  <a href="/p1">Post 1</a>
                  <a href="/p2">Post 2</a>
                </aside>
                <main>
                  <article class="post-body">
                    <p>Structured concurrency ties every background task to an explicit lifecycle scope, preventing silent coroutine leaks across screens.</p>
                    <p>When a parent scope cancels, child jobs cancel cooperatively and release sockets, file descriptors, and memory buffers predictably.</p>
                    <p>In mobile readers, combining Dispatchers.IO for disk streaming with bounded semaphores keeps scrolling smooth even on budget devices.</p>
                  </article>
                  <div class="related-links">
                    <a href="/a">Read more article A</a>
                    <a href="/b">Read more article B</a>
                    <a href="/c">Read more article C</a>
                    <a href="/d">Read more article D</a>
                  </div>
                </main>
                <section class="comment">
                  <p>User comment: thanks for sharing this post!</p>
                </section>
                <footer>Copyright 2026 Example Engineering</footer>
                <script>window.__ANALYTICS__ = true;</script>
              </body>
            </html>
        """.trimIndent()

        val article = UrlArticleExtractor.extractFromHtml(url, html)

        assertFalse(article.isWeChatOfficial)
        assertEquals("Kotlin Coroutines in Production", article.title)
        assertEquals("Alice Chen", article.author)
        assertEquals("Example Engineering", article.siteName)

        val paragraphs = article.content.split("\n\n")
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[0].startsWith("Structured concurrency"))
        assertTrue(paragraphs[1].startsWith("When a parent scope cancels"))
        assertTrue(paragraphs[2].startsWith("In mobile readers"))

        assertFalse(article.content.contains("Limited offer"))
        assertFalse(article.content.contains("Sponsored banner"))
        assertFalse(article.content.contains("Popular Posts"))
        assertFalse(article.content.contains("User comment"))
        assertFalse(article.content.contains("Copyright 2026"))
        assertFalse(article.content.contains("__ANALYTICS__"))
        assertFalse(article.content.contains("Read more article A"))
    }

    @Test
    fun extractFromHtmlPrefersDenseChineseProseOverLinkHeavyDirectoryDiv() {
        val url = "https://www.essay.test/read/42"
        val html = """
            <!doctype html>
            <html>
              <head><title>漫谈排版美学</title></head>
              <body>
                <div class="site-directory">
                  <a href="/1">首页推荐栏目</a>
                  <a href="/2">科技前沿资讯列表</a>
                  <a href="/3">人文历史精选合集</a>
                  <a href="/4">设计美学每周刊</a>
                  <a href="/5">深度长文年度排行</a>
                  <a href="/6">编辑部推荐专题</a>
                </div>
                <div class="entry-content">
                  <p>优秀的阅读排版，从来不是堆砌花哨的装饰，而是让字距、行距与留白彼此呼应。</p>
                  <p>当读者翻开一页长文时，视线能够自然沿着段落节奏向下流动，不被突兀的广告和杂乱导航打断。</p>
                  <p>这也是为何正文抽取算法需要同时考察文本长度、标点密度与链接密度惩罚。</p>
                </div>
              </body>
            </html>
        """.trimIndent()

        val article = UrlArticleExtractor.extractFromHtml(url, html)

        assertFalse(article.isWeChatOfficial)
        assertEquals("漫谈排版美学", article.title)
        assertEquals("essay.test", article.siteName)
        assertTrue(article.content.contains("优秀的阅读排版"))
        assertTrue(article.content.contains("标点密度与链接密度惩罚"))
        assertEquals(3, article.content.split("\n\n").size)
        assertFalse(article.content.contains("编辑部推荐专题"))
    }

    @Test
    fun fetchAndExtractRejectsInvalidOrNonHttpUrlsWithoutNetworkCall() = runTest {
        val httpClient = MixReadHttpClient()
        val invalidUrls = listOf(
            "",
            "   ",
            "ftp://example.test/article.html",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "data:text/html,<h1>Hi</h1>",
            "example.test/missing-scheme",
        )

        for (badUrl in invalidUrls) {
            try {
                UrlArticleExtractor.fetchAndExtract(badUrl, httpClient)
                fail("Expected IllegalArgumentException for invalid URL: '$badUrl'")
            } catch (_: IllegalArgumentException) {
                // Expected fail-fast validation before any network call.
            }
        }
    }

    @Test
    fun extractFromHtmlStripsCloudflareEmailPlaceholdersAndEmptyParentheses() {
        val url = "https://www.ruanyifeng.com/blog/2024/11/weekly-issue-324.html"
        val html = """
            <!doctype html>
            <html>
              <head><title>科技爱好者周刊（第 324 期）</title></head>
              <body>
                <article class="post-content">
                  <p>本期周刊继续分享值得关注的技术动态与开源工具，欢迎读者投稿交流。</p>
                  <p>合作请邮件联系（<a href="/cdn-cgi/l/email-protection" class="__cf_email__">[email&#160;protected]</a>）。</p>
                  <p>For feedback, contact us (<a href="/cdn-cgi/l/email-protection">[EMAIL PROTECTED]</a>) anytime.</p>
                  <p>Reach support ([email protected]).</p>
                  <p>调用 init() 后如有疑问请联系（ [email protected] ）。</p>
                  <p>（[email protected]）</p>
                  <p>[email protected]</p>
                </article>
              </body>
            </html>
        """.trimIndent()

        val article = UrlArticleExtractor.extractFromHtml(url, html)
        val paragraphs = article.content.split("\n\n")

        assertEquals(5, paragraphs.size)
        assertEquals("本期周刊继续分享值得关注的技术动态与开源工具，欢迎读者投稿交流。", paragraphs[0])
        assertEquals("合作请邮件联系。", paragraphs[1])
        assertEquals("For feedback, contact us anytime.", paragraphs[2])
        assertEquals("Reach support.", paragraphs[3])
        assertEquals("调用 init() 后如有疑问请联系。", paragraphs[4])

        assertFalse(article.content.contains("protected", ignoreCase = true))
        assertFalse(article.content.contains("（）"))
    }

    @Test
    fun extractFromHtmlDropsDecorativeSeparatorLinesWhilePreservingProseAndDialogue() {
        val url = "https://www.ruanyifeng.com/blog/2024/11/weekly-issue-324.html"
        val html = """
            <!doctype html>
            <html>
              <head><title>排版与对话测试</title></head>
              <body>
                <article class="entry-content">
                  <p>第一段：科技周刊记录每周值得分享的科技内容，周五发布，保持简洁清晰的排版。</p>
                  <p>==================</p>
                  <p>------</p>
                  <p>______</p>
                  <p>******</p>
                  <p>—————</p>
                  <p>────────</p>
                  <p>━━━━━━━━</p>
                  <p>······</p>
                  <p>~~~~~~</p>
                  <p>######</p>
                  <p>* * *</p>
                  <p>……</p>
                  <p>“……你真的打算重写整个解析器吗？”</p>
                  <p>——是的，而且还要保持现有测试全部通过。</p>
                  <p>----</p>
                  <p># 科技动态</p>
                </article>
              </body>
            </html>
        """.trimIndent()

        val article = UrlArticleExtractor.extractFromHtml(url, html)
        val paragraphs = article.content.split("\n\n")

        assertEquals(
            listOf(
                "第一段：科技周刊记录每周值得分享的科技内容，周五发布，保持简洁清晰的排版。",
                "……",
                "“……你真的打算重写整个解析器吗？”",
                "——是的，而且还要保持现有测试全部通过。",
                "----",
                "# 科技动态",
            ),
            paragraphs,
        )
    }

    @Test
    fun extractFromHtmlCleansAuthorMetadataPrefixesAcrossGenericAndWeChat() {
        val ruanyifengHtml = """
            <!doctype html>
            <html>
              <head><title>科技爱好者周刊（第 324 期）</title></head>
              <body>
                <div class="asset-meta">
                  <span class="byline">作者： <a href="https://www.ruanyifeng.com/">阮一峰</a></span>
                </div>
                <article>
                  <p>这里记录每周值得分享的科技内容，涵盖软件工程、开源工具与前沿观察，周五发布。</p>
                </article>
              </body>
            </html>
        """.trimIndent()

        val ruanyifengArticle = UrlArticleExtractor.extractFromHtml(
            "https://www.ruanyifeng.com/blog/2024/11/weekly-issue-324.html",
            ruanyifengHtml,
        )
        assertEquals("阮一峰", ruanyifengArticle.author)

        val wechatHtml = """
            <!doctype html>
            <html>
              <head><title>公众号排版测试</title></head>
              <body>
                <h1 id="activity-name">深度阅读方法论</h1>
                <div id="meta_content">
                  <span class="rich_media_meta rich_media_meta_text">文｜张三</span>
                </div>
                <div id="js_content">
                  <p>长文阅读重在建立稳定的思考节奏，避免被碎片信息反复打断。</p>
                </div>
              </body>
            </html>
        """.trimIndent()

        val wechatArticle = UrlArticleExtractor.extractFromHtml(
            "https://mp.weixin.qq.com/s/AuthorPrefixDemo",
            wechatHtml,
        )
        assertEquals("张三", wechatArticle.author)

        val fallbackHtml = """
            <!doctype html>
            <html>
              <head>
                <meta name="author" content="作者：" />
                <title>Author Fallback</title>
              </head>
              <body>
                <a rel="author">Author: Alice Chen</a>
                <article>
                  <p>Structured content extraction ensures clean typography and crisp author credits on bookshelf covers.</p>
                </article>
              </body>
            </html>
        """.trimIndent()

        val fallbackArticle = UrlArticleExtractor.extractFromHtml(
            "https://blog.example.test/posts/author-fallback",
            fallbackHtml,
        )
        assertEquals("Alice Chen", fallbackArticle.author)

        assertEquals("阮一峰", UrlArticleExtractor.cleanAuthor("作者： 阮一峰"))
        assertEquals("阮一峰", UrlArticleExtractor.cleanAuthor("作者:阮一峰"))
        assertEquals("Alice Chen", UrlArticleExtractor.cleanAuthor("Author: Alice Chen"))
        assertEquals("Alice Chen", UrlArticleExtractor.cleanAuthor("author:  Alice Chen"))
        assertEquals("李四", UrlArticleExtractor.cleanAuthor("文/李四"))
        assertEquals("李四", UrlArticleExtractor.cleanAuthor("文 / 李四"))
        assertEquals("王五", UrlArticleExtractor.cleanAuthor("文｜王五"))
        assertEquals("王五", UrlArticleExtractor.cleanAuthor("文 | 王五"))
        assertEquals("文森特", UrlArticleExtractor.cleanAuthor("文森特"))
        assertEquals("阮一峰", UrlArticleExtractor.cleanAuthor("作者： 阮一峰（[email protected]）"))
    }
}
