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

        assertTrue("Expected domain-tech >= 240 entries, got ${techEntries.size}", techEntries.size >= 240)
        assertTrue("Expected domain-ecommerce >= 200 entries, got ${ecomEntries.size}", ecomEntries.size >= 200)
        assertTrue("Expected domain-academic >= 200 entries, got ${academicEntries.size}", academicEntries.size >= 200)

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
                assertFalse("Source must not be blank for ${entry.id}", entry.source.isBlank())
                assertFalse("Target must not be blank for ${entry.id}", entry.target.isBlank())
                assertFalse("Meaning must not be blank for ${entry.id}", entry.meaning.isBlank())
                assertFalse("POS must not be blank for ${entry.id}", entry.pos.isBlank())
                assertTrue(
                    "Tier out of vertical range 3..6 for ${entry.id}: ${entry.tier}",
                    entry.tier in VocabTier.G3_SENIOR..VocabTier.G6_IELTS_PRO,
                )
            }
        }
    }

    @Test
    fun verticalCompressedResourcesUseValidGzipAndBoundedDecompression() {
        val files = listOf("domain-tech.json.gz", "domain-ecommerce.json.gz", "domain-academic.json.gz")
        val manifestFiles = MixReadLexicon.manifestResourceFiles()
        for (fileName in files) {
            assertTrue("Missing $fileName in manifest.json", fileName in manifestFiles)
            val raw = requireNotNull(MixReadLexicon.javaClass.getResourceAsStream("/mixread/$fileName")) {
                "Missing classpath resource /mixread/$fileName"
            }.use { it.readBytes() }
            assertTrue("Expected valid gzip magic header in $fileName", raw.size >= 10 && MixReadGzipUtils.isGzip(raw))
            assertEquals("Invalid gzip magic byte 0 in $fileName", 0x1F, raw[0].toInt() and 0xFF)
            assertEquals("Invalid gzip magic byte 1 in $fileName", 0x8B, raw[1].toInt() and 0xFF)
            val decompressed = MixReadGzipUtils.decompressBounded(raw)
            assertTrue("Expected non-empty decompressed payload in $fileName", decompressed.isNotEmpty())
        }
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

        val techEnrichedText = "在现代大模型架构中，系统通过向量嵌入实现语义检索，并利用注意力机制与事实锚定有效抑制模型幻觉；同时通过模型量化和死信队列结合舱壁隔离保障最终一致性，避免配置漂移与级联故障。"
        val techEnrichedHits = MixReadChapterPlanner.plan(
            content = techEnrichedText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadLexicon.PACK_DOMAIN_TECH),
            vocabFloorTier = VocabTier.MIN,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val techEnrichedTargets = techEnrichedHits.map { it.target }.toSet()
        assertTrue("Expected vector embedding in enriched tech hits: $techEnrichedTargets", "vector embedding" in techEnrichedTargets)
        assertTrue("Expected semantic search in enriched tech hits: $techEnrichedTargets", "semantic search" in techEnrichedTargets)
        assertTrue("Expected attention mechanism in enriched tech hits: $techEnrichedTargets", "attention mechanism" in techEnrichedTargets)
        assertTrue("Expected grounding in enriched tech hits: $techEnrichedTargets", "grounding" in techEnrichedTargets)
        assertTrue("Expected hallucination in enriched tech hits: $techEnrichedTargets", "hallucination" in techEnrichedTargets)
        assertTrue("Expected quantization in enriched tech hits: $techEnrichedTargets", "quantization" in techEnrichedTargets)
        assertTrue("Expected dead-letter queue in enriched tech hits: $techEnrichedTargets", "dead-letter queue" in techEnrichedTargets)
        assertTrue("Expected bulkhead in enriched tech hits: $techEnrichedTargets", "bulkhead" in techEnrichedTargets)
        assertTrue("Expected eventual consistency in enriched tech hits: $techEnrichedTargets", "eventual consistency" in techEnrichedTargets)
        assertTrue("Expected configuration drift in enriched tech hits: $techEnrichedTargets", "configuration drift" in techEnrichedTargets)
        assertTrue("Expected cascading failure in enriched tech hits: $techEnrichedTargets", "cascading failure" in techEnrichedTargets)
        assertTrue(techEnrichedHits.all { it.tokenId.startsWith("domain-tech:") && it.reading.startsWith("/") })

        val ecomEnrichedText = "打造自有品牌时，卖家需精确核算起订量与到岸总成本，并通过安全库存和保税仓优化补货计划；在广告投放阶段重点追踪广告投资回报率、客单价与弃购率，借助开箱体验提升复购并压低退货率。"
        val ecomEnrichedHits = MixReadChapterPlanner.plan(
            content = ecomEnrichedText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadLexicon.PACK_DOMAIN_ECOMMERCE),
            vocabFloorTier = VocabTier.MIN,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val ecomEnrichedTargets = ecomEnrichedHits.map { it.target }.toSet()
        assertTrue("Expected private label in enriched ecom hits: $ecomEnrichedTargets", "private label" in ecomEnrichedTargets)
        assertTrue("Expected minimum order quantity in enriched ecom hits: $ecomEnrichedTargets", "minimum order quantity" in ecomEnrichedTargets)
        assertTrue("Expected landed cost in enriched ecom hits: $ecomEnrichedTargets", "landed cost" in ecomEnrichedTargets)
        assertTrue("Expected safety stock in enriched ecom hits: $ecomEnrichedTargets", "safety stock" in ecomEnrichedTargets)
        assertTrue("Expected bonded warehouse in enriched ecom hits: $ecomEnrichedTargets", "bonded warehouse" in ecomEnrichedTargets)
        assertTrue("Expected replenishment in enriched ecom hits: $ecomEnrichedTargets", "replenishment" in ecomEnrichedTargets)
        assertTrue("Expected return on ad spend in enriched ecom hits: $ecomEnrichedTargets", "return on ad spend" in ecomEnrichedTargets)
        assertTrue("Expected average order value in enriched ecom hits: $ecomEnrichedTargets", "average order value" in ecomEnrichedTargets)
        assertTrue("Expected cart abandonment rate in enriched ecom hits: $ecomEnrichedTargets", "cart abandonment rate" in ecomEnrichedTargets)
        assertTrue("Expected unboxing in enriched ecom hits: $ecomEnrichedTargets", "unboxing" in ecomEnrichedTargets)
        assertTrue("Expected repurchase in enriched ecom hits: $ecomEnrichedTargets", "repurchase" in ecomEnrichedTargets)
        assertTrue("Expected return rate in enriched ecom hits: $ecomEnrichedTargets", "return rate" in ecomEnrichedTargets)
        assertTrue(ecomEnrichedHits.all { it.tokenId.startsWith("domain-ecommerce:") && it.reading.startsWith("/") })

        val academicEnrichedText = "在完成文献综述与同行评审后，团队通过消融实验检验核心模块的统计显著性，并引入协变量控制样本异质性；同时通过正则化控制估计方差并消除样本偏倚，在验证收敛趋势后坦诚说明研究局限性以保障可重复性。"
        val academicEnrichedHits = MixReadChapterPlanner.plan(
            content = academicEnrichedText,
            densityLevel = 4,
            difficultyMax = 4,
            packIds = setOf(MixReadLexicon.PACK_DOMAIN_ACADEMIC),
            vocabFloorTier = VocabTier.MIN,
            vocabCeilingTier = VocabTier.MAX,
            nowMillis = 0L,
        )
        val academicEnrichedTargets = academicEnrichedHits.map { it.target }.toSet()
        assertTrue("Expected literature review in enriched academic hits: $academicEnrichedTargets", "literature review" in academicEnrichedTargets)
        assertTrue("Expected peer review in enriched academic hits: $academicEnrichedTargets", "peer review" in academicEnrichedTargets)
        assertTrue("Expected ablation study in enriched academic hits: $academicEnrichedTargets", "ablation study" in academicEnrichedTargets)
        assertTrue("Expected significance in enriched academic hits: $academicEnrichedTargets", "significance" in academicEnrichedTargets)
        assertTrue("Expected covariate in enriched academic hits: $academicEnrichedTargets", "covariate" in academicEnrichedTargets)
        assertTrue("Expected heterogeneity in enriched academic hits: $academicEnrichedTargets", "heterogeneity" in academicEnrichedTargets)
        assertTrue("Expected regularization in enriched academic hits: $academicEnrichedTargets", "regularization" in academicEnrichedTargets)
        assertTrue("Expected variance in enriched academic hits: $academicEnrichedTargets", "variance" in academicEnrichedTargets)
        assertTrue("Expected bias in enriched academic hits: $academicEnrichedTargets", "bias" in academicEnrichedTargets)
        assertTrue("Expected convergence in enriched academic hits: $academicEnrichedTargets", "convergence" in academicEnrichedTargets)
        assertTrue("Expected limitation in enriched academic hits: $academicEnrichedTargets", "limitation" in academicEnrichedTargets)
        assertTrue("Expected reproducibility in enriched academic hits: $academicEnrichedTargets", "reproducibility" in academicEnrichedTargets)
        assertTrue(academicEnrichedHits.all { it.tokenId.startsWith("domain-academic:") && it.reading.startsWith("/") })
    }
}
