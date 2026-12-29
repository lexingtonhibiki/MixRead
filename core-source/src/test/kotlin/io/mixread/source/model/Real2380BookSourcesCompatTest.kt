package io.mixread.source.model

import io.mixread.source.rule.AnalyzeRule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Optional full regression against the user's external 2,380-source backup file.
 *
 * The JSON file is NEVER committed to the repository. CI skips cleanly via [assumeTrue]
 * when the external file is absent. Override location with `MIXREAD_REAL_SOURCES_PATH`.
 */
class Real2380BookSourcesCompatTest {

    private fun locateExternalFixture(): File {
        val envPath = System.getenv("MIXREAD_REAL_SOURCES_PATH")?.trim().orEmpty()
        if (envPath.isNotEmpty()) return File(envPath)
        val localCandidates = listOf(
            File("local-fixtures/bookSource_rmx3700_r9.json"),
            File("../local-fixtures/bookSource_rmx3700_r9.json"),
        )
        return localCandidates.firstOrNull { it.isFile } ?: File(DEFAULT_EXTERNAL_PATH)
    }

    @Test
    fun all2380RealBookSourcesParseAndRoundTripWithZeroErrors() {
        val file = locateExternalFixture()
        assumeTrue("跳过真实 2,380 书源回归：外部备份文件不存在 (${file.absolutePath})", file.isFile)

        val raw = file.readText(Charsets.UTF_8)
        val report = BookSourceJsonCodec.decodeList(raw)

        assertEquals("预期 2,380 条真实书源", 2380, report.totalCount)
        assertEquals(
            "存在解析失败书源: ${report.errors.take(5)}",
            0,
            report.errorCount,
        )
        assertEquals(2380, report.importedCount)
        assertTrue(report.errors.isEmpty())

        // Verify 天域小说网⑦ is intact with all expected rule sections.
        val tianyu7 = report.sources.firstOrNull {
            it.bookSourceName == "天域小说网⑦" && it.bookSourceUrl == "https://www.zmccx.com"
        }
        assertNotNull("未找到 天域小说网⑦ (https://www.zmccx.com)", tianyu7)
        tianyu7!!
        assertTrue("天域小说网⑦ searchUrl 缺失", !tianyu7.searchUrl.isNullOrBlank())
        assertNotNull("天域小说网⑦ ruleExplore 缺失", tianyu7.ruleExplore)
        assertFalse("天域小说网⑦ ruleExplore.bookList 缺失", tianyu7.ruleExplore?.bookList.isNullOrBlank())
        assertNotNull("天域小说网⑦ ruleSearch 缺失", tianyu7.ruleSearch)
        assertFalse("天域小说网⑦ ruleSearch.bookList 缺失", tianyu7.ruleSearch?.bookList.isNullOrBlank())
        assertFalse("天域小说网⑦ ruleSearch.name 缺失", tianyu7.ruleSearch?.name.isNullOrBlank())
        assertFalse("天域小说网⑦ ruleSearch.bookUrl 缺失", tianyu7.ruleSearch?.bookUrl.isNullOrBlank())
        assertNotNull("天域小说网⑦ ruleBookInfo 缺失", tianyu7.ruleBookInfo)
        assertNotNull("天域小说网⑦ ruleToc 缺失", tianyu7.ruleToc)
        assertFalse("天域小说网⑦ ruleToc.chapterList 缺失", tianyu7.ruleToc?.chapterList.isNullOrBlank())
        assertFalse("天域小说网⑦ ruleToc.chapterName 缺失", tianyu7.ruleToc?.chapterName.isNullOrBlank())
        assertFalse("天域小说网⑦ ruleToc.chapterUrl 缺失", tianyu7.ruleToc?.chapterUrl.isNullOrBlank())
        assertNotNull("天域小说网⑦ ruleContent 缺失", tianyu7.ruleContent)
        assertFalse("天域小说网⑦ ruleContent.content 缺失", tianyu7.ruleContent?.content.isNullOrBlank())
        assertNull("ruleReview 应归一化为 null", tianyu7.ruleReview)

        // Verify all 2,380 sources encode with exact 33 keys, no double escaping, and round-trip cleanly.
        val reEncoded = BookSourceJsonCodec.encodeList(report.sources)
        val encodedArray = Json.parseToJsonElement(reEncoded).jsonArray
        assertEquals(2380, encodedArray.size)

        val expectedKeys = BookSource.COLUMN_NAMES_33.toSet()
        val ruleKeys = listOf("ruleExplore", "ruleSearch", "ruleBookInfo", "ruleToc", "ruleContent")
        for (i in 0 until encodedArray.size) {
            val obj = encodedArray[i].jsonObject
            assertEquals("第 $i 条字段集合不等于 33 列", expectedKeys, obj.keys)
            assertEquals("第 $i 条 ruleReview 必须为 JSON null", JsonNull, obj["ruleReview"])
            val hm = obj["homepageModules"]
            assertTrue(
                "第 $i 条 homepageModules 必须为 null 或原始字符串",
                hm == JsonNull || (hm is JsonPrimitive && hm.isString),
            )
            for (rk in ruleKeys) {
                val rv = obj[rk]
                assertTrue(
                    "第 $i 条 $rk 必须为 JsonObject 或 JsonNull（严禁双重转义为字符串）",
                    rv == JsonNull || rv is JsonObject,
                )
            }
        }

        val secondReport = BookSourceJsonCodec.decodeList(reEncoded)
        assertEquals(2380, secondReport.importedCount)
        assertEquals(0, secondReport.errorCount)
        for (i in report.sources.indices) {
            assertTrue(
                "第 $i 条 (${report.sources[i].bookSourceName}) 二次往返不一致",
                report.sources[i].contentEquals(secondReport.sources[i]),
            )
        }

        // Lightweight non-network structural rule-split check across all 2,380 sources.
        // Use a fresh AnalyzeRule per call because `isRegex` is stateful when `allInOne` sees leading ':'.
        for (src in report.sources) {
            src.ruleSearch?.bookList?.takeIf { it.isNotEmpty() }?.let { AnalyzeRule().splitSourceRule(it, allInOne = true) }
            src.ruleToc?.chapterList?.takeIf { it.isNotEmpty() }?.let { AnalyzeRule().splitSourceRule(it, allInOne = true) }
            src.ruleContent?.content?.takeIf { it.isNotEmpty() }?.let { AnalyzeRule().splitSourceRule(it) }
        }
    }

    companion object {
        private const val DEFAULT_EXTERNAL_PATH =
            """E:\DevTools\MixReadArtifacts\rmx3700-r9-backup\export\bookSource_rmx3700_r9.json"""
    }
}
