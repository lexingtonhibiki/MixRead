package io.mixread.core.lexicon

import io.mixread.core.engine.MixReadRegexSafety
import io.mixread.core.model.LexiconEntry
import io.mixread.core.model.MixReadPackIds
import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.MixReadSettings
import io.mixread.core.model.MixReadVocabulary
import io.mixread.core.model.NarrativeContext
import io.mixread.core.model.VocabTier
import io.mixread.core.model.WordPackMeta
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/** Decoded result of one or more wordpack JSON payloads. */
data class DecodedWordPacks(
    val contexts: Map<LexiconEntry, NarrativeContext>,
    val digest: String,
    val packs: List<WordPackMeta> = emptyList(),
    val rules: List<MixReadRule> = emptyList(),
)

/**
 * Packaged and extensible local wordpack/rule catalog (pure Kotlin JVM, zero Android dependency).
 *
 * - Lazy-loads `/mixread/manifest.json` supporting `.json` and `.json.gz` (bounded 1 MiB / 2 MiB)
 * - Preserves all 267 legacy immutable word IDs (153 `CuratedWords` + 114 legacy JSON entries)
 * - Supports R16 sharded packs (`novel-core-ext-*.json.gz`, `office-tech`, `novel-genre`, etc.)
 * - Supports optional `/mixread/tier-map.json` sidecar or inline `tier: 1..6` fields
 * - Supports atomic external custom-pack snapshot reload exposed via [externalRevision]
 */
object MixReadLexicon {
    const val MAX_COMPRESSED_BYTES = MixReadGzipUtils.DEFAULT_MAX_COMPRESSED_BYTES
    const val MAX_RAW_BYTES = MixReadGzipUtils.DEFAULT_MAX_DECOMPRESSED_BYTES

    const val PACK_DOMAIN_TECH = "domain-tech"
    const val PACK_DOMAIN_ECOMMERCE = "domain-ecommerce"
    const val PACK_DOMAIN_ACADEMIC = "domain-academic"

    val VERTICAL_DOMAIN_PACK_IDS: List<String> = listOf(
        PACK_DOMAIN_TECH,
        PACK_DOMAIN_ECOMMERCE,
        PACK_DOMAIN_ACADEMIC,
    )

    private val jsonFormat = Json { ignoreUnknownKeys = true }
    private val manifest by lazy { loadManifest() }
    private val tierSidecar: Map<String, Int> by lazy { loadTierSidecar() }

    private val bundled by lazy {
        val baseResources = manifest.resources.filter { it.bundle == "base" }
        val files = if (baseResources.isEmpty()) listOf("wordpacks.json")
        else baseResources.map { it.file }
        mergeDecoded(files.map(::load))
    }

    private val optionalPacks: Map<String, Lazy<DecodedWordPacks>> by lazy {
        val grouped = linkedMapOf<String, MutableList<String>>()
        for (res in manifest.resources) {
            if (res.bundle == "optional" && !res.packId.isNullOrBlank()) {
                grouped.getOrPut(res.packId) { mutableListOf() }.add(res.file)
            }
        }
        if (grouped.isNotEmpty()) {
            grouped.mapValuesTo(linkedMapOf()) { (_, files) ->
                lazy { mergeDecoded(files.map(::load)) }
            }
        } else {
            linkedMapOf(
                MixReadPackIds.NOVEL_DAILY to lazy { load("novel-daily.json") },
                MixReadPackIds.EXAM_PRACTICE to lazy { load("exam-practice.json") },
            )
        }
    }

    private val externalLock = Any()

    @Volatile
    private var externalSnapshot: ExternalPackSnapshot = ExternalPackSnapshot()

    private val mutableExternalRevision = MutableStateFlow(0)
    val externalRevision: StateFlow<Int> = mutableExternalRevision.asStateFlow()

    val curatedEntries: List<LexiconEntry> by lazy {
        val tiers = tierSidecar
        CuratedWords.entries.map { entry ->
            val overrideTier = tiers[entry.id]?.takeIf { it in VocabTier.MIN..VocabTier.MAX }
            if (overrideTier != null && overrideTier != entry.tier) entry.copy(tier = overrideTier) else entry
        }
    }

    val baseEntries: List<LexiconEntry> by lazy { curatedEntries + bundled.contexts.keys }

    private val builtInEntries: List<LexiconEntry> by lazy {
        baseEntries + optionalPacks.values.flatMap { it.value.contexts.keys }
    }

    val entries: List<LexiconEntry>
        get() {
            val snap = externalSnapshot
            val builtIn = builtInEntries
            if (snap.packs.isEmpty()) return builtIn
            return builtIn + snap.packs.values.flatMap { it.contexts.keys }
        }

    private val builtInById: Map<String, LexiconEntry> by lazy {
        builtInEntries.associateBy(LexiconEntry::id)
    }

