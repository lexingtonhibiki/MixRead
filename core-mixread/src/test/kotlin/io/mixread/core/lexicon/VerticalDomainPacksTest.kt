package io.mixread.core.lexicon

import io.mixread.core.engine.MixReadChapterPlanner
import io.mixread.core.model.MixReadPackIds
import io.mixread.core.model.VocabTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerticalDomainPacksTest {

    @Test
    fun verticalDomainPacksLoadCleanlyAndMeetMinimumEntryCounts() {
        val available = MixReadLexicon.availablePacks("zh-en").associateBy { it.id }

        val techMeta = requireNotNull(available[MixReadLexicon.PACK_DOMAIN_TECH]) {
            "Missing domain-tech in availablePacks()"
        }
        val ecomMeta = requireNotNull(available[MixReadLexicon.PACK_DOMAIN_ECOMMERCE]) {
            "Missing domain-ecommerce in availablePacks()"
        }
        val academicMeta = requireNotNull(available[MixReadLexicon.PACK_DOMAIN_ACADEMIC]) {
            "Missing domain-academic in availablePacks()"
        }

        assertEquals("程序员 · 技术文档", techMeta.displayName)
        assertEquals("跨境电商 · 选品与运营", ecomMeta.displayName)
        assertEquals("留学 · 学术写作", academicMeta.displayName)
        assertTrue(techMeta.isBuiltIn && ecomMeta.isBuiltIn && academicMeta.isBuiltIn)

        val techEntries = MixReadLexicon.entriesForSinglePack(MixReadLexicon.PACK_DOMAIN_TECH)
        val ecomEntries = MixReadLexicon.entriesForSinglePack(MixReadLexicon.PACK_DOMAIN_ECOMMERCE)
        val academicEntries = MixReadLexicon.entriesForSinglePack(MixReadLexicon.PACK_DOMAIN_ACADEMIC)

        assertTrue("Expected domain-tech >= 120 entries, got ${techEntries.size}", techEntries.size >= 120)
        assertTrue("Expected domain-ecommerce >= 100 entries, got ${ecomEntries.size}", ecomEntries.size >= 100)
        assertTrue("Expected domain-academic >= 100 entries, got ${academicEntries.size}", academicEntries.size >= 100)

        assertEquals(techEntries.size, techMeta.wordCount)
        assertEquals(ecomEntries.size, ecomMeta.wordCount)
        assertEquals(academicEntries.size, academicMeta.wordCount)

        assertEquals(techEntries.size, MixReadLexicon.rulesForSinglePack(MixReadLexicon.PACK_DOMAIN_TECH).size)
        assertEquals(ecomEntries.size, MixReadLexicon.rulesForSinglePack(MixReadLexicon.PACK_DOMAIN_ECOMMERCE).size)
        assertEquals(academicEntries.size, MixReadLexicon.rulesForSinglePack(MixReadLexicon.PACK_DOMAIN_ACADEMIC).size)

        // Existing packs remain intact and vertical packs do not leak into core-novel or office-tech.
        val coreIds = MixReadLexicon.entriesForSinglePack(MixReadPackIds.CORE_NOVEL).map { it.id }.toSet()
        assertTrue(coreIds.none { it.startsWith("domain-") })
        assertEquals(320, available.getValue(MixReadPackIds.OFFICE_TECH).wordCount)
    }

    @Test
    fun zeroIdCollisionsAcrossEntireLexiconAndValidUsIpaOnAllVerticalEntries() {
        val allEntries = MixReadLexicon.entries
        val uniqueIds = allEntries.map { it.id }.toSet()
        assertEquals("Duplicate ID detected across built-in lexicon", allEntries.size, uniqueIds.size)
        assertEquals(allEntries.size, MixReadLexicon.byId.size)

        for (packId in MixReadLexicon.VERTICAL_DOMAIN_PACK_IDS) {
            val packEntries = MixReadLexicon.entriesForSinglePack(packId)
            val seenSources = HashSet<String>(packEntries.size * 2)
            for (entry in packEntries) {
                assertTrue("Entry ID must carry pack prefix: ${entry.id}", entry.id.startsWith("$packId:"))
                assertEquals(packId, MixReadLexicon.packIdFor(entry))
                assertNotNull("Missing entry in byId: ${entry.id}", MixReadLexicon.byId[entry.id])
                assertNotNull("Missing context for ${entry.id}", MixReadLexicon.contextFor(entry))
                assertTrue("Duplicate Chinese source inside $packId: ${entry.source}", seenSources.add(entry.source))
                assertTrue(
                    "Invalid US IPA for ${entry.id}: '${entry.reading}'",
                    entry.reading.startsWith("/") && entry.reading.endsWith("/") && entry.reading.length >= 3,
                )
                assertFalse("Meaning must not be blank for ${entry.id}", entry.meaning.isBlank())
                assertTrue("Tier out of range for ${entry.id}: ${entry.tier}", entry.tier in VocabTier.MIN..VocabTier.MAX)
            }
        }
    }

    @Test
    fun verticalCompressedResourcesStayWithin35KbBudget() {
        val files = listOf("domain-tech.json.gz", "domain-ecommerce.json.gz", "domain-academic.json.gz")
        val manifestFiles = MixReadLexicon.manifestResourceFiles()
        var verticalBytes = 0L
        for (fileName in files) {
            assertTrue("Missing $fileName in manifest.json", fileName in manifestFiles)
            val raw = requireNotNull(MixReadLexicon.javaClass.getResourceAsStream("/mixread/$fileName")) {
                "Missing classpath resource /mixread/$fileName"
            }.use { it.readBytes() }
            assertTrue("Expected non-empty gzip file $fileName", raw.isNotEmpty() && MixReadGzipUtils.isGzip(raw))
            verticalBytes += raw.size
        }
        assertTrue("Vertical .json.gz total exceeded 35 KB: $verticalBytes B", verticalBytes <= 35L * 1024L)
    }

    @Test
    fun matchesSampleChineseTechEcommerceAndAcademicSentencesAccurately() {
        MixReadChapterPlanner.clearCache()

        val techText = "分布式写入接口必须保持幂等，并通过实施背压机制保护下游服务；当集群发生故障转移并伴随大量资源争用时，完善的可观测性体系与链路追踪工具能快速定位尾延迟背后的系统瓶颈。"
        val techHits = MixReadChapterPlanner.plan(
            content = techText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadLexicon.PACK_DOMAIN_TECH),
            vocabFloorTier = VocabTier.MIN,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val techTargets = techHits.map { it.target }.toSet()
        assertTrue("Expected idempotent in tech hits: $techTargets", "idempotent" in techTargets)
        assertTrue("Expected backpressure in tech hits: $techTargets", "backpressure" in techTargets)
        assertTrue("Expected failover in tech hits: $techTargets", "failover" in techTargets)
        assertTrue("Expected contention in tech hits: $techTargets", "contention" in techTargets)
        assertTrue("Expected observability in tech hits: $techTargets", "observability" in techTargets)
        assertTrue("Expected tracing in tech hits: $techTargets", "tracing" in techTargets)
        assertTrue("Expected tail latency in tech hits: $techTargets", "tail latency" in techTargets)
        assertTrue("Expected bottleneck in tech hits: $techTargets", "bottleneck" in techTargets)
        assertTrue(techHits.all { it.tokenId.startsWith("domain-tech:") && it.reading.startsWith("/") })

        val ecomText = "这款户外背包采用人体工学剪裁，并搭配透气网布与耐磨面料，出行更加轻便；运营团队持续优化海外订单的履约时效与清关流程，稳步提升整体转化率并有效降低信用卡拒付风险。"
        val ecomHits = MixReadChapterPlanner.plan(
            content = ecomText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadLexicon.PACK_DOMAIN_ECOMMERCE),
            vocabFloorTier = VocabTier.MIN,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val ecomTargets = ecomHits.map { it.target }.toSet()
        assertTrue("Expected ergonomic in ecom hits: $ecomTargets", "ergonomic" in ecomTargets)
        assertTrue("Expected breathable in ecom hits: $ecomTargets", "breathable" in ecomTargets)
        assertTrue("Expected wear-resistant in ecom hits: $ecomTargets", "wear-resistant" in ecomTargets)
        assertTrue("Expected lightweight in ecom hits: $ecomTargets", "lightweight" in ecomTargets)
        assertTrue("Expected fulfillment in ecom hits: $ecomTargets", "fulfillment" in ecomTargets)
        assertTrue("Expected customs clearance in ecom hits: $ecomTargets", "customs clearance" in ecomTargets)
        assertTrue("Expected conversion in ecom hits: $ecomTargets", "conversion" in ecomTargets)
        assertTrue("Expected chargeback in ecom hits: $ecomTargets", "chargeback" in ecomTargets)
        assertTrue(ecomHits.all { it.tokenId.startsWith("domain-ecommerce:") && it.reading.startsWith("/") })

        val academicText = "本论文采用严谨的研究设计，并依托实证分析与系统的方法论来检验初始假设；作者随后通过跨周期的纵向调查数据佐证关键变量之间的相关性，并清晰阐明研究边界以缓解统计模型的偏差。"
        val academicHits = MixReadChapterPlanner.plan(
            content = academicText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadLexicon.PACK_DOMAIN_ACADEMIC),
            vocabFloorTier = VocabTier.MIN,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val academicTargets = academicHits.map { it.target }.toSet()
        assertTrue("Expected rigorous in academic hits: $academicTargets", "rigorous" in academicTargets)
        assertTrue("Expected empirical in academic hits: $academicTargets", "empirical" in academicTargets)
        assertTrue("Expected methodology in academic hits: $academicTargets", "methodology" in academicTargets)
        assertTrue("Expected hypothesis in academic hits: $academicTargets", "hypothesis" in academicTargets)
        assertTrue("Expected longitudinal in academic hits: $academicTargets", "longitudinal" in academicTargets)
        assertTrue("Expected corroborate in academic hits: $academicTargets", "corroborate" in academicTargets)
        assertTrue("Expected correlation in academic hits: $academicTargets", "correlation" in academicTargets)
        assertTrue("Expected elucidate in academic hits: $academicTargets", "elucidate" in academicTargets)
        assertTrue("Expected mitigate in academic hits: $academicTargets", "mitigate" in academicTargets)
        assertTrue("Expected deviation in academic hits: $academicTargets", "deviation" in academicTargets)
        assertTrue(academicHits.all { it.tokenId.startsWith("domain-academic:") && it.reading.startsWith("/") })
    }
}
