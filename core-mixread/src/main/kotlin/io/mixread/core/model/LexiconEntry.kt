package io.mixread.core.model

import java.util.Locale

/** Source precedence bucket; higher [rank] wins ties after priority and match length. */
enum class MixReadRuleOrigin(val rank: Int) {
    BUILTIN(0),
    USER_PACK(1),
    USER_RULE(2),
}

/** Quote-handling mode for chapter planning (R16 density calibration). */
enum class QuotePolicy {
    /** Block all quoted speech/titles (ideal for d=1 gentle onboarding). */
    BLOCK_ALL,

    /** Always guard book titles (`《》`/`〈〉`) and short quotes (≤6 chars), while unlocking longer dialogue. */
    TITLE_AND_SHORT_6,
}

/** Six-stage natural vocabulary proficiency ladder (G1–G6) for Krashen i+1 floor filtering. */
object VocabTier {
    const val MIN = 1
    const val MAX = 6

    const val G1_FOUNDATION = 1
    const val G2_JUNIOR = 2
    const val G3_SENIOR = 3
    const val G4_CET4 = 4
    const val G5_CET6_KAOYAN = 5
    const val G6_IELTS_PRO = 6

    // Preset user-facing "my starting level" floor options.
    const val FLOOR_FROM_BASIC = G1_FOUNDATION
    const val FLOOR_HIGH_SCHOOL_READY = G3_SENIOR
    const val FLOOR_CET4_READY = G4_CET4
    const val FLOOR_CET6_READY = G5_CET6_KAOYAN

    fun coerce(raw: Int): Int = raw.coerceIn(MIN, MAX)

    fun defaultTierForLevel(level: Int): Int = when (level.coerceIn(1, 4)) {
        1 -> G1_FOUNDATION
        2 -> G2_JUNIOR
        3 -> G3_SENIOR
        else -> G4_CET4
    }

    fun shortLabelZh(tier: Int): String = when (coerce(tier)) {
        G1_FOUNDATION -> "G1 基础"
        G2_JUNIOR -> "G2 初中"
        G3_SENIOR -> "G3 高中"
        G4_CET4 -> "G4 四级"
        G5_CET6_KAOYAN -> "G5 六级/考研"
        else -> "G6 进阶/专业"
    }

    fun floorPresetLabelZh(floorTier: Int): String = when (coerce(floorTier)) {
        G1_FOUNDATION, G2_JUNIOR -> "从基础开始"
        G3_SENIOR -> "高中已稳"
        G4_CET4 -> "四级已稳"
        else -> "六级已稳"
    }
}

/** BCP-47 source-to-target language pair (e.g. `zh-en`, `zh-ja`). */
data class MixReadLanguagePair(
    val sourceLanguage: String,
    val targetLanguage: String,
) {
    init {
        require(sourceLanguage.isNotBlank()) { "sourceLanguage must not be blank" }
        require(targetLanguage.isNotBlank()) { "targetLanguage must not be blank" }
        require(!sourceLanguage.equals(targetLanguage, ignoreCase = true)) {
            "sourceLanguage and targetLanguage must differ ($sourceLanguage)"
        }
    }

    val code: String
        get() = "${sourceLanguage.trim()}-${targetLanguage.trim()}"

    override fun toString(): String = code

    companion object {
        val ZH_EN = MixReadLanguagePair("zh", "en")
        val ZH_JA = MixReadLanguagePair("zh", "ja")

        fun parse(raw: String?): MixReadLanguagePair {
            val cleaned = raw?.trim().orEmpty()
            if ('-' !in cleaned) return ZH_EN
            val src = cleaned.substringBefore('-').trim().lowercase(Locale.ROOT)
            val tgt = cleaned.substringAfter('-').trim()
            if (src.isEmpty() || tgt.isEmpty() || src.equals(tgt, ignoreCase = true)) {
                return ZH_EN
            }
            return MixReadLanguagePair(src, tgt)
        }
    }
}

/** Metadata describing a built-in or externally imported word/rule pack. */
data class WordPackMeta(
    val id: String,
    val displayName: String,
    val description: String = "",
    val sourceLanguage: String = "zh",
    val targetLanguage: String = "en",
    val tags: List<String> = emptyList(),
    val wordCount: Int = 0,
    val isBuiltIn: Boolean = true,
    val ruleCount: Int = 0,
) {
    val languagePair: String get() = "$sourceLanguage-$targetLanguage"
}

/** Guarded narrative context descriptor attached to built-in and v2 lexical entries. */
sealed interface NarrativeContext {
    data class Noun(
        val classifiers: List<String>,
        val anchors: List<String>,
        val location: Boolean,
        val afterModifier: Boolean,
    ) : NarrativeContext

    data object OneItem : NarrativeContext
    data class Modifier(val heads: List<String>) : NarrativeContext
    data object Quality : NarrativeContext
    data class Manner(val actions: List<String>) : NarrativeContext
    data object PastAction : NarrativeContext
    data class Anchored(val before: List<String>, val after: List<String>) : NarrativeContext
    data class WordBoundary(
        val blockBefore: List<String> = emptyList(),
        val blockAfter: List<String> = emptyList(),
    ) : NarrativeContext
}

/**
 * Unified, immutable lexicon entry compatible with all 267 legacy immutable word IDs,
 * R16 6-stage [tier] grading (`1..6`), optional UK RP IPA ([ipaUk]), and multilingual packs.
 */