    val byId: Map<String, LexiconEntry>
        get() {
            val snap = externalSnapshot
            val builtIn = builtInById
            if (snap.packs.isEmpty()) return builtIn
            return buildMap(builtIn.size + snap.entryById.size) {
                putAll(builtIn)
                putAll(snap.entryById)
            }
        }

    private val builtInContextsById: Map<String, NarrativeContext> by lazy {
        buildMap {
            putAll(CuratedWords.narrativeContextsById)
            bundled.contexts.forEach { (entry, ctx) -> put(entry.id, ctx) }
            optionalPacks.values.forEach { lazyPack ->
                lazyPack.value.contexts.forEach { (entry, ctx) -> put(entry.id, ctx) }
            }
        }
    }

    private val builtInSourceSet: Set<String> by lazy {
        builtInEntries.asSequence().map(LexiconEntry::source).toHashSet()
    }

    private val builtInBaseRules: List<MixReadRule> by lazy {
        curatedEntries.map { it.toMixReadRule() } + bundled.rules
    }

    private val allBuiltInRules: List<MixReadRule> by lazy {
        val seen = HashSet<String>()
        val result = ArrayList<MixReadRule>(builtInBaseRules.size + 1_500)
        fun addUnique(rules: Iterable<MixReadRule>) {
            for (rule in rules) {
                if (seen.add(rule.id)) result.add(rule)
            }
        }
        addUnique(builtInBaseRules)
        optionalPacks.values.forEach { lazyPack -> addUnique(lazyPack.value.rules) }
        result
    }

    private val baseVersion by lazy { "${CuratedWords.PACK_VERSION}:${bundled.digest}" }

    private fun reservedBuiltInIds(): Set<String> = buildSet {
        addAll(MixReadPackIds.builtInOrder)
        addAll(VERTICAL_DOMAIN_PACK_IDS)
        addAll(MixReadCustomPackParser.RESERVED_PACK_IDS)
        addAll(bundled.packs.map { it.id })
        manifest.resources.mapNotNullTo(this) { it.packId }
    }

    /**
     * Synchronize optional local user wordpacks & replacement rules from `<filesDir>/mixread/packs/`.
     * Rebuilds the in-memory snapshot completely so deleted files are removed immediately.
     */
    fun loadExternalPacks(directory: File) {
        val nextPacks = linkedMapOf<String, DecodedWordPacks>()
        val nextMeta = linkedMapOf<String, WordPackMeta>()
        val nextEntryById = linkedMapOf<String, LexiconEntry>()
        val nextContextById = linkedMapOf<String, NarrativeContext>()
        val builtInIds = reservedBuiltInIds()

        if (directory.isDirectory) {
            val files = directory.listFiles { file ->
                val isGz = file.name.endsWith(".json.gz", ignoreCase = true)
                val maxLen = if (isGz) MAX_COMPRESSED_BYTES.toLong() else MAX_RAW_BYTES.toLong()
                file.isFile &&
                    (file.extension.equals("json", ignoreCase = true) || isGz) &&
                    file.length() in 1L..maxLen
            }?.sortedBy { it.name }.orEmpty()

            for (file in files) {
                runCatching {
                    val decoded = decode(readResourceOrFileBytes(file.name, file.readBytes()), isExternal = true)
                    for (meta in decoded.packs) {
                        if (meta.id in builtInIds) continue
                        val prefix = "${meta.id}:"
                        val packContexts = decoded.contexts.filterKeys { it.id.startsWith(prefix) }
                        val packRules = decoded.rules.filter { it.packId == meta.id || it.id.startsWith(prefix) }
                        if (packContexts.isEmpty() && packRules.isEmpty()) continue
                        val extMeta = meta.copy(isBuiltIn = false)
                        nextPacks[meta.id] = DecodedWordPacks(
                            contexts = packContexts,
                            digest = decoded.digest,
                            packs = listOf(extMeta),
                            rules = packRules,
                        )
                        nextMeta[meta.id] = extMeta
                        packContexts.forEach { (entry, ctx) ->
                            nextEntryById[entry.id] = entry
                            nextContextById[entry.id] = ctx
                        }
                    }
                }
            }
        }

        synchronized(externalLock) {
            val previous = externalSnapshot
            val signature = nextPacks.entries.joinToString(";") { "${it.key}=${it.value.digest}" }
            if (signature != previous.signature) {
                externalSnapshot = ExternalPackSnapshot(
                    packs = nextPacks,
                    meta = nextMeta,
                    entryById = nextEntryById,
                    contextById = nextContextById,
                    signature = signature,
                )
                mutableExternalRevision.value = mutableExternalRevision.value + 1
            }
        }
    }

    fun isExternalPack(packId: String): Boolean = externalSnapshot.meta.containsKey(packId)

    fun builtInSources(): Set<String> = builtInSourceSet

