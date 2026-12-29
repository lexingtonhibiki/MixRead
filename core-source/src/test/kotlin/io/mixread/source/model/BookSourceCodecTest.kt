package io.mixread.source.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies full 33-field [BookSource] JSON codec compatibility without Gson:
 * - exact 33 column keys (board #88)
 * - tolerant boolean/integer coercion (including `enabledCookieJar=null` and legacy `isPrivate=0`)
 * - `ruleReview` always normalized to JSON `null`
 * - `homepageModules` preserved as raw `String?` verbatim (never unwrapped)
 * - JS embedded quotes/backslashes/newlines round-trip without double escaping
 * - explicit [BookSourceImportReport] error counts
 */
class BookSourceCodecTest {

    @Test
    fun columnNamesContainExact33ColumnsAndMatchEncodedKeys() {
        assertEquals(33, BookSource.COLUMN_NAMES_33.size)
        assertEquals(33, BookSource.COLUMN_NAMES_33.toSet().size)

        val source = buildFull33FieldSource()
        val encodedObj = BookSourceJsonCodec.toJsonObject(source)
        assertEquals(BookSource.COLUMN_NAMES_33.toSet(), encodedObj.keys)
    }

    @Test
    fun full33FieldRoundTripPreservesAllValuesAndAvoidsDoubleEscaping() {
        val original = buildFull33FieldSource()

        val encoded = BookSourceJsonCodec.encodeSingle(original)
        val parsedRoot = Json.parseToJsonElement(encoded).jsonObject

        // Verify exact 33 keys, ruleReview strictly JSON null, homepageModules raw string.
        assertEquals(BookSource.COLUMN_NAMES_33.toSet(), parsedRoot.keys)
        assertEquals(JsonNull, parsedRoot["ruleReview"])
        assertEquals(JsonNull, parsedRoot["enabledCookieJar"])

        val homepageRaw = parsedRoot["homepageModules"]
        assertTrue("homepageModules must remain a JSON string primitive", homepageRaw is JsonPrimitive && homepageRaw.isString)
        assertEquals(original.homepageModules, homepageRaw!!.jsonPrimitive.content)

        // All 5 embedded rule columns must be JSON objects, never double-escaped strings.
        for (ruleKey in listOf("ruleExplore", "ruleSearch", "ruleBookInfo", "ruleToc", "ruleContent")) {
            assertTrue("$ruleKey must encode as JsonObject, got ${parsedRoot[ruleKey]}", parsedRoot[ruleKey] is JsonObject)
        }

        // Round-trip back to BookSource.
        val decoded = BookSourceJsonCodec.decodeSingle(encoded).getOrThrow()
        assertTrue("Decoded source must contentEqual original", original.contentEquals(decoded))
        assertEquals(original.lastUpdateTime, decoded.lastUpdateTime)
        assertEquals(original.respondTime, decoded.respondTime)
        assertEquals(original.weight, decoded.weight)
        assertNull(decoded.enabledCookieJar)
        assertNull(decoded.ruleReview)
        assertEquals(original.homepageModules, decoded.homepageModules)
        assertEquals(original.jsLib, decoded.jsLib)
        assertEquals(original.loginCheckJs, decoded.loginCheckJs)
        assertEquals(original.coverDecodeJs, decoded.coverDecodeJs)
        assertEquals(original.searchUrl, decoded.searchUrl)
        assertEquals(original.ruleContent?.content, decoded.ruleContent?.content)

        // Re-encoding must be idempotent (no double-escaping drift on second cycle).
        val encodedAgain = BookSourceJsonCodec.encodeSingle(decoded)
        assertEquals(parsedRoot, Json.parseToJsonElement(encodedAgain).jsonObject)
    }

    @Test
    fun jsEmbeddedQuotesBackslashesAndNewlinesRoundTripVerbatim() {
        val trickyJs = """
            function sign(url, token) {
                var re = /chapter-(\d+)\.html\?k="a\nb"/g;
                var msg = "line1\nline2\t\"quoted\" 'single' \\slash\\";
                return java.md5Encode(url + "|" + token + "|" + msg.replace(re, "$1"));
            }
        """.trimIndent()

        val source = BookSource(
            bookSourceUrl = "https://js-escape.example.test",
            bookSourceName = "JS 转义测试源",
            jsLib = trickyJs,
            loginCheckJs = "if (result.indexOf(\"未登录\\n请重试\") >= 0) {\n  \"needLogin\";\n}",
            coverDecodeJs = "var key = \"0123456789abcdef\";\njava.aesDecodeToString(result, key, \"AES/CBC/PKCS5Padding\", key);",
            searchUrl = """https://js-escape.example.test/s?q={{key}}&t={{java.md5Encode("a\"b\nc")}}""",
            enabledCookieJar = false,
            ruleContent = ContentRule(
                content = "#content@html\n@js:\nvar out = result.replace(/\\s+\"广告\"/g, \"\");\nout;"
            ),
        )

        val once = BookSourceJsonCodec.encodeSingle(source)
        val decoded1 = BookSourceJsonCodec.decodeSingle(once).getOrThrow()
        val twice = BookSourceJsonCodec.encodeSingle(decoded1)
        val decoded2 = BookSourceJsonCodec.decodeSingle(twice).getOrThrow()

        assertEquals(trickyJs, decoded1.jsLib)
        assertEquals(trickyJs, decoded2.jsLib)
        assertEquals(source.loginCheckJs, decoded1.loginCheckJs)
        assertEquals(source.coverDecodeJs, decoded1.coverDecodeJs)
        assertEquals(source.searchUrl, decoded1.searchUrl)
        assertEquals(source.ruleContent?.content, decoded1.ruleContent?.content)
        // Ensure raw JSON contains single-level escaped newline, not double-escaped \\n inside decoded content.
        assertFalse("Decoded JS must not gain extra backslashes", decoded2.jsLib!!.contains("""\\nline2"""))
    }

    @Test
    fun tolerantBooleanIntegerAndLegacyFieldCoercion() {
        val raw = """
            [
              {
                "bookSourceUrl": "https://coerce-1.example.test",
                "bookSourceName": "容错源一",
                "bookSourceType": "2",
                "customOrder": "42",
                "enabled": 1,
                "enabledExplore": 0,
                "enabledCookieJar": null,
                "eventListener": "1",
                "customButton": "0",
                "isPrivate": 0,
                "lastUpdateTime": "1700000000123",
                "respondTime": 1234.0,
                "weight": "9",
                "ruleReview": { "reviewUrl": "https://ignored.example.test" },
                "ruleBookInfo": { "name": "h1@text", "canReName": false },
                "homepageModules": "[{\"id\":\"hot\",\"title\":\"热门\"}]"
              },
              {
                "bookSourceUrl": "https://coerce-2.example.test",
                "bookSourceName": "容错源二",
                "enabled": "false",
                "enabledExplore": "true",
                "enabledCookieJar": 0,
                "ruleReview": "null"
              },
              {
                "bookSourceUrl": "https://coerce-3.example.test",
                "bookSourceName": "容错源三",
                "enabledCookieJar": 1,
                "ruleSearch": "{\"bookList\":\".list\",\"name\":\"a@text\"}"
              },
              {
                "bookSourceUrl": "https://coerce-4.example.test",
                "bookSourceName": "容错源四",
                "enabledCookieJar": "true"
              }
            ]
        """.trimIndent()

        val report = BookSourceJsonCodec.decodeList("\uFEFF$raw")
        assertEquals(4, report.totalCount)
        assertEquals(4, report.importedCount)
        assertEquals(0, report.errorCount)
        assertTrue("Stringified ruleSearch should emit a warning", report.warnings.any { it.contains("ruleSearch") })

        val s1 = report.sources[0]
        assertEquals(2, s1.bookSourceType)
        assertEquals(42, s1.customOrder)
        assertTrue(s1.enabled)
        assertFalse(s1.enabledExplore)
        assertNull(s1.enabledCookieJar)
        assertTrue(s1.eventListener)
        assertFalse(s1.customButton)
        assertEquals(1700000000123L, s1.lastUpdateTime)
        assertEquals(1234L, s1.respondTime)
        assertEquals(9, s1.weight)
        assertNull(s1.ruleReview)
        assertEquals("false", s1.ruleBookInfo?.canReName)
        assertEquals("""[{"id":"hot","title":"热门"}]""", s1.homepageModules)

        val s2 = report.sources[1]
        assertFalse(s2.enabled)
        assertTrue(s2.enabledExplore)
        assertEquals(false, s2.enabledCookieJar)
        assertNull(s2.ruleReview)

        val s3 = report.sources[2]
        assertEquals(true, s3.enabledCookieJar)
        assertEquals(".list", s3.ruleSearch?.bookList)
        assertEquals("a@text", s3.ruleSearch?.name)

        // When enabledCookieJar is omitted, default is true.
        val s4 = report.sources[3]
        assertEquals(true, s4.enabledCookieJar)

        // Re-encoding s3 must emit ruleSearch as a JSON object, not a string.
        val listEncoded = BookSourceJsonCodec.encodeList(report.sources)
        val arr = Json.parseToJsonElement(listEncoded).jsonArray
        assertEquals(4, arr.size)
        assertEquals(JsonNull, arr[0].jsonObject["enabledCookieJar"])
        assertEquals(JsonNull, arr[0].jsonObject["ruleReview"])
        assertTrue(arr[2].jsonObject["ruleSearch"] is JsonObject)
        assertTrue(arr[0].jsonObject["homepageModules"] is JsonPrimitive)
        assertFalse(arr[0].jsonObject["homepageModules"] is JsonArray)
    }

    @Test
    fun malformedEntriesReportExplicitCountsWithoutSilentDrop() {
        val mixed = """
            [
              { "bookSourceUrl": "https://ok.example.test", "bookSourceName": "正常源" },
              { "bookSourceUrl": "", "bookSourceName": "缺URL" },
              { "bookSourceUrl": "https://no-name.example.test" },
              "not-an-object",
              { "bookSourceUrl": "https://bad-jar.example.test", "bookSourceName": "坏CookieJar", "enabledCookieJar": "maybe" },
              { "bookSourceUrl": "https://bad-rule.example.test", "bookSourceName": "坏规则", "ruleSearch": 123 }
            ]
        """.trimIndent()

        val report = BookSourceJsonCodec.decodeList(mixed)
        assertEquals(6, report.totalCount)
        assertEquals(1, report.importedCount)
        assertEquals(5, report.errorCount)
        assertTrue(report.hasErrors)
        assertEquals("https://ok.example.test", report.sources.single().bookSourceUrl)

        val emptyReport = BookSourceJsonCodec.decodeList("   ")
        assertEquals(0, emptyReport.totalCount)
        assertEquals(1, emptyReport.errorCount)

        val syntaxReport = BookSourceJsonCodec.decodeList("[{broken json")
        assertEquals(0, syntaxReport.totalCount)
        assertEquals(1, syntaxReport.errorCount)
    }

    @Test
    fun roomColumnHelpersRoundTripAndHandleNullSentinels() {
        val search = SearchRule(checkKeyWord = "故乡", bookList = "div.row", name = "a@text", bookUrl = "a@href")
        val encodedSearch = BookSourceJsonCodec.encodeSearchRule(search)
        assertEquals(search, BookSourceJsonCodec.decodeSearchRule(encodedSearch))
        assertEquals("null", BookSourceJsonCodec.encodeSearchRule(null))
        assertNull(BookSourceJsonCodec.decodeSearchRule("null"))
        assertNull(BookSourceJsonCodec.decodeSearchRule("   "))
        assertNull(BookSourceJsonCodec.decodeExploreRule(null))

        val toc = TocRule(chapterList = "ul li a", chapterName = "text", chapterUrl = "href", nextTocUrl = "a.next@href")
        assertEquals(toc, BookSourceJsonCodec.decodeTocRule(BookSourceJsonCodec.encodeTocRule(toc)))

        val info = BookInfoRule(init = "div.book", name = "h1@text", author = ".author@text", intro = ".intro@html")
        assertEquals(info, BookSourceJsonCodec.decodeBookInfoRule(BookSourceJsonCodec.encodeBookInfoRule(info)))

        val content = ContentRule(content = "#content@html", replaceRegex = "##广告##", imageStyle = "FULL")
        assertEquals(content, BookSourceJsonCodec.decodeContentRule(BookSourceJsonCodec.encodeContentRule(content)))

        val explore = ExploreRule(bookList = ".card", name = ".title@text", bookUrl = "a@href")
        assertEquals(explore, BookSourceJsonCodec.decodeExploreRule(BookSourceJsonCodec.encodeExploreRule(explore)))
        assertNotNull(BookSourceJsonCodec.decodeSingle(BookSourceJsonCodec.encodeSingle(buildFull33FieldSource())).getOrNull())
    }

    private fun buildFull33FieldSource(): BookSource = BookSource(
        bookSourceUrl = "https://full33.example.test",
        bookSourceName = "全字段测试书源",
        bookSourceGroup = "小说,测试",
        bookSourceType = BookSource.TYPE_TEXT,
        bookUrlPattern = """https://full33\.example\.test/book/\d+/""",
        customOrder = 7,
        enabled = true,
        enabledExplore = true,
        jsLib = "function tag(s) { return \"[\"+s+\"]\\n\"; }",
        enabledCookieJar = null,
        concurrentRate = "2/1000",
        header = """{"User-Agent":"MixReadTest/2.0","Accept-Language":"zh-CN"}""",
        loginUrl = "https://full33.example.test/login",
        loginUi = """[{"name":"user","type":"text"}]""",
        loginCheckJs = "if (result.indexOf(\"login\") >= 0) { java.log(\"need login\"); }\nresult;",
        coverDecodeJs = "result",
        bookSourceComment = " synthetic 33-field fixture ",
        variableComment = "token=api token",
        lastUpdateTime = 1_767_000_000_000L,
        respondTime = 321L,
        weight = 15,
        exploreUrl = "排行榜::/rank/{{page}}.html",
        exploreScreen = "全部::",
        ruleExplore = ExploreRule(
            bookList = "div.explore-item",
            name = "h3@text",
            author = ".author@text",
            intro = ".intro@text",
            kind = ".kind@text",
            lastChapter = ".last@text",
            updateTime = ".time@text",
            bookUrl = "a@href",
            coverUrl = "img@src",
            wordCount = ".words@text",
        ),
        searchUrl = "/search?q={{key}}&p={{page}}",
        ruleSearch = SearchRule(
            checkKeyWord = "故乡",
            bookList = "div.search-item",
            name = "a.title@text",
            author = "span.author@text",
            intro = "p.desc@text",
            kind = "span.tag@text",
            lastChapter = "a.latest@text",
            updateTime = "span.date@text",
            bookUrl = "a.title@href",
            coverUrl = "img@data-src",
            wordCount = "span.wc@text",
        ),
        ruleBookInfo = BookInfoRule(
            init = "div.detail",
            name = "h1@text",
            author = ".author@text",
            intro = "#intro@html",
            kind = ".category@text",
            lastChapter = ".latest@text",
            updateTime = ".updated@text",
            coverUrl = ".cover img@src",
            tocUrl = "a.toc@href",
            wordCount = ".count@text",
            canReName = "true",
        ),
        ruleToc = TocRule(
            preUpdateJs = "java.log(\"toc\");",
            chapterList = "#list dd a",
            chapterName = "text",
            chapterUrl = "href",
            formatJs = "title.trim()",
            isVolume = "false",
            isVip = ".vip",
            updateTime = "span.t@text",
            nextTocUrl = "a.next@href",
        ),
        ruleContent = ContentRule(
            content = "#content@html##版权声明##\n@js:\nresult.replace(\"\\\"\", \"'\");",
            title = "h1@text",
            nextContentUrl = "a.next-page@href",
            replaceRegex = "##求收藏##",
            sourceRegex = "",
            imageStyle = "DEFAULT",
        ),
        ruleReview = ReviewRule(reviewUrl = "https://should-normalize-to-null.example.test"),
        eventListener = true,
        customButton = true,
        homepageModules = """[{"id":"featured","title":"精选","type":"grid"}]""",
    )
}
