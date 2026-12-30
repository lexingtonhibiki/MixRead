package io.mixread.core.lexicon

import io.mixread.core.engine.MixReadChapterPlanner
import io.mixread.core.model.MixReadPackIds
import io.mixread.core.model.VocabTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpandedWordPacksTest {

    @Test
    fun expandedShardsRegisterInManifestLoadCleanlyAndStayLean() {
        val manifestFiles = MixReadLexicon.manifestResourceFiles()
        val expectedShards = listOf(
            "exam-practice-ext.json.gz" to 1_000,
            "novel-daily-ext.json.gz" to 500,
            "novel-core-ext-3.json.gz" to 700,
        )

        var totalNewEntries = 0
        for ((fileName, minCount) in expectedShards) {
            assertTrue("Missing $fileName in manifest.json", fileName in manifestFiles)
            val raw = requireNotNull(MixReadLexicon.javaClass.getResourceAsStream("/mixread/$fileName")) {
                "Missing classpath resource /mixread/$fileName"
            }.use { it.readBytes() }
            assertTrue("Expected valid gzip magic header in $fileName", raw.size >= 10 && MixReadGzipUtils.isGzip(raw))
            assertEquals("Invalid gzip magic byte 0 in $fileName", 0x1F, raw[0].toInt() and 0xFF)
            assertEquals("Invalid gzip magic byte 1 in $fileName", 0x8B, raw[1].toInt() and 0xFF)
            assertTrue(
                "Compressed shard $fileName (${raw.size} B) exceeds 80 KB lean target",
                raw.size <= 80 * 1024,
            )

            val payload = MixReadGzipUtils.decompressBounded(raw)
            assertTrue(
                "Uncompressed shard $fileName (${payload.size} B) exceeds 400 KB lean target",
                payload.size <= 400 * 1024,
            )

            val decoded = MixReadLexicon.decode(payload, isExternal = false)
            val shardEntries = decoded.contexts.keys
            assertTrue(
                "Expected $fileName >= $minCount entries, got ${shardEntries.size}",
                shardEntries.size >= minCount,
            )
            totalNewEntries += shardEntries.size

            for (entry in shardEntries) {
                assertTrue(
                    "Single-character Chinese trigger forbidden in $fileName: ${entry.id} -> '${entry.source}'",
                    entry.source.length >= 2,
                )
                assertFalse("Blank target in $fileName: ${entry.id}", entry.target.isBlank())
                assertFalse("Blank meaning in $fileName: ${entry.id}", entry.meaning.isBlank())
                assertFalse("Blank POS in $fileName: ${entry.id}", entry.pos.isBlank())
                assertEquals("Expected word-boundary context for ${entry.id}", "word-boundary", entry.context)
                assertTrue(
                    "Invalid US IPA reading for ${entry.id}: '${entry.reading}'",
                    entry.reading.startsWith("/") && entry.reading.endsWith("/") && entry.reading.length >= 3,
                )
                assertTrue(
                    "Tier out of 1..6 for ${entry.id}: ${entry.tier}",
                    entry.tier in VocabTier.MIN..VocabTier.MAX,
                )
                assertNotNull("Missing entry in MixReadLexicon.byId: ${entry.id}", MixReadLexicon.byId[entry.id])
                assertNotNull("Missing context in MixReadLexicon: ${entry.id}", MixReadLexicon.contextFor(entry))
            }
        }

        assertTrue("Expected total new expanded entries >= 2200, got $totalNewEntries", totalNewEntries >= 2_200)
    }

    @Test
    fun expandedPacksHitTargetPackCountsTierLiftAndZeroGlobalCollisions() {
        val allEntries = MixReadLexicon.entries
        val uniqueIds = allEntries.map { it.id }.toSet()
        assertEquals("Global ID collision detected across built-in lexicon", allEntries.size, uniqueIds.size)
        assertEquals(allEntries.size, MixReadLexicon.byId.size)
        assertTrue("Expected total built-in entries >= 8777, got ${allEntries.size}", allEntries.size >= 8_777)

        val examDirect = allEntries.filter { it.packId == MixReadPackIds.EXAM_PRACTICE }
        val dailyDirect = allEntries.filter { it.packId == MixReadPackIds.NOVEL_DAILY }
        val coreExtDirect = allEntries.filter { it.packId == MixReadPackIds.NOVEL_CORE_EXT }

        assertTrue("Expected exam-practice count >= 1038 (38 + 1000), got ${examDirect.size}", examDirect.size >= 1_038)
        assertTrue("Expected novel-daily count >= 550 (50 + 500), got ${dailyDirect.size}", dailyDirect.size >= 550)
        assertTrue("Expected novel-core-ext count >= 5089 (4389 + 700), got ${coreExtDirect.size}", coreExtDirect.size >= 5_089)

        // Zero intra-pack Chinese source duplicates across all 3 expanded logical packs.
        assertEquals(
            "Duplicate Chinese source detected inside exam-practice",
            examDirect.size,
            examDirect.map { it.source }.toSet().size,
        )
        assertEquals(
            "Duplicate Chinese source detected inside novel-daily",
            dailyDirect.size,
            dailyDirect.map { it.source }.toSet().size,
        )
        assertEquals(
            "Duplicate Chinese source detected inside novel-core-ext",
            coreExtDirect.size,
            coreExtDirect.map { it.source }.toSet().size,
        )

        // Global G5 and G6 vocabulary lift targets.
        val g5Count = allEntries.count { it.tier == VocabTier.G5_CET6_KAOYAN }
        val g6Count = allEntries.count { it.tier == VocabTier.G6_IELTS_PRO }
        assertTrue("Expected global G5 >= 1800, got $g5Count", g5Count >= 1_800)
        assertTrue("Expected global G6 >= 1100, got $g6Count", g6Count >= 1_100)

        // Pack routing and existing office-tech count stay intact.
        assertTrue(examDirect.all { MixReadLexicon.packIdFor(it) == MixReadPackIds.EXAM_PRACTICE })
        assertTrue(dailyDirect.all { MixReadLexicon.packIdFor(it) == MixReadPackIds.NOVEL_DAILY })
        assertTrue(coreExtDirect.all { MixReadLexicon.packIdFor(it) == MixReadPackIds.CORE_NOVEL })

        val available = MixReadLexicon.availablePacks("zh-en").associateBy { it.id }
        assertEquals(320, available.getValue(MixReadPackIds.OFFICE_TECH).wordCount)
    }

    @Test
    fun matchesRepresentativeEntriesFromAllThreeExpandedShards() {
        MixReadChapterPlanner.clearCache()

        val examText = "欣然敏捷地行动。显著改善民生。请勿刻意混淆。"
        val examHits = MixReadChapterPlanner.plan(
            content = examText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadPackIds.EXAM_PRACTICE),
            vocabFloorTier = VocabTier.G6_IELTS_PRO,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val examTargets = examHits.map { it.target }.toSet()
        assertTrue("Expected alacrity in exam hits: $examTargets", "alacrity" in examTargets)
        assertTrue("Expected ameliorate in exam hits: $examTargets", "ameliorate" in examTargets)
        assertTrue("Expected obfuscate in exam hits: $examTargets", "obfuscate" in examTargets)
        assertTrue(examHits.all { it.reading.startsWith("/") && it.reading.endsWith("/") })

        val dailyText = "空气净化器坏了。登机牌丢了。倒时差好累。头脑风暴开始。舒适圈太稳。"
        val dailyHits = MixReadChapterPlanner.plan(
            content = dailyText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadPackIds.NOVEL_DAILY),
            vocabFloorTier = VocabTier.G2_JUNIOR,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val dailyTargets = dailyHits.map { it.target }.toSet()
        assertTrue("Expected air purifier in daily hits: $dailyTargets", "air purifier" in dailyTargets)
        assertTrue("Expected boarding pass in daily hits: $dailyTargets", "boarding pass" in dailyTargets)
        assertTrue("Expected jet lag in daily hits: $dailyTargets", "jet lag" in dailyTargets)
        assertTrue("Expected brainstorming in daily hits: $dailyTargets", "brainstorming" in dailyTargets)
        assertTrue("Expected comfort zone in daily hits: $dailyTargets", "comfort zone" in dailyTargets)
        assertTrue(dailyHits.all { it.reading.startsWith("/") && it.reading.endsWith("/") })

        val core3Text = "情感宣泄如潮。不祥预感袭来。治国权术精深。重影古卷斑驳。"
        val core3Hits = MixReadChapterPlanner.plan(
            content = core3Text,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadPackIds.CORE_NOVEL),
            vocabFloorTier = VocabTier.G6_IELTS_PRO,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val core3Targets = core3Hits.map { it.target }.toSet()
        assertTrue("Expected catharsis in core-3 hits: $core3Targets", "catharsis" in core3Targets)
        assertTrue("Expected foreboding in core-3 hits: $core3Targets", "foreboding" in core3Targets)
        assertTrue("Expected statecraft in core-3 hits: $core3Targets", "statecraft" in core3Targets)
        assertTrue("Expected palimpsest in core-3 hits: $core3Targets", "palimpsest" in core3Targets)
        assertTrue(core3Hits.all { it.reading.startsWith("/") && it.reading.endsWith("/") })
    }
}