    /** All available BCP-47 language pairs, keeping `zh-en` first. */
    fun availableLanguagePairs(): List<String> {
        val pairs = linkedSetOf(MixReadPackIds.DEFAULT_LANGUAGE_PAIR)
        availablePacks(languagePair = null).forEach { pairs.add(it.languagePair) }
        return pairs.toList()
    }

    /** Resolve the BCP-47 TTS locale tag (e.g. `en-US`, `en-GB`, `ja-JP`) for any word or rule ID. */
    fun ttsLocaleForWordId(
        wordId: String,
        englishAccent: String = MixReadLocaleMapper.ACCENT_US,
    ): String {
        val prefix = wordId.substringBefore(':', missingDelimiterValue = "")
        if (prefix.isNotEmpty()) {
            externalSnapshot.meta[prefix]?.let {
                return MixReadLocaleMapper.toTtsLocale(it.targetLanguage, englishAccent)
            }
            optionalPacks[prefix]?.value?.packs?.firstOrNull()?.let {
                return MixReadLocaleMapper.toTtsLocale(it.targetLanguage, englishAccent)
            }
        }
        return MixReadLocaleMapper.toTtsLocale("en", englishAccent)
    }

    /** Descriptors for all selectable built-in and local packs (filtered by language pair when given). */
    fun availablePacks(languagePair: String? = null): List<WordPackMeta> {
        val builtInDescriptors = listOf(
            MixReadPackIds.CORE_NOVEL to Triple("小说核心", "自然叙事场景词与高频日常词，语境易猜。", listOf("general", "novel")),
            MixReadPackIds.EXAM_PRACTICE to Triple("四六级 · 考研进阶", "汇集全部 G4–G6 进阶与备考核心词汇（含原备考词包）。", listOf("exam", "general")),
            MixReadPackIds.NOVEL_DAILY to Triple("日常高频", "汇集 G1–G3 高频日常与基础叙事表达（含原日常词包）。", listOf("daily", "general")),
            MixReadPackIds.NOVEL_GENRE to Triple("题材高频 · 仙侠/科幻/悬疑", "硬科幻、仙侠古风与悬疑常见高频词汇。", listOf("genre", "general")),
            MixReadPackIds.OFFICE_TECH to Triple("职场与技术", "研发、软件架构、产品协作与现代职场高频词汇。", listOf("technical", "office")),
            PACK_DOMAIN_TECH to Triple("程序员 · 技术文档", "分布式系统、并发、架构、存储与可观测性高频技术文档词。", listOf("vertical", "tech", "engineering")),
            PACK_DOMAIN_ECOMMERCE to Triple("跨境电商 · 选品与运营", "选品卖点、履约物流、转化留存、关税合规与售后运营词。", listOf("vertical", "ecommerce", "business")),
            PACK_DOMAIN_ACADEMIC to Triple("留学 · 学术写作", "论文论证、实证方法、文献综述与学术写作高频高分词汇。", listOf("vertical", "academic", "writing")),
        )
        val builtIns = builtInDescriptors.mapNotNull { (packId, info) ->
            val items = builtInEntriesForPack(packId)
            if (items.isEmpty()) return@mapNotNull null
            val optMeta = optionalPacks[packId]?.value?.packs?.firstOrNull()
            WordPackMeta(
                id = packId,
                displayName = info.first,
                description = info.second,
                sourceLanguage = optMeta?.sourceLanguage ?: "zh",
                targetLanguage = optMeta?.targetLanguage ?: "en",
                tags = info.third,
                wordCount = items.size,
                isBuiltIn = true,
            )
        }
        val extraBuiltIns = optionalPacks.keys
            .filter { it !in builtInDescriptors.map { d -> d.first }.toSet() }
            .map { packId ->
                val decoded = optionalPacks.getValue(packId).value
                val meta = decoded.packs.firstOrNull()
                WordPackMeta(
                    id = packId,
                    displayName = meta?.displayName?.takeIf { it.isNotBlank() && it != packId }
                        ?: legacyOptionalDisplayName(packId),
                    description = meta?.description?.takeIf(String::isNotBlank)
                        ?: legacyOptionalDescription(packId),
                    sourceLanguage = meta?.sourceLanguage ?: "zh",
                    targetLanguage = meta?.targetLanguage ?: "en",
                    tags = meta?.tags?.ifEmpty { listOf("general") } ?: listOf("general"),
                    wordCount = decoded.contexts.size,
                    isBuiltIn = true,
                )
            }
        val externals = externalSnapshot.meta.values.sortedBy { it.id }.map { meta ->
            val ruleCount = externalSnapshot.packs[meta.id]?.rules?.size ?: meta.wordCount
            meta.copy(wordCount = ruleCount, isBuiltIn = false)
        }
        val all = builtIns + extraBuiltIns + externals
        if (languagePair.isNullOrBlank()) return all
        return all.filter { it.languagePair == languagePair }
    }

