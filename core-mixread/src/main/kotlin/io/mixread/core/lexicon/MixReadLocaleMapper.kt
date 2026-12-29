package io.mixread.core.lexicon

import java.util.Locale

/**
 * BCP-47 locale mapper and en-US / en-GB dual-accent router.
 * Accent normalization ONLY affects English (`en` / `en-*`); non-English languages
 * such as `ja`, `ko`, `fr`, `de`, `es` are never altered by the English accent setting.
 */
object MixReadLocaleMapper {
    private val defaultRegionByLanguage = mapOf(
        "en" to "en-US",
        "ja" to "ja-JP",
        "ko" to "ko-KR",
        "fr" to "fr-FR",
        "de" to "de-DE",
        "es" to "es-ES",
        "it" to "it-IT",
        "pt" to "pt-BR",
        "ru" to "ru-RU",
        "zh" to "zh-CN",
    )

    const val ACCENT_US = "en-US"
    const val ACCENT_UK = "en-GB"

    val presetTargetLanguages: List<Pair<String, String>> = listOf(
        "ja" to "日语 (ja)",
        "en" to "英语 (en)",
        "ko" to "韩语 (ko)",
        "fr" to "法语 (fr)",
        "es" to "西语 (es)",
        "de" to "德语 (de)",
    )

    fun normalizeEnglishAccent(raw: String?): String {
        val cleaned = raw?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        return if (cleaned == "en-gb" || cleaned == "en-uk" || cleaned == "uk" || cleaned == "gb") {
            ACCENT_UK
        } else {
            ACCENT_US
        }
    }

    fun toTtsLocale(targetLanguage: String, englishAccent: String = ACCENT_US): String {
        val normalizedAccent = normalizeEnglishAccent(englishAccent)
        val cleaned = targetLanguage.trim().replace('_', '-')
        if (cleaned.isEmpty()) return normalizedAccent
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower == "en" || lower.startsWith("en-")) return normalizedAccent
        if ('-' in cleaned) return cleaned
        return defaultRegionByLanguage[lower] ?: cleaned
    }

    fun targetLanguageOfPair(languagePair: String): String =
        languagePair.substringAfter('-', missingDelimiterValue = "en").trim().ifEmpty { "en" }

    fun isChineseToEnglishPair(languagePair: String?): Boolean {
        val cleaned = languagePair?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        if (cleaned.isEmpty()) return true
        return CHINESE_TO_ENGLISH_PAIR_REGEX.matches(cleaned)
    }

    private val CHINESE_TO_ENGLISH_PAIR_REGEX =
        Regex("^zh(?:-(?:hans|hant|[a-z]{2}))?-en(?:-[a-z0-9]+)*$")

    fun displayLabelForPair(languagePair: String): String {
        val src = languagePair.substringBefore('-', missingDelimiterValue = "zh").lowercase(Locale.ROOT)
        val tgt = targetLanguageOfPair(languagePair).lowercase(Locale.ROOT)
        val tgtName = when (tgt) {
            "en" -> "英语"
            "ja" -> "日语"
            "ko" -> "韩语"
            "fr" -> "法语"
            "de" -> "德语"
            "es" -> "西语"
            else -> tgt.uppercase(Locale.ROOT)
        }
        return if (src == "zh") "中 → $tgtName" else "$src → $tgt"
    }
}
