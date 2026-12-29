package io.mixread.source.rule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM compatibility tests for [AnalyzeRule], [RhinoRuntime], and [JsExtensions]:
 * - CSS (Jsoup) including `@CSS:`, `isUrl`, and `##regex##replacement`
 * - XPath (JsoupXPath) including `@XPath:` and implicit `//`
 * - JSONPath including `@Json:` and implicit `$.`
 * - Regex via [AnalyzeByRegex] and `:` all-in-one mode
 * - Chained `@js:` / `<js>...</js>` (Rhino interpreted mode + Hutool MD5 / Base64 / AES)
 * - `{{}}` template expressions and `@put` / `@get` rule variables
 */
class AnalyzeRuleCompatibilityTest {

    private val sampleHtml = """
        <!doctype html>
        <html>
          <body>
            <h1 class="book-title">故乡（修订版）</h1>
            <div class="list">
              <article class="item">
                <a class="name" href="/book/101.html">三国演义</a>
                <span class="author">罗贯中</span>
              </article>
              <article class="item">
                <a class="name" href="/book/102.html">西游记</a>
                <span class="author">吴承恩</span>
              </article>
            </div>
            <div id="content">第一段&nbsp;正文<br/>第二段【广告】内容</div>
          </body>
        </html>
    """.trimIndent()