    /** Multi-pack entry list taking strict union across enabled packs (filtered by built-in G1–G6 tier bounds). */
    fun entriesForPacks(
        packIds: Collection<String>,
        languagePair: String = MixReadPackIds.DEFAULT_LANGUAGE_PAIR,
        vocabFloorTier: Int = VocabTier.MIN,
        vocabCeilingTier: Int = VocabTier.MAX,
    ): List<LexiconEntry> {
        val floor = VocabTier.coerce(vocabFloorTier)
        val ceiling = VocabTier.coerce(vocabCeilingTier).coerceAtLeast(floor)
        val active = MixReadPackIds.normalizePacks(packIds)
        val snap = externalSnapshot
        val seen = HashSet<String>()
        val result = ArrayList<LexiconEntry>()

        for (packId in active.sorted()) {
            val builtInItems = builtInEntriesForPack(packId)
            if (builtInItems.isNotEmpty()) {
                val packPair = optionalPacks[packId]?.value?.packs?.firstOrNull()?.languagePair
                    ?: MixReadPackIds.DEFAULT_LANGUAGE_PAIR
                if (packPair == languagePair) {
                    for (item in builtInItems) {
                        if (item.tier in floor..ceiling && seen.add(item.id)) {
                            result.add(item)
                        }
                    }
                }
                continue
            }
            val meta = snap.meta[packId] ?: continue
            if (meta.languagePair == languagePair) {
                snap.packs[packId]?.rules
                    ?.asSequence()
                    ?.filter { it.enabled && !it.isRegex }
                    ?.mapNotNull { snap.entryById[it.id] }
                    ?.forEach { if (seen.add(it.id)) result.add(it) }
            }
        }
        return result
    }

    /**
     * Unified rule list taking strict union across enabled packs for `MixReadChapterPlanner`.
     * Built-in entries obey `[vocabFloorTier..vocabCeilingTier]` (Krashen i+1 floor);
     * user-imported custom packs & replacement rules remain enabled unless explicitly disabled.
     */
    fun rulesForPacks(
        packIds: Collection<String>,
        languagePair: String = MixReadPackIds.DEFAULT_LANGUAGE_PAIR,
        vocabFloorTier: Int = VocabTier.MIN,
        vocabCeilingTier: Int = VocabTier.MAX,
    ): List<MixReadRule> {
        val floor = VocabTier.coerce(vocabFloorTier)
        val ceiling = VocabTier.coerce(vocabCeilingTier).coerceAtLeast(floor)
        val active = MixReadPackIds.normalizePacks(packIds)
        val snap = externalSnapshot
        val seen = HashSet<String>()
        val result = ArrayList<MixReadRule>()

        for (packId in active.sorted()) {
            val builtInRules = builtInRulesForPack(packId)
            if (builtInRules.isNotEmpty()) {
                val packPair = optionalPacks[packId]?.value?.packs?.firstOrNull()?.languagePair
                    ?: MixReadPackIds.DEFAULT_LANGUAGE_PAIR
                if (packPair == languagePair) {
                    for (rule in builtInRules) {
                        if (!rule.enabled) continue
                        if (rule.origin == MixReadRuleOrigin.BUILTIN && rule.tier !in floor..ceiling) {
                            continue
                        }
                        if (seen.add(rule.id)) result.add(rule)
                    }
                }
                continue
            }
            val meta = snap.meta[packId] ?: continue
            if (meta.languagePair == languagePair) {
                for (rule in snap.packs[packId]?.rules.orEmpty()) {
                    if (rule.enabled && seen.add(rule.id)) result.add(rule)
                }
            }
        }
        return result
    }

    /** Entries belonging to one UI pack bucket (deduped by ID, aligned with `availablePacks().wordCount`). */
    fun entriesForSinglePack(packId: String): List<LexiconEntry> {
        val builtInItems = builtInEntriesForPack(packId)
        if (builtInItems.isNotEmpty()) return builtInItems
        return externalSnapshot.packs[packId]?.contexts?.keys?.toList().orEmpty()
    }

    /** All rules (including regex rules for custom packs) belonging to one UI pack bucket. */
    fun rulesForSinglePack(packId: String): List<MixReadRule> {
        val builtInRules = builtInRulesForPack(packId)
        if (builtInRules.isNotEmpty()) return builtInRules
        return externalSnapshot.packs[packId]?.rules.orEmpty()
    }

