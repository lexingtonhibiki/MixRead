package io.mixread.app.data.db

import io.mixread.source.model.BookSourceJsonCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSourceEntityCodecTest {

    @Test
    fun roundTripAll33FieldsWithoutDoubleEscaping() {
        val raw = """
            [
              {
                "bookSourceUrl": "https://example.com",
                "bookSourceName": "示例书源",
                "bookSourceGroup": "精品,玄幻",
                "bookSourceType": 0,
                "bookUrlPattern": "https://example\\.com/book/\\d+",
                "customOrder": 12,
                "enabled": 1,
                "enabledExplore": 0,
                "jsLib": "function hi(){ return \"a\\nb\"; }",
                "enabledCookieJar": null,
                "concurrentRate": "2/1000",
                "header": "{\"User-Agent\":\"MixRead\"}",
                "loginUrl": "https://example.com/login",
                "loginUi": "[{\"name\":\"user\",\"type\":\"text\"}]",
                "loginCheckJs": "result.includes('ok')",
                "coverDecodeJs": "result",
                "bookSourceComment": "多行\n注释",
                "variableComment": "var comment",
                "lastUpdateTime": 1735459200000,
                "respondTime": 420,
                "weight": 99,
                "exploreUrl": "玄幻::/xuanhuan",
                "exploreScreen": "filter",
                "ruleExplore": {"bookList": ".item", "name": "a@text"},
                "searchUrl": "/search?q={{key}}",
                "ruleSearch": {"bookList": ".res", "name": "h3@text", "bookUrl": "a@href"},
                "ruleBookInfo": {"name": "h1@text", "author": ".author@text"},
                "ruleToc": {"chapterList": ".toc a", "chapterName": "text", "chapterUrl": "href"},
                "ruleContent": {"content": "#content@html", "replaceRegex": "##广告##"},
                "ruleReview": "null",
                "eventListener": 1,
                "customButton": 0,
                "homepageModules": "[{\"title\":\"raw\"}]"
              }
            ]
        """.trimIndent()

        val decoded = BookSourceEntityCodec.decodeArray(raw)
        assertTrue(decoded.errors.isEmpty())
        assertEquals(1, decoded.sources.size)

        val entity = decoded.sources.single()
        assertEquals("https://example.com", entity.bookSourceUrl)
        assertEquals("示例书源", entity.bookSourceName)
        assertTrue(entity.enabled)
        assertFalse(entity.enabledExplore)
        assertNull(entity.enabledCookieJar)
        assertTrue(entity.eventListener)
        assertFalse(entity.customButton)
        assertNull(entity.ruleReview)
        assertEquals("[{\"title\":\"raw\"}]", entity.homepageModules)
        assertEquals(420L, entity.respondTime)
        assertEquals(99, entity.weight)
        assertEquals("function hi(){ return \"a\\nb\"; }", entity.jsLib)

        // Encode back and verify embedded rules are JSON objects, not escaped strings.
        val encoded = BookSourceEntityCodec.encodeArray(listOf(entity))
        val array = Json.parseToJsonElement(encoded) as JsonArray
        val obj = array.single() as JsonObject
        assertEquals(33, obj.size)
        assertTrue(obj["ruleSearch"] is JsonObject)
        assertTrue(obj["ruleContent"] is JsonObject)
        assertTrue(obj["ruleReview"] is JsonNull)
        assertTrue(obj["enabledCookieJar"] is JsonNull)
        assertEquals("[{\"title\":\"raw\"}]", obj["homepageModules"]!!.jsonPrimitive.content)

        // Re-decode preserves exact entity equality.
        val reparsed = BookSourceEntityCodec.decodeArray(encoded)
        assertTrue(reparsed.errors.isEmpty())
        assertEquals(entity, reparsed.sources.single())

        // Verify lossless BookSourceEntity <-> core-source BookSource mapper.
        val model = entity.toModel()
        assertNull(model.enabledCookieJar)
        assertEquals("[{\"title\":\"raw\"}]", model.homepageModules)
        assertEquals(".res", model.ruleSearch?.bookList)
        val backToEntity = model.toEntity()
        // BookSourceJsonCodec encodes explicit nulls for optional rule fields, so verify exact
        // equality on all non-rule columns and semantic round-trip equality on rule objects.
        assertEquals(
            entity.copy(
                ruleExplore = null,
                ruleSearch = null,
                ruleBookInfo = null,
                ruleToc = null,
                ruleContent = null,
            ),
            backToEntity.copy(
                ruleExplore = null,
                ruleSearch = null,
                ruleBookInfo = null,
                ruleToc = null,
                ruleContent = null,
            ),
        )
        assertEquals(model, backToEntity.toModel())
        assertNotNull(BookSourceJsonCodec.decodeSearchRule(backToEntity.ruleSearch))
        assertEquals(".item", BookSourceJsonCodec.decodeExploreRule(backToEntity.ruleExplore)?.bookList)
        assertEquals("h1@text", BookSourceJsonCodec.decodeBookInfoRule(backToEntity.ruleBookInfo)?.name)
        assertEquals(".toc a", BookSourceJsonCodec.decodeTocRule(backToEntity.ruleToc)?.chapterList)
        assertEquals("#content@html", BookSourceJsonCodec.decodeContentRule(backToEntity.ruleContent)?.content)
    }

    @Test
    fun reportsMalformedEntriesExplicitlyWithoutDroppingValidOnes() {
        val raw = """
            [
              {"bookSourceUrl": "", "bookSourceName": "MissingUrl"},
              "not-an-object",
              {"bookSourceUrl": "https://ok.test", "bookSourceName": "Valid", "enabled": true}
            ]
        """.trimIndent()

        val result = BookSourceEntityCodec.decodeArray(raw)
        assertEquals(1, result.sources.size)
        assertEquals("https://ok.test", result.sources.single().bookSourceUrl)
        assertEquals(2, result.errors.size)
        assertEquals(1, result.errors[0].index)
        assertEquals(2, result.errors[1].index)
    }

    @Test
    fun handlesUtf8BomAndStringifiedRules() {
        val raw = "\uFEFF" + """
            [
              {
                "bookSourceUrl": "https://bom.test",
                "bookSourceName": "BOM源",
                "ruleSearch": "{\"bookList\":\".b\"}",
                "enabledCookieJar": 0
              }
            ]
        """.trimIndent()
        val result = BookSourceEntityCodec.decodeArray(raw)
        assertTrue(result.errors.isEmpty())
        val entity = result.sources.single()
        assertEquals(false, entity.enabledCookieJar)
        assertEquals("""{"bookList":".b"}""", entity.ruleSearch)
    }
}
