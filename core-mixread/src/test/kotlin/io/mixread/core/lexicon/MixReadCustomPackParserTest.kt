package io.mixread.core.lexicon

import io.mixread.core.engine.MixReadRegexSafety
import io.mixread.core.model.VocabTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class MixReadCustomPackParserTest {

    @Test
    fun parsesJapaneseStarterTemplateWithReadingsAndRules() {
        val raw = MixReadCustomPackParser.japaneseTemplateJson().toByteArray(Charsets.UTF_8)
        val preview = MixReadCustomPackParser.parse(raw, fileNameHint = "ja-starter.json")

        assertEquals(CustomImportFormat.JSON_V2, preview.detectedFormat)
        assertTrue(preview.errors.isEmpty())
        assertEquals("zh", preview.pack.sourceLanguage)
        assertEquals("ja", preview.pack.targetLanguage)
        assertEquals("custom-ja-starter", preview.pack.id)
        assertEquals(15, preview.entryCount)
        assertEquals(2, preview.ruleCount)
        val moonlight = preview.pack.entries.first { it.source == "月光" }
        assertEquals("月明かり", moonlight.target)
        assertEquals("つきあかり", moonlight.reading)
        assertEquals(VocabTier.G1_FOUNDATION, moonlight.tier)
        val regexRule = preview.pack.rules.first { it.isRegex }
        assertEquals("抬头看了?", regexRule.source)
        assertEquals("見上げた", regexRule.target)
    }

    @Test
    fun jsonV1EnforcesStrictZhToEnAndRejectsRegex() {
        val validV1 = """
            {
              "schemaVersion": 1,
              "id": "my-v1-en",
              "version": 1,
              "sourceLanguage": "zh",
              "targetLanguage": "en",
              "domain": "general",
              "entries": [
                { "id": "lantern", "source": "提灯", "target": "lantern", "level": 1 }
              ]
            }
        """.trimIndent()
        val ok = MixReadCustomPackParser.parseText(validV1, fileNameHint = "v1.json")
        assertTrue(ok.errors.isEmpty())
        assertEquals(1, ok.entryCount)

        val badLangV1 = validV1.replace("\"en\"", "\"ja\"")
        val rejectedLang = MixReadCustomPackParser.parseText(badLangV1, fileNameHint = "v1-ja.json")
        assertFalse(rejectedLang.hasValidItems)
        assertTrue(rejectedLang.errors.any { it.line == 1 && "zh→en" in it.reason })

        val badRegexV1 = """
            {
              "schemaVersion": 1,
              "id": "my-v1-rx",
              "sourceLanguage": "zh",
              "targetLanguage": "en",
              "entries": [
                { "id": "r1", "source": "抬头看了?", "target": "looked up", "isRegex": true }
              ]
            }
        """.trimIndent()
        val rejectedRegex = MixReadCustomPackParser.parseText(badRegexV1, fileNameHint = "v1-rx.json")
        assertFalse(rejectedRegex.hasValidItems)
        assertEquals(1, rejectedRegex.errors.size)
    }

    @Test
    fun parsesCsvWithBomQuotesHeaderTierAndPositional234Columns() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val csv4 = "月光,月明かり,つきあかり,\"月光，夜晚\"\r\n声音,声,こえ\r\n风,風\r\n\r\n# 注释行\r\n坏行缺少分隔符\r\n"
        val preview = MixReadCustomPackParser.parse(
            rawBytes = bom + csv4.toByteArray(Charsets.UTF_8),
            fileNameHint = "my-ja.csv",
            overridePackName = "测试日语包",
            overrideTargetLanguage = "ja",
        )
        assertEquals(CustomImportFormat.CSV, preview.detectedFormat)
        assertEquals(3, preview.entryCount)
        assertEquals(1, preview.errors.size)
        assertEquals(6, preview.errors.single().line)
        val first = preview.pack.entries.first { it.source == "月光" }
        assertEquals("つきあかり", first.reading)
        assertEquals("月光，夜晚", first.gloss)
        val second = preview.pack.entries.first { it.source == "声音" }
        assertEquals("こえ", second.gloss)
        val third = preview.pack.entries.first { it.source == "风" }
        assertEquals("風", third.target)

        val csvWithHeader = "source,target,reading,ipaUk,gloss,tier,priority,isRegex,enabled\n沉默,silence,/ˈsaɪləns/,/ˈsaɪləns/,沉默,4,180,false,true\n"
        val headed = MixReadCustomPackParser.parseText(csvWithHeader, fileNameHint = "headed.csv", overrideTargetLanguage = "en")
        assertEquals(1, headed.entryCount)
        assertTrue(headed.errors.isEmpty())
        val item = headed.pack.entries.single()
        assertEquals(4, item.tier)
        assertEquals(180, item.priority)
        assertEquals("/ˈsaɪləns/", item.ipaUk)
    }

    @Test
    fun parsesTsvAndPlainTextRulesWithCommentsAndReports1BasedLines() {
        val tsv = "中文\t替换词\t假名\t释义\n夜空\t夜空\tよぞら\t夜空\n"
        val tsvPreview = MixReadCustomPackParser.parseText(tsv, fileNameHint = "rules.tsv", overrideTargetLanguage = "ja")
        assertEquals(CustomImportFormat.TSV, tsvPreview.detectedFormat)
        assertEquals(1, tsvPreview.entryCount)
        assertTrue(tsvPreview.errors.isEmpty())

        val rules = """
            # 注释
            // 另一种注释
            月光=月明かり
            脚步声->足音
            声音→声
            影子	影
            无分隔符的错误行
            =空源词
            空目标=
        """.trimIndent()
        val txtPreview = MixReadCustomPackParser.parseText(rules, fileNameHint = "ja.txt", overrideTargetLanguage = "ja")
        assertEquals(CustomImportFormat.TEXT_RULES, txtPreview.detectedFormat)
        assertEquals(4, txtPreview.entryCount)
        assertEquals(3, txtPreview.errors.size)
        assertEquals(7, txtPreview.errors[0].line)
        assertEquals(8, txtPreview.errors[1].line)
        assertEquals(9, txtPreview.errors[2].line)
    }

    @Test
    fun deduplicatesKeepingLaterRejectsRedosAndGuardsReservedPackIds() {
        val json = """
            {
              "schemaVersion": 2,
              "id": "office-tech",
              "sourceLanguage": "zh",
              "targetLanguage": "ja",
              "displayName": "冲突测试",
              "entries": [
                { "id": "a1", "source": "月光", "target": "月明かり" },
                { "id": "a2", "source": "月光", "target": "ムーンライト" }
              ],
              "rules": [
                { "id": "r1", "source": "(a+)+", "target": "x", "isRegex": true },
                { "id": "r2", "source": "(foo|bar)\\1", "target": "y", "isRegex": true },
                { "id": "r3", "source": "(?=abc)def", "target": "z", "isRegex": true },
                { "id": "r4", "source": "抬头看了?", "target": "見上げた", "isRegex": true }
              ]
            }
        """.trimIndent()
        val preview = MixReadCustomPackParser.parseText(
            json,
            existingBuiltInSources = setOf("月光"),
            existingCustomPackIds = setOf("existing-pack"),
        )
        assertFalse(preview.pack.id in MixReadCustomPackParser.RESERVED_PACK_IDS)
        assertEquals(1, preview.entryCount)
        assertEquals("a2", preview.pack.entries.single().id)
        assertEquals("ムーンライト", preview.pack.entries.single().target)
        assertEquals(1, preview.ruleCount)
        assertEquals("r4", preview.pack.rules.single().id)
        assertEquals(3, preview.errors.size)
        assertTrue(preview.duplicates.any { it.kind == ImportDuplicateKind.IN_PACK })
        assertTrue(preview.duplicates.any { it.kind == ImportDuplicateKind.OVERRIDES_BUILTIN })
    }

    @Test
    fun handlesGzipBomEdgeCasesAndInvalidUtf8() {
        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(MixReadCustomPackParser.japaneseTemplateJson().toByteArray(Charsets.UTF_8)) }
        val preview = MixReadCustomPackParser.parse(gzOut.toByteArray(), fileNameHint = "ja.json.gz")
        assertTrue(preview.errors.isEmpty())
        assertEquals(15, preview.entryCount)
        assertEquals(2, preview.ruleCount)

        // Short byte arrays (<3) must never throw or strip valid content.
        assertEquals(0, MixReadGzipUtils.stripUtf8Bom(byteArrayOf()).size)
        assertEquals(2, MixReadGzipUtils.stripUtf8Bom(byteArrayOf(0xEF.toByte(), 0xBB.toByte())).size)
        assertEquals("", MixReadGzipUtils.decodeUtf8Strict(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())))

        val badUtf8 = MixReadCustomPackParser.parse(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xFD.toByte()))
        assertFalse(badUtf8.hasValidItems)
        assertNotNull(badUtf8.errors.firstOrNull())

        val hugePayload = ByteArray(1024 * 64) { 'a'.code.toByte() }
        val hugeGz = ByteArrayOutputStream().also { baos ->
            GZIPOutputStream(baos).use { it.write(hugePayload) }
        }.toByteArray()
        assertNotNull(
            runCatching {
                MixReadGzipUtils.decompressBounded(hugeGz, maxCompressedBytes = 1024 * 1024, maxDecompressedBytes = 1024)
            }.exceptionOrNull(),
        )
        assertNotNull(
            runCatching {
                MixReadGzipUtils.decompressBounded(hugeGz, maxCompressedBytes = 16, maxDecompressedBytes = 2 * 1024 * 1024)
            }.exceptionOrNull(),
        )
        assertNull(MixReadRegexSafety.validate("轻轻地?走"))
        assertEquals(30, MixReadCustomPackParser.MAX_CUSTOM_PACKS)
    }

    @Test
    fun localeMapperRoutesOnlyEnglishAccents() {
        assertEquals("en-US", MixReadLocaleMapper.normalizeEnglishAccent(null))
        assertEquals("en-US", MixReadLocaleMapper.normalizeEnglishAccent("fr"))
        assertEquals("en-GB", MixReadLocaleMapper.normalizeEnglishAccent("en-gb"))
        assertEquals("en-GB", MixReadLocaleMapper.normalizeEnglishAccent("en_GB"))
        assertEquals("en-GB", MixReadLocaleMapper.normalizeEnglishAccent("UK"))
        assertEquals("en-GB", MixReadLocaleMapper.normalizeEnglishAccent("en-uk"))

        assertEquals("en-US", MixReadLocaleMapper.toTtsLocale("en", "en-US"))
        assertEquals("en-GB", MixReadLocaleMapper.toTtsLocale("en", "en-GB"))
        assertEquals("en-GB", MixReadLocaleMapper.toTtsLocale("en-US", "en-GB"))
        assertEquals("ja-JP", MixReadLocaleMapper.toTtsLocale("ja", "en-GB"))
        assertEquals("ko-KR", MixReadLocaleMapper.toTtsLocale("ko", "en-GB"))
        assertEquals("fr-FR", MixReadLocaleMapper.toTtsLocale("fr", "en-GB"))
        assertEquals("de-DE", MixReadLocaleMapper.toTtsLocale("de", "en-GB"))
        assertEquals("es-ES", MixReadLocaleMapper.toTtsLocale("es", "en-GB"))
        assertEquals("ja-JP", MixReadLocaleMapper.toTtsLocale("ja-JP", "en-GB"))
    }
}