    private fun builtInEntriesForPack(packId: String): List<LexiconEntry> {
        val items: Iterable<LexiconEntry> = when (packId) {
            MixReadPackIds.CORE_NOVEL -> curatedEntries.filter { it.domain == "general" } + bundled.contexts.keys
            MixReadPackIds.EXAM_PRACTICE ->
                optionalPacks[packId]?.value?.contexts?.keys.orEmpty() +
                    builtInEntries.filter { it.tier >= VocabTier.G4_CET4 }
            MixReadPackIds.NOVEL_DAILY ->
                optionalPacks[packId]?.value?.contexts?.keys.orEmpty() +
                    builtInEntries.filter { it.domain == "general" && it.tier in VocabTier.G1_FOUNDATION..VocabTier.G3_SENIOR }
            MixReadPackIds.OFFICE_TECH ->
                optionalPacks[packId]?.value?.contexts?.keys.orEmpty() +
                    curatedEntries.filter { it.domain == "technical" }
            MixReadPackIds.TECHNICAL -> curatedEntries.filter { it.domain == "technical" }
            else -> optionalPacks[packId]?.value?.contexts?.keys ?: return emptyList()
        }
        val seen = HashSet<String>()
        return items.filter { seen.add(it.id) }
    }

    private fun builtInRulesForPack(packId: String): List<MixReadRule> {
        val items: Iterable<MixReadRule> = when (packId) {
            MixReadPackIds.CORE_NOVEL -> builtInBaseRules.filter { it.domain == "general" }
            MixReadPackIds.EXAM_PRACTICE ->
                optionalPacks[packId]?.value?.rules.orEmpty() +
                    allBuiltInRules.filter { it.tier >= VocabTier.G4_CET4 }
            MixReadPackIds.NOVEL_DAILY ->
                optionalPacks[packId]?.value?.rules.orEmpty() +
                    allBuiltInRules.filter { it.domain == "general" && it.tier in VocabTier.G1_FOUNDATION..VocabTier.G3_SENIOR }
            MixReadPackIds.OFFICE_TECH ->
                optionalPacks[packId]?.value?.rules.orEmpty() +
                    curatedEntries.filter { it.domain == "technical" }.map { it.toMixReadRule() }
            MixReadPackIds.TECHNICAL -> curatedEntries.filter { it.domain == "technical" }.map { it.toMixReadRule() }
            else -> optionalPacks[packId]?.value?.rules ?: return emptyList()
        }
        val seen = HashSet<String>()
        return items.filter { seen.add(it.id) }
    }

    /** Map any [LexiconEntry] back to its UI pack bucket ID. */
    fun packIdFor(entry: LexiconEntry): String {
        val prefix = entry.id.substringBefore(':', missingDelimiterValue = "")
        return when {
            prefix.isNotEmpty() && optionalPacks.containsKey(prefix) -> prefix
            prefix.isNotEmpty() && externalSnapshot.packs.containsKey(prefix) -> prefix
            entry.domain == "technical" -> MixReadPackIds.TECHNICAL
            else -> MixReadPackIds.CORE_NOVEL
        }
    }

    fun includes(settings: MixReadSettings, entry: LexiconEntry): Boolean =
        packIdFor(entry) in settings.effectivePackIds

    fun version(settings: MixReadSettings): String {
        val active = settings.effectivePackIds.sorted()
        val snap = externalSnapshot
        val extraDigests = active.mapNotNull { packId ->
            optionalPacks[packId]?.value?.digest ?: snap.packs[packId]?.digest
        }
        val rev = mutableExternalRevision.value
        return buildString {
            append(baseVersion)
            append(':').append(settings.effectiveLanguagePair)
            append(':').append(active.joinToString(","))
            if (extraDigests.isNotEmpty()) append(':').append(extraDigests.joinToString(":"))
            if (rev > 0) append(":ext").append(rev)
        }
    }

    fun entriesFor(vocabulary: MixReadVocabulary): List<LexiconEntry> =
        (baseEntries + optionalPacks[vocabulary.id]?.value?.contexts?.keys.orEmpty())
            .filter { it.domain == vocabulary.domain }

    fun includes(vocabulary: MixReadVocabulary, entry: LexiconEntry): Boolean {
        val pack = entry.id.substringBefore(':', missingDelimiterValue = "")
        val extension = MixReadVocabulary.find(pack)?.takeIf { it.id in optionalPacks }
        return entry.domain == vocabulary.domain && (extension == null || extension == vocabulary)
    }

    fun contextFor(entry: LexiconEntry): NarrativeContext? = contextForId(entry.id)

    fun contextForId(wordId: String): NarrativeContext? =
        externalSnapshot.contextById[wordId] ?: builtInContextsById[wordId]

    fun manifestResourceFiles(): List<String> = manifest.resources.map { it.file }