    private val sampleJson = """
        {
          "meta": { "author": "鲁迅", "count": 2 },
          "data": {
            "books": [
              { "title": "呐喊", "url": "/nahan" },
              { "title": "彷徨", "url": "/panghuang" }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun cssJsoupSelectorsUrlResolutionAndRegexReplaceWork() {
        val rule = AnalyzeRule()
            .setContent(sampleHtml, "https://example.test/list/index.html")
        rule.setRedirectUrl("https://example.test/list/index.html")

        assertEquals("故乡（修订版）", rule.getString("h1.book-title@text"))
        assertEquals("故乡", rule.getString("@CSS:h1.book-title@text##（.*）##"))
        assertEquals("101", rule.getString("class.item.0@a.name@href##\\d+##\$0###"))

        val items = rule.getElements("div.list article.item")
        assertEquals(2, items.size)
        assertEquals("三国演义", rule.getString("a.name@text", mContent = items[0]))
        assertEquals("https://example.test/book/101.html", rule.getString("a.name@href", mContent = items[0], isUrl = true))
        assertEquals("吴承恩", rule.getString("span.author@text", mContent = items[1]))

        val authors = rule.getStringList("article.item span.author@text")
        assertEquals(listOf("罗贯中", "吴承恩"), authors)
    }

    @Test
    fun xpathJsoupXPathSelectorsWorkExplicitlyAndImplicitly() {
        val rule = AnalyzeRule().setContent(sampleHtml)

        assertEquals("故乡（修订版）", rule.getString("@XPath://h1[@class='book-title']/text()"))
        assertEquals("罗贯中", rule.getString("//article[@class='item'][1]/span[@class='author']/text()"))

        val names = rule.getStringList("@XPath://article[@class='item']/a[@class='name']/text()")
        assertEquals(listOf("三国演义", "西游记"), names)

        val nodes = rule.getElements("//article[@class='item']")
        assertEquals(2, nodes.size)
    }

    @Test
    fun jsonPathSelectorsWorkExplicitlyAndImplicitly() {
        val rule = AnalyzeRule().setContent(sampleJson)

        assertEquals("鲁迅", rule.getString("$.meta.author"))
        assertEquals("呐喊", rule.getString("@Json:$.data.books[0].title"))

        val titles = rule.getStringList("$.data.books[*].title")
        assertEquals(listOf("呐喊", "彷徨"), titles)

        val objects = rule.getElements("$.data.books[*]")
        assertEquals(2, objects.size)
        assertEquals("彷徨", rule.getString("title", mContent = objects[1]))
    }

    @Test
    fun regexExtractionWorksDirectlyAndViaAnalyzeRuleAllInOne() {
        val text = "<li><a href=\"/c/1\">第一章</a></li><li><a href=\"/c/2\">第二章</a></li>"
        val first = AnalyzeByRegex.getElement(text, arrayOf("""href="([^"]+)">([^<]+)"""))
        assertNotNull(first)
        assertEquals("/c/1", first!![1])
        assertEquals("第一章", first[2])

        val all = AnalyzeByRegex.getElements(text, arrayOf("""<li>(.*?)</li>""", """href="([^"]+)">([^<]+)"""))
        assertEquals(2, all.size)
        assertEquals("/c/2", all[1][1])
        assertEquals("第二章", all[1][2])

        val rule = AnalyzeRule().setContent(text)
        val matched = rule.getElements(""":href="([^"]+)">([^<]+)""")
        assertEquals(2, matched.size)
    }

    @Test
    fun chainedJsRhinoAndHutoolCryptoApisWork() {
        val source = object : RuleSource {
            override fun getKey(): String = "https://rhino-test.example.test"
            override fun getTag(): String = "Rhino 测试源"
            override val jsLib: String = "function wrapTag(v) { return '[' + v + ']'; }"
        }
        val rule = AnalyzeRule(source = source).setContent(sampleHtml)

        // CSS -> @js: chain using shared jsLib scope.
        val chained = rule.getString("h1.book-title@text@js:wrapTag(String(result).replace('（修订版）',''))")
        assertEquals("[故乡]", chained)

        // <js>...</js> block + Hutool MD5 (RFC 1321 test vector).
        val md5 = rule.getString("<js>java.md5Encode('hello')</js>")
        assertEquals("5d41402abc4b2a76b9719d911017c592", md5)
        assertEquals("5d41402abc4b2a76b9719d911017c592".substring(8, 24), rule.getString("@js:java.md5Encode16('hello')"))

        // Hutool tolerant Base64 encode/decode (handles missing padding and whitespace).
        val encoded = rule.getString("@js:java.base64Encode('MixRead 书源')")
        assertEquals("MixRead 书源", rule.getString("@js:java.base64Decode('$encoded')"))
        val unpadded = encoded.trimEnd('=')
        assertEquals("MixRead 书源", rule.getString("@js:java.base64Decode(' $unpadded\\n')"))

        // Direct Hutool class access via Rhino shutter (allowed codec package).
        val hutoolDirect = rule.getString("@js:Packages.cn.hutool.core.codec.Base64.decodeStr('$encoded', 'UTF-8')")
        assertEquals("MixRead 书源", hutoolDirect)

        // AES/CBC/PKCS5Padding round-trip via both helper API and createSymmetricCrypto.
        val aesScript = """
            var key = "0123456789abcdef";
            var iv = "fedcba9876543210";
            var cipher = java.aesEncodeToBase64String("天域正文123", key, "AES/CBC/PKCS5Padding", iv);
            var plain1 = java.aesDecodeToString(cipher, key, "AES/CBC/PKCS5Padding", iv);
            var plain2 = java.createSymmetricCrypto("AES/CBC/PKCS5Padding", key, iv).decryptStr(cipher);
            plain1 + "|" + plain2;
        """.trimIndent()
        assertEquals("天域正文123|天域正文123", rule.getString("@js:$aesScript"))
    }

    @Test
    fun mustacheTemplateVariablesAndPutGetWork() {
        val book = object : RuleBook {
            override val name: String = "面壁者，但元婴期"
            override val author: String = "合成作者"
            override val bookUrl: String = "https://example.test/book/1"
            override val variableMap: HashMap<String, String> = hashMapOf()
            override fun putBigVariable(key: String, value: String?) {
                if (value == null) variableMap.remove(key) else variableMap[key] = value
            }
            override fun getBigVariable(key: String): String? = null
        }
        val chapter = object : RuleChapter {
            override val title: String = "第一章 测试"
            override val url: String = "https://example.test/book/1/1"
            override val index: Int = 0
            override val variableMap: HashMap<String, String> = hashMapOf()
            override fun putBigVariable(key: String, value: String?) {
                if (value == null) variableMap.remove(key) else variableMap[key] = value
            }
            override fun getBigVariable(key: String): String? = null
        }

        val rule = AnalyzeRule(ruleData = book)
            .setChapter(chapter)
            .setContent(sampleJson)

        assertEquals("作者:鲁迅", rule.getString("作者:{{$.meta.author}}"))
        assertEquals("hash=900150983cd24fb0d6963f7d28e17f72", rule.getString("hash={{java.md5Encode('abc')}}"))
        assertEquals("sum=3", rule.getString("sum={{1 + 2}}"))

        // @put saves a sub-rule value, @get reads it back alongside built-in bookName / title.
        assertEquals(
            "面壁者，但元婴期|第一章 测试|鲁迅",
            rule.getString("""@put:{"writer":"$.meta.author"}@get:{bookName}|@get:{title}|@get:{writer}"""),
        )
    }

    @Test
    fun rhinoRuntimeIsThreadSafeAcrossConcurrentEvaluations() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..32).map { i ->
                Callable {
                    val out = RhinoRuntime.eval(
                        js = "java.md5Encode('k-' + idx) + ':' + (idx * idx)",
                        configure = { b ->
                            b["java"] = AnalyzeRule()
                            b["idx"] = i
                        },
                    )
                    i to out.toString()
                }
            }
            val results = pool.invokeAll(tasks).map { it.get(15, TimeUnit.SECONDS) }
            assertEquals(32, results.size)
            for ((i, value) in results) {
                val expected = "${SourceCrypto.md5Encode("k-$i")}:${i * i}"
                assertEquals(expected, value)
            }
        } finally {
            pool.shutdownNow()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
