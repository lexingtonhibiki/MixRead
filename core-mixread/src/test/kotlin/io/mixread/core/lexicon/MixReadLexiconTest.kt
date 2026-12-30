package io.mixread.core.lexicon

import io.mixread.core.model.MixReadPackIds
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.VocabTier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class MixReadLexiconTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun preservesAll267LegacyImmutableWordIdsExactly() {
        val curatedIds = CuratedWords.entries.map { it.id }
        assertEquals(153, curatedIds.size)
        assertEquals(153, curatedIds.toSet().size)

        val jsonIds = mutableListOf<String>()
        val json = Json { ignoreUnknownKeys = true }
        listOf("wordpacks.json", "novel-daily.json", "exam-practice.json").forEach { fileName ->
            val raw = requireNotNull(MixReadLexicon.javaClass.getResourceAsStream("/mixread/$fileName")) {
                "Missing legacy pack resource $fileName"
            }.use { it.readBytes().decodeToString() }
            json.parseToJsonElement(raw).jsonArray.forEach { packEl ->
                val packObj = packEl.jsonObject
                val packId = packObj.getValue("id").jsonPrimitive.content
                packObj.getValue("entries").jsonArray.forEach { entryEl ->
                    jsonIds += "$packId:${entryEl.jsonObject.getValue("id").jsonPrimitive.content}"
                }
            }
        }
        assertEquals(114, jsonIds.size)

        val allLegacyIds = (curatedIds + jsonIds).sorted()
        assertEquals(267, allLegacyIds.size)
        assertEquals(267, allLegacyIds.toSet().size)

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(allLegacyIds.joinToString("\n").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals("a663698de1b015104e9c4b205714cf74df7d908ea12469d9807455ddee6b3fd8", digest)

        val byId = MixReadLexicon.byId
        val missing = allLegacyIds.filterNot { it in byId }
        assertTrue("Missing legacy IDs: ${missing.take(10)}", missing.isEmpty())
    }

    @Test
    fun bundledGzipPacksMeetQualityAndBoundedSafetyInvariants() {
        val resources = MixReadLexicon.manifestResourceFiles()
        assertTrue("manifest.json must list bundled resources", resources.isNotEmpty())

        val json = Json { ignoreUnknownKeys = true }
        val seenIds = HashSet<String>(8_192)
        var gzFileCount = 0
        var totalDecodedEntries = 0

        for (entry in MixReadLexicon.curatedEntries) {
            assertTrue("Duplicate curated entry ID: ${entry.id}", seenIds.add(entry.id))
            assertTrue("Blank source for ${entry.id}", entry.source.isNotBlank())
            assertTrue("Blank target for ${entry.id}", entry.target.isNotBlank())
            assertTrue("Blank meaning for ${entry.id}", entry.meaning.isNotBlank())
            assertTrue("Blank pos for ${entry.id}", entry.pos.isNotBlank())
            assertTrue(
                "Invalid US IPA reading for ${entry.id}: '${entry.reading}'",
                entry.reading.isNotBlank() &&
                    entry.reading.startsWith("/") &&
                    entry.reading.endsWith("/") &&
                    entry.reading.length >= 3,
            )
            assertTrue(
                "Tier out of 1..6 for ${entry.id}: ${entry.tier}",
                entry.tier in VocabTier.MIN..VocabTier.MAX,
            )
        }

        for (fileName in resources) {
            val raw = requireNotNull(MixReadLexicon.javaClass.getResourceAsStream("/mixread/$fileName")) {
                "Missing manifest resource $fileName"
            }.use { it.readBytes() }
            assertTrue("Empty manifest resource $fileName", raw.isNotEmpty())

            val payload = if (fileName.endsWith(".gz", ignoreCase = true)) {
                gzFileCount++
                assertTrue("Gzip file $fileName too short for header", raw.size >= 10)
                assertEquals("Invalid gzip magic byte 0 in $fileName", 0x1F, raw[0].toInt() and 0xFF)
                assertEquals("Invalid gzip magic byte 1 in $fileName", 0x8B, raw[1].toInt() and 0xFF)
                assertTrue("MixReadGzipUtils.isGzip failed for $fileName", MixReadGzipUtils.isGzip(raw))
                // Zip-bomb safety via bounded decompression (no arbitrary KB cap on lexical data).
                MixReadGzipUtils.decompressBounded(raw)
            } else {
                raw
            }

            val packs = json.parseToJsonElement(payload.decodeToString()).jsonArray
            assertTrue("Resource $fileName must contain at least one pack", packs.isNotEmpty())
            packs.forEach { packEl ->
                val obj = packEl.jsonObject
                val count = (obj["entries"]?.jsonArray?.size ?: 0) + (obj["rules"]?.jsonArray?.size ?: 0)
                assertTrue("Pack in $fileName must have non-empty entries: $count", count > 0)
            }

            val decoded = MixReadLexicon.decode(payload, isExternal = false)
            assertTrue("Decoded entries empty for $fileName", decoded.contexts.isNotEmpty())
            for (entry in decoded.contexts.keys) {
                assertTrue("Duplicate entry ID across packs: ${entry.id} (in $fileName)", seenIds.add(entry.id))
                assertTrue("Blank source for ${entry.id}", entry.source.isNotBlank())
                assertTrue("Blank target for ${entry.id}", entry.target.isNotBlank())
                assertTrue("Blank meaning for ${entry.id}", entry.meaning.isNotBlank())
                assertTrue("Blank pos for ${entry.id}", entry.pos.isNotBlank())
                assertTrue(
                    "Invalid US IPA reading for ${entry.id}: '${entry.reading}'",
                    entry.reading.isNotBlank() &&
                        entry.reading.startsWith("/") &&
                        entry.reading.endsWith("/") &&
                        entry.reading.length >= 3,
                )
                assertTrue(
                    "Tier out of 1..6 for ${entry.id}: ${entry.tier}",
                    entry.tier in VocabTier.MIN..VocabTier.MAX,
                )
                totalDecodedEntries++
            }
        }

        assertTrue("Expected bundled .json.gz packs in manifest.json", gzFileCount > 0)
        assertEquals(
            "Total unique IDs must equal curated + decoded manifest entries",
            MixReadLexicon.curatedEntries.size + totalDecodedEntries,
            seenIds.size,
        )
    }

    @Test
    fun parsesSixStageTierAndFiltersBuiltInRulesWithoutHidingCustomPacks() {
        val v2WithTier = """
            [
              {
                "schemaVersion": 2,
                "id": "tier-sample",
                "version": 1,
                "sourceLanguage": "zh",
                "targetLanguage": "en",
                "domain": "general",
                "entries": [
                  { "id": "boy-word", "source": "男孩", "target": "boy", "level": 1, "tier": 1, "context": "word-boundary" },
                  { "id": "thesis-word", "source": "论点", "target": "thesis", "level": 3, "tier": 5, "ipaUk": "/ˈθiːsɪs/", "context": "word-boundary" }
                ]
              }
            ]
        """.trimIndent()
        val decoded = MixReadLexicon.decode(v2WithTier.toByteArray(Charsets.UTF_8), isExternal = false)
        assertEquals(1, decoded.rules.first { it.id == "tier-sample:boy-word" }.tier)
        val thesis = decoded.rules.first { it.id == "tier-sample:thesis-word" }
        assertEquals(5, thesis.tier)
        assertEquals("/ˈθiːsɪs/", thesis.ipaUk)

        val invalidTier = v2WithTier.replace("\"tier\": 5", "\"tier\": 7")
        assertThrows(IllegalArgumentException::class.java) {
            MixReadLexicon.decode(invalidTier.toByteArray(Charsets.UTF_8))
        }

        val allBuiltIn = MixReadLexicon.rulesForPacks(setOf(MixReadPackIds.CORE_NOVEL), vocabFloorTier = 1, vocabCeilingTier = 6)
        val cet4Up = MixReadLexicon.rulesForPacks(setOf(MixReadPackIds.CORE_NOVEL), vocabFloorTier = VocabTier.FLOOR_CET4_READY, vocabCeilingTier = 6)
        assertTrue(allBuiltIn.any { it.id == "dust" && it.tier == 1 })
        assertTrue(cet4Up.none { it.tier < VocabTier.FLOOR_CET4_READY })
        assertTrue(cet4Up.any { it.id == "threshold" && it.tier == 4 })
        assertTrue(cet4Up.all { it.origin == MixReadRuleOrigin.BUILTIN })
    }

    @Test
    fun decodeRejectsSchemaV1NonEnglishAndDuplicatePackIds() {
        val pack = """{"schemaVersion":1,"id":"sample","version":1,
            "sourceLanguage":"zh","targetLanguage":"en","domain":"general","entries":[{
            "id":"took-a-breath","source":"吸了口气","target":"took a breath","level":3,
            "partOfSpeech":"短语","meaning":"吸了口气","context":"completed-action"}]}"""
        assertEquals(
            "sample:took-a-breath",
            MixReadLexicon.decode("[$pack]".encodeToByteArray()).contexts.keys.single().id,
        )
        assertThrows(IllegalArgumentException::class.java) {
            MixReadLexicon.decode("[$pack,$pack]".encodeToByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            MixReadLexicon.decode("[${pack.replace("\"en\"", "\"ja\"")}]".encodeToByteArray())
        }
    }

    @Test
    fun externalPacksReloadAtomicallyTrackRevisionAndRespectAccentRouting() {
        val packsDir = tempFolder.newFolder("packs")
        val emptyDir = tempFolder.newFolder("empty")
        try {
            MixReadLexicon.loadExternalPacks(emptyDir)
            val rev0 = MixReadLexicon.externalRevision.value

            val jaJson = MixReadCustomPackParser.japaneseTemplateJson().toByteArray(Charsets.UTF_8)
            val gzFile = File(packsDir, "custom-ja-starter.json.gz")
            ByteArrayOutputStream().also { baos ->
                GZIPOutputStream(baos).use { it.write(jaJson) }
                gzFile.writeBytes(baos.toByteArray())
            }
            // Reserved built-in pack ID must be ignored even if dropped on disk.
            File(packsDir, "hijack.json").writeText(
                """[{"schemaVersion":2,"id":"core-novel","version":1,"sourceLanguage":"zh","targetLanguage":"en","entries":[{"id":"x","source":"甲","target":"a"}]}]""",
            )

            MixReadLexicon.loadExternalPacks(packsDir)
            val rev1 = MixReadLexicon.externalRevision.value
            assertEquals(rev0 + 1, rev1)
            assertTrue(MixReadLexicon.isExternalPack("custom-ja-starter"))
            assertFalse(MixReadLexicon.isExternalPack("core-novel"))
            assertNotNull(MixReadLexicon.byId["custom-ja-starter:moonlight"])

            // Identical reload does not spuriously bump externalRevision.
            MixReadLexicon.loadExternalPacks(packsDir)
            assertEquals(rev1, MixReadLexicon.externalRevision.value)

            // Japanese TTS locale stays ja-JP even when English accent is en-GB.
            assertEquals("ja-JP", MixReadLexicon.ttsLocaleForWordId("custom-ja-starter:moonlight", "en-GB"))
            assertEquals("en-GB", MixReadLexicon.ttsLocaleForWordId("dust", "en-GB"))
            assertEquals("en-US", MixReadLexicon.ttsLocaleForWordId("dust", "en-US"))

            // External custom rules remain active even when built-in vocabFloorTier=4.
            val jaRules = MixReadLexicon.rulesForPacks(
                packIds = setOf("custom-ja-starter"),
                languagePair = "zh-ja",
                vocabFloorTier = VocabTier.FLOOR_CET4_READY,
            )
            assertEquals(17, jaRules.size)
            assertTrue(jaRules.any { it.origin == MixReadRuleOrigin.USER_PACK })
            assertTrue(jaRules.any { it.origin == MixReadRuleOrigin.USER_RULE && it.isRegex })

            // Deleting file removes pack immediately on next reload.
            gzFile.delete()
            MixReadLexicon.loadExternalPacks(emptyDir)
            assertFalse(MixReadLexicon.isExternalPack("custom-ja-starter"))
            assertEquals(rev1 + 1, MixReadLexicon.externalRevision.value)
        } finally {
            MixReadLexicon.loadExternalPacks(emptyDir)
        }
    }

    @Test
    fun semanticPackViewsShowRealSizesTakeStrictUnionAndMatchAvailablePacks() {
        val packs = MixReadLexicon.availablePacks("zh-en")
        assertTrue("Redundant technical sliver should be merged into office-tech", packs.none { it.id == MixReadPackIds.TECHNICAL })

        val byPack = packs.associateBy { it.id }
        val examCount = byPack.getValue(MixReadPackIds.EXAM_PRACTICE).wordCount
        val dailyCount = byPack.getValue(MixReadPackIds.NOVEL_DAILY).wordCount
        val officeCount = byPack.getValue(MixReadPackIds.OFFICE_TECH).wordCount
        assertTrue("Expected exam-practice >= 2000, got $examCount", examCount >= 2_000)
        assertTrue("Expected novel-daily >= 3000, got $dailyCount", dailyCount >= 3_000)
        assertEquals(310 + MixReadLexicon.curatedEntries.count { it.domain == "technical" }, officeCount)
        assertEquals(320, officeCount)

        for (meta in packs) {
            assertEquals(
                "wordCount mismatch for ${meta.id}",
                MixReadLexicon.entriesForSinglePack(meta.id).size,
                meta.wordCount,
            )
            assertEquals(
                "ruleCount mismatch for ${meta.id}",
                MixReadLexicon.rulesForSinglePack(meta.id).size,
                meta.wordCount,
            )
        }

        val coreIds = MixReadLexicon.entriesForSinglePack(MixReadPackIds.CORE_NOVEL).map { it.id }.toSet()
        val examIds = MixReadLexicon.entriesForSinglePack(MixReadPackIds.EXAM_PRACTICE).map { it.id }.toSet()
        val unionIds = MixReadLexicon.entriesForPacks(setOf(MixReadPackIds.CORE_NOVEL, MixReadPackIds.EXAM_PRACTICE)).map { it.id }
        assertEquals(unionIds.size, unionIds.toSet().size)
        assertEquals(coreIds + examIds, unionIds.toSet())
    }
}