    fun decode(bytes: ByteArray, isExternal: Boolean = false): DecodedWordPacks {
        require(bytes.size in 1..MAX_RAW_BYTES) { "Word packs must fit in 2 MiB" }
        val jsonText = MixReadGzipUtils.decodeUtf8Strict(bytes)
        val packs = jsonFormat.decodeFromString<List<WordPack>>(jsonText)
        require(packs.map { it.id }.distinct().size == packs.size) { "Duplicate word pack ID" }
        val packInfos = ArrayList<WordPackMeta>(packs.size)
        val contexts = linkedMapOf<LexiconEntry, NarrativeContext>()
        val allRules = ArrayList<MixReadRule>()
        val sidecar = if (!isExternal) tierSidecar else emptyMap()

        for (pack in packs) {
            require(pack.schemaVersion in 1..2 && pack.version > 0 && idPattern.matches(pack.id))
            if (pack.schemaVersion == 1) {
                require(pack.sourceLanguage == "zh" && pack.targetLanguage == "en") {
                    "WordPack schemaVersion=1 only supports zh→en"
                }
                require(pack.domain == "general" || pack.domain == "technical")
            } else {
                require(bcp47Pattern.matches(pack.sourceLanguage) && bcp47Pattern.matches(pack.targetLanguage))
                require(pack.sourceLanguage != pack.targetLanguage)
                require(pack.domain.isNotBlank() && pack.domain.length <= 48)
            }
            require(pack.entries.isNotEmpty() || pack.rules.isNotEmpty())
            val combinedIds = pack.entries.map { it.id } + pack.rules.map { it.id }
            require(combinedIds.distinct().size == combinedIds.size)

            fun ingest(entry: PackEntry, isRuleSection: Boolean) {
                require(idPattern.matches(entry.id) && entry.level in 1..4)
                val maxSourceLen = if (entry.isRegex) MixReadRegexSafety.MAX_REGEX_LENGTH else 80
                val maxTargetLen = if (isExternal || pack.schemaVersion >= 2) 120 else 80
                require(entry.source.length in 1..maxSourceLen && entry.source == entry.source.trim() && entry.source.none(Char::isISOControl))
                require(entry.target.length in 1..maxTargetLen && entry.target == entry.target.trim() && entry.target.none(Char::isISOControl))
                val effectiveMeaning = (entry.gloss.ifEmpty { entry.meaning }).ifEmpty { entry.source }
                val effectivePhonetic = entry.reading.ifEmpty { entry.phonetic }
                val effectivePos = entry.partOfSpeech.ifEmpty { if (isRuleSection) "规则" else "词" }
                val effectiveIpaUk = entry.ipaUk?.trim()?.takeIf { it.isNotEmpty() }
                require(effectiveMeaning.length in 1..120 && effectiveMeaning.none(Char::isISOControl))
                require(effectivePos.length in 1..80 && effectivePos.none(Char::isISOControl))
                require(effectivePhonetic.length <= 80 && effectivePhonetic.none(Char::isISOControl))
                if (effectiveIpaUk != null) {
                    require(effectiveIpaUk.length <= 80 && effectiveIpaUk.none(Char::isISOControl))
                }
                if (entry.isRegex) {
                    require(pack.schemaVersion >= 2 && MixReadRegexSafety.validate(entry.source) == null) {
                        "Unsafe or invalid regex rule: ${entry.id}"
                    }
                }
                val wordId = "${pack.id}:${entry.id}"
                val rawTier = entry.tier ?: sidecar[wordId] ?: sidecar[entry.id]
                val effectiveTier = if (rawTier != null) {
                    require(rawTier in VocabTier.MIN..VocabTier.MAX) {
                        "Invalid tier $rawTier for $wordId (expected 1..6)"
                    }
                    rawTier
                } else {
                    VocabTier.defaultTierForLevel(entry.level)
                }
                val context = parseContext(pack, entry)
                val lexiconEntry = LexiconEntry(
                    id = wordId,
                    source = entry.source,
                    target = entry.target,
                    reading = effectivePhonetic,
                    ipaUk = effectiveIpaUk,
                    meaning = effectiveMeaning,
                    pos = effectivePos,
                    level = entry.level,
                    tier = effectiveTier,
                    domain = pack.domain,
                    packId = pack.id,
                    context = entry.context,
                    blockBefore = entry.blockBefore,
                    blockAfter = entry.blockAfter,
                    before = entry.before,
                    after = entry.after,
                )
                contexts[lexiconEntry] = context
                val origin = when {
                    !isExternal -> MixReadRuleOrigin.BUILTIN
                    isRuleSection || entry.isRegex -> MixReadRuleOrigin.USER_RULE
                    else -> MixReadRuleOrigin.USER_PACK
                }
                val priority = entry.priority ?: when (origin) {
                    MixReadRuleOrigin.BUILTIN -> MixReadRule.DEFAULT_BUILTIN_PRIORITY
                    MixReadRuleOrigin.USER_PACK -> MixReadRule.DEFAULT_USER_PACK_PRIORITY
                    MixReadRuleOrigin.USER_RULE -> MixReadRule.DEFAULT_USER_RULE_PRIORITY
                }
                allRules += MixReadRule(
                    id = wordId,
                    source = entry.source,
                    target = entry.target,
                    reading = effectivePhonetic.takeIf { it.isNotEmpty() },
                    ipaUk = effectiveIpaUk,
                    gloss = effectiveMeaning.takeIf { it.isNotEmpty() },
                    priority = priority,
                    isRegex = entry.isRegex,
                    enabled = entry.enabled,
                    lang = pack.targetLanguage,
                    sourceLang = pack.sourceLanguage,
                    packId = pack.id,
                    origin = origin,
                    level = entry.level,
                    tier = effectiveTier,
                    pos = effectivePos,
                    domain = pack.domain,
                    blockBefore = entry.blockBefore,
                    blockAfter = entry.blockAfter,
                    before = entry.before,
                    after = entry.after,
                    context = entry.context,
                    unconstrained = isExternal && entry.context == "word-boundary" && entry.blockBefore.isEmpty() && entry.blockAfter.isEmpty(),
                )
            }

            pack.entries.forEach { ingest(it, isRuleSection = false) }
            pack.rules.forEach { ingest(it, isRuleSection = true) }

            packInfos += WordPackMeta(
                id = pack.id,
                displayName = pack.displayName.ifBlank { pack.id },
                description = pack.description,
                sourceLanguage = pack.sourceLanguage,
                targetLanguage = pack.targetLanguage,
                tags = pack.tags.ifEmpty { listOf(pack.domain) },
                wordCount = pack.entries.size + pack.rules.size,
                isBuiltIn = !isExternal,
                ruleCount = pack.rules.size,
            )
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return DecodedWordPacks(contexts, digest, packInfos, allRules)
    }

    private fun legacyOptionalDisplayName(packId: String): String = when (packId) {
        MixReadPackIds.NOVEL_DAILY -> "小说日常"
        MixReadPackIds.EXAM_PRACTICE -> "四六级备考"
        MixReadPackIds.NOVEL_GENRE -> "题材高频"
        MixReadPackIds.OFFICE_TECH -> "职场科技"
        PACK_DOMAIN_TECH -> "程序员 · 技术文档"
        PACK_DOMAIN_ECOMMERCE -> "跨境电商 · 选品与运营"
        PACK_DOMAIN_ACADEMIC -> "留学 · 学术写作"
        else -> packId
    }

    private fun legacyOptionalDescription(packId: String): String = when (packId) {
        MixReadPackIds.NOVEL_DAILY -> "常见物件与生活动作短语，丰富小说表达。"
        MixReadPackIds.EXAM_PRACTICE -> "常见备考抽象名词及自然小说语境搭配。"
        MixReadPackIds.NOVEL_GENRE -> "硬科幻、仙侠与悬疑常见高频词汇。"
        MixReadPackIds.OFFICE_TECH -> "研发、软件与现代职场高频词汇。"
        PACK_DOMAIN_TECH -> "分布式系统、并发、架构、存储与可观测性高频技术文档词。"
        PACK_DOMAIN_ECOMMERCE -> "选品卖点、履约物流、转化留存、关税合规与售后运营词。"
        PACK_DOMAIN_ACADEMIC -> "论文论证、实证方法、文献综述与学术写作高频高分词汇。"
        else -> ""
    }

    private fun loadManifest(): WordPackManifest = runCatching {
        javaClass.getResourceAsStream("/mixread/manifest.json")?.use { stream ->
            val raw = MixReadGzipUtils.readBoundedStream(stream, MAX_RAW_BYTES)
            jsonFormat.decodeFromString<WordPackManifest>(MixReadGzipUtils.decodeUtf8Strict(raw))
        }
    }.getOrNull() ?: WordPackManifest()

    private fun loadTierSidecar(): Map<String, Int> = runCatching {
        javaClass.getResourceAsStream("/mixread/tier-map.json")?.use { stream ->
            val raw = MixReadGzipUtils.readBoundedStream(stream, MAX_RAW_BYTES)
            val parsed = jsonFormat.decodeFromString<Map<String, Int>>(MixReadGzipUtils.decodeUtf8Strict(raw))
            parsed.filterValues { it in VocabTier.MIN..VocabTier.MAX }
        }
    }.getOrNull().orEmpty()

    private fun load(nameOrFile: String): DecodedWordPacks {
        val candidates = if (nameOrFile.endsWith(".json", ignoreCase = true) ||
            nameOrFile.endsWith(".json.gz", ignoreCase = true)
        ) {
            listOf(nameOrFile)
        } else {
            listOf("$nameOrFile.json", "$nameOrFile.json.gz")
        }
        for (candidate in candidates) {
            val stream = javaClass.getResourceAsStream("/mixread/$candidate") ?: continue
            return stream.use { input ->
                val maxRead = if (candidate.endsWith(".gz", ignoreCase = true)) MAX_COMPRESSED_BYTES else MAX_RAW_BYTES
                val raw = MixReadGzipUtils.readBoundedStream(input, maxRead)
                decode(readResourceOrFileBytes(candidate, raw), isExternal = false)
            }
        }
        error("Missing bundled wordpack resource /mixread/$nameOrFile")
    }

    private fun readResourceOrFileBytes(fileName: String, raw: ByteArray): ByteArray =
        if (MixReadGzipUtils.isGzip(raw) || fileName.endsWith(".gz", ignoreCase = true)) {
            MixReadGzipUtils.decompressBounded(
                raw,
                maxCompressedBytes = MAX_COMPRESSED_BYTES,
                maxDecompressedBytes = MAX_RAW_BYTES,
            )
        } else {
            raw
        }

    private fun mergeDecoded(parts: List<DecodedWordPacks>): DecodedWordPacks {
        if (parts.size == 1) return parts.single()
        val contexts = linkedMapOf<LexiconEntry, NarrativeContext>()
        val packs = mutableListOf<WordPackMeta>()
        val rules = mutableListOf<MixReadRule>()
        parts.forEach {
            contexts.putAll(it.contexts)
            packs += it.packs
            rules += it.rules
        }
        val digest = parts.joinToString(":") { it.digest }
        return DecodedWordPacks(contexts, digest, packs, rules)
    }

    private val idPattern = Regex("[a-z0-9][a-z0-9-]{0,47}")
    private val bcp47Pattern = Regex("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*")

    private fun parseContext(pack: WordPack, entry: PackEntry): NarrativeContext = when (entry.context) {
        "completed-action" -> {
            require(pack.domain == "general" && entry.level >= 3 && entry.partOfSpeech == "短语")
            require(entry.before.isEmpty() && entry.after.isEmpty())
            NarrativeContext.PastAction
        }
        "anchored" -> {
            require(listOf(entry.before, entry.after).all { anchors ->
                anchors.size in 1..16 && anchors.all {
                    it.isNotBlank() && it.length <= 20 && it.none(Char::isISOControl)
                }
            })
            NarrativeContext.Anchored(entry.before, entry.after)
        }
        "noun" -> {
            require(pack.schemaVersion >= 2)
            require(entry.classifiers.isNotEmpty() || entry.anchors.isNotEmpty() || entry.location)
            NarrativeContext.Noun(entry.classifiers, entry.anchors, entry.location, entry.afterModifier)
        }
        "one-item" -> {
            require(pack.schemaVersion >= 2)
            NarrativeContext.OneItem
        }
        "modifier" -> {
            require(pack.schemaVersion >= 2 && entry.heads.isNotEmpty())
            NarrativeContext.Modifier(entry.heads)
        }
        "quality" -> {
            require(pack.schemaVersion >= 2)
            NarrativeContext.Quality
        }
        "manner" -> {
            require(pack.schemaVersion >= 2 && entry.actions.isNotEmpty())
            NarrativeContext.Manner(entry.actions)
        }
        "word-boundary" -> {
            require(pack.schemaVersion >= 2)
            NarrativeContext.WordBoundary(entry.blockBefore, entry.blockAfter)
        }
        else -> error("Unknown word context ${entry.context}")
    }

    private data class ExternalPackSnapshot(
        val packs: Map<String, DecodedWordPacks> = emptyMap(),
        val meta: Map<String, WordPackMeta> = emptyMap(),
        val entryById: Map<String, LexiconEntry> = emptyMap(),
        val contextById: Map<String, NarrativeContext> = emptyMap(),
        val signature: String = "",
    )
}

@Serializable
private data class WordPackManifest(
    val manifestVersion: Int = 1,
    val resources: List<ManifestResource> = emptyList(),
)

@Serializable
private data class ManifestResource(
    val file: String,
    val bundle: String = "optional",
    val packId: String? = null,
)

@Serializable
private data class WordPack(
    val schemaVersion: Int,
    val id: String,
    val version: Int,
    val sourceLanguage: String,
    val targetLanguage: String,
    val domain: String = "general",
    val displayName: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val entries: List<PackEntry> = emptyList(),
    val rules: List<PackEntry> = emptyList(),
)

@Serializable
private data class PackEntry(
    val id: String,
    val source: String,
    val target: String,
    val level: Int = 1,
    val tier: Int? = null,
    val partOfSpeech: String = "",
    val meaning: String = "",
    val context: String = "word-boundary",
    val phonetic: String = "",
    val reading: String = "",
    val ipaUk: String? = null,
    val gloss: String = "",
    val priority: Int? = null,
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
    val before: List<String> = emptyList(),
    val after: List<String> = emptyList(),
    val classifiers: List<String> = emptyList(),
    val anchors: List<String> = emptyList(),
    val location: Boolean = false,
    val afterModifier: Boolean = true,
    val heads: List<String> = emptyList(),
    val actions: List<String> = emptyList(),
    val blockBefore: List<String> = emptyList(),
    val blockAfter: List<String> = emptyList(),
)