data class LexiconEntry(
    val id: String,
    val source: String,
    val target: String,
    val reading: String = "",
    val ipaUk: String? = null,
    val meaning: String = source,
    val pos: String = "",
    val level: Int = 1,
    val tier: Int = VocabTier.defaultTierForLevel(level),
    val domain: String = "general",
    val packId: String = "",
    val context: String = "word-boundary",
    val blockBefore: List<String> = emptyList(),
    val blockAfter: List<String> = emptyList(),
    val before: List<String> = emptyList(),
    val after: List<String> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "LexiconEntry id must not be blank" }
        require(source.isNotEmpty()) { "LexiconEntry source must not be empty" }
        require(target.isNotEmpty()) { "LexiconEntry target must not be empty" }
        require(level in 1..4) { "LexiconEntry level must be 1..4 (got $level for $id)" }
        require(tier in VocabTier.MIN..VocabTier.MAX) {
            "LexiconEntry tier must be 1..6 (got $tier for $id)"
        }
    }

    val effectivePackId: String
        get() = packId.ifBlank {
            id.substringBefore(':', missingDelimiterValue = if (domain == "technical") MixReadPackIds.TECHNICAL else MixReadPackIds.CORE_NOVEL)
        }

    fun toMixReadRule(
        packId: String = effectivePackId,
        lang: String = "en",
        sourceLang: String = "zh",
        origin: MixReadRuleOrigin = MixReadRuleOrigin.BUILTIN,
        priority: Int = when (origin) {
            MixReadRuleOrigin.BUILTIN -> MixReadRule.DEFAULT_BUILTIN_PRIORITY
            MixReadRuleOrigin.USER_PACK -> MixReadRule.DEFAULT_USER_PACK_PRIORITY
            MixReadRuleOrigin.USER_RULE -> MixReadRule.DEFAULT_USER_RULE_PRIORITY
        },
        enabled: Boolean = true,
        isRegex: Boolean = false,
        unconstrained: Boolean = false,
    ): MixReadRule = MixReadRule(
        id = id,
        source = source,
        target = target,
        reading = reading.takeIf { it.isNotEmpty() },
        ipaUk = ipaUk?.takeIf { it.isNotBlank() },
        gloss = meaning.takeIf { it.isNotEmpty() },
        priority = priority,
        isRegex = isRegex,
        enabled = enabled,
        lang = lang,
        sourceLang = sourceLang,
        packId = packId,
        origin = origin,
        level = level,
        tier = tier,
        pos = pos,
        domain = domain,
        blockBefore = blockBefore,
        blockAfter = blockAfter,
        before = before,
        after = after,
        context = context,
        unconstrained = unconstrained,
    )
}

/**
 * Unified, immutable multilingual replacement rule shared by built-in wordpacks,
 * custom imported wordpacks, and user replacement rules.
 */
data class MixReadRule(
    val id: String,
    val source: String,
    val target: String,
    val reading: String? = null,
    val ipaUk: String? = null,
    val gloss: String? = null,
    val priority: Int = 0,
    val isRegex: Boolean = false,
    val enabled: Boolean = true,
    val lang: String = "en",
    val sourceLang: String = "zh",
    val packId: String = "",
    val origin: MixReadRuleOrigin = MixReadRuleOrigin.BUILTIN,
    val level: Int = 1,
    val tier: Int = VocabTier.defaultTierForLevel(level),
    val pos: String = "",
    val domain: String = "general",
    val blockBefore: List<String> = emptyList(),
    val blockAfter: List<String> = emptyList(),
    val before: List<String> = emptyList(),
    val after: List<String> = emptyList(),
    val context: String = "word-boundary",
    /** Optional per-rule switch: when true, bypasses built-in narrative context guards. */
    val unconstrained: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Rule ID must not be blank" }
        require(source.isNotEmpty()) { "Rule source must not be empty" }
        require(target.isNotEmpty()) { "Rule target must not be empty" }
        require(level in 1..4) { "Rule level must be 1..4" }
        require(tier in VocabTier.MIN..VocabTier.MAX) { "Rule tier must be 1..6" }
    }

    val languagePair: String
        get() = "${sourceLang.trim().ifEmpty { "zh" }}-${lang.trim().ifEmpty { "en" }}"

    val effectivePackId: String
        get() = packId.ifBlank { id.substringBefore(':', missingDelimiterValue = MixReadPackIds.CORE_NOVEL) }

    fun toLexiconEntry(): LexiconEntry = LexiconEntry(
        id = id,
        source = source,
        target = target,
        reading = reading.orEmpty(),
        ipaUk = ipaUk,
        meaning = gloss?.takeIf { it.isNotBlank() } ?: source,
        pos = pos.ifBlank { if (isRegex) "规则" else "n." },
        level = level,
        tier = tier,
        domain = domain.ifBlank { "general" },
        packId = effectivePackId,
        context = context,
        blockBefore = blockBefore,
        blockAfter = blockAfter,
        before = before,
        after = after,
    )

    companion object {
        const val DEFAULT_BUILTIN_PRIORITY = 0
        const val DEFAULT_USER_PACK_PRIORITY = 10
        const val DEFAULT_USER_RULE_PRIORITY = 100
    }
}
