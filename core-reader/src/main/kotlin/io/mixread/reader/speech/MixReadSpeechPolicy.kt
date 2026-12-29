package io.mixread.reader.speech

import java.util.Locale

internal const val DEFAULT_SPEECH_LOCALE_TAG = "en-US"
internal const val PRONUNCIATION_ASSET_ROOT = "mixread/pronunciation"

private val ASSET_SLUG_SEPARATOR = Regex("[^a-z0-9]+")
private val SAFE_LOCALE_KEY = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
private val BUNDLED_ASSET_LOCALE_KEYS = setOf("en-us", "en-gb")

internal data class SpeechLocaleParts(
    val localeKey: String,
    val language: String,
    val country: String,
    val script: String,
    val languageTag: String,
)

/** Converts an English term into the deterministic MP3 filename stem used by Piper assets. */
internal fun mixReadPronunciationSlug(term: String): String =
    term.lowercase(Locale.ROOT).replace(ASSET_SLUG_SEPARATOR, "-").trim('-')

/** Normalizes a BCP-47 locale tag into a stable lowercase hyphenated cache key. */
internal fun normalizePronunciationLocaleKey(targetLocale: String): String =
    targetLocale.trim().replace('_', '-').lowercase(Locale.ROOT).ifEmpty { "en-us" }

/**
 * Returns the single allowed bundled MP3 asset path for [word] and [targetLocale], or `null`
 * when the locale must go straight to offline system TTS.
 *
 * Isolation rules:
 * - `en-US` checks only `mixread/pronunciation/en-us/<slug>.mp3`.
 * - `en-GB` checks only `mixread/pronunciation/en-gb/<slug>.mp3` and never falls back to `en-us`.
 * - Bare `en`, other English regions, and non-English locales (`ja-JP`, `ko-KR`, etc.) return `null`.
 */
internal fun mixReadPronunciationAssetPath(
    word: String,
    targetLocale: String = DEFAULT_SPEECH_LOCALE_TAG,
): String? {
    val slug = mixReadPronunciationSlug(word)
    if (slug.isEmpty()) return null
    val localeKey = normalizePronunciationLocaleKey(targetLocale)
    if (localeKey !in BUNDLED_ASSET_LOCALE_KEYS || !SAFE_LOCALE_KEY.matches(localeKey)) return null
    return "$PRONUNCIATION_ASSET_ROOT/$localeKey/$slug.mp3"
}

/** Exposes the strictly isolated candidate list (at most one accent-matched path). */
internal fun mixReadPronunciationAssetCandidates(
    word: String,
    targetLocale: String = DEFAULT_SPEECH_LOCALE_TAG,
): List<String> = listOfNotNull(mixReadPronunciationAssetPath(word, targetLocale))

/** Parses a BCP-47 locale tag into normalized parts, falling back to `en-US` if blank/invalid. */
internal fun parseSpeechLocaleParts(targetLocale: String): SpeechLocaleParts {
    val sanitized = targetLocale.trim().replace('_', '-')
    val parsed = Locale.forLanguageTag(sanitized)
    val locale = if (parsed.language.isNotBlank()) parsed else Locale.US
    val localeKey = if (parsed.language.isNotBlank()) {
        normalizePronunciationLocaleKey(sanitized)
    } else {
        "en-us"
    }
    return SpeechLocaleParts(
        localeKey = localeKey,
        language = locale.language,
        country = locale.country,
        script = locale.script,
        languageTag = locale.toLanguageTag(),
    )
}

/**
 * Pure quiet-mode gate for night eye-care mode:
 * automatic playback is muted when [quietMode] is enabled, while explicit user taps still play.
 */
internal fun shouldSuppressSpeech(quietMode: Boolean, userInitiated: Boolean): Boolean =
    quietMode && !userInitiated

/**
 * Pure offline voice selector:
 * 1. Rejects network-required and uninstalled voices.
 * 2. Restricts candidates strictly to [targetLanguage] (never crosses languages).
 * 3. Prefers exact script+country, then exact country, then exact script.
 * 4. Otherwise falls back to the highest-quality, lowest-latency offline voice of [targetLanguage].
 */
internal fun <T> pickPreferredOfflineVoice(
    voices: Iterable<T>,
    targetLanguage: String,
    targetCountry: String,
    targetScript: String = "",
    languageOf: (T) -> String,
    countryOf: (T) -> String,
    scriptOf: (T) -> String = { "" },
    isNetworkRequired: (T) -> Boolean = { false },
    isNotInstalled: (T) -> Boolean = { false },
    qualityOf: (T) -> Int,
    latencyOf: (T) -> Int,
): T? {
    val sameLangOffline = voices.filter { candidate ->
        !isNetworkRequired(candidate) &&
            !isNotInstalled(candidate) &&
            languageOf(candidate).equals(targetLanguage, ignoreCase = true)
    }
    if (sameLangOffline.isEmpty()) return null

    val rank = compareByDescending<T> { qualityOf(it) }.thenBy { latencyOf(it) }
    val hasCountry = targetCountry.isNotBlank()
    val hasScript = targetScript.isNotBlank()

    if (hasCountry && hasScript) {
        sameLangOffline
            .filter {
                scriptOf(it).equals(targetScript, ignoreCase = true) &&
                    countryOf(it).equals(targetCountry, ignoreCase = true)
            }
            .sortedWith(rank)
            .firstOrNull()
            ?.let { return it }
    }
    if (hasCountry) {
        sameLangOffline
            .filter { countryOf(it).equals(targetCountry, ignoreCase = true) }
            .sortedWith(rank)
            .firstOrNull()
            ?.let { return it }
    }
    if (hasScript) {
        sameLangOffline
            .filter { scriptOf(it).equals(targetScript, ignoreCase = true) }
            .sortedWith(rank)
            .firstOrNull()
            ?.let { return it }
    }
    return sameLangOffline.sortedWith(rank).firstOrNull()
}

internal sealed interface VoiceLookupResult<out V> {
    data class Resolved<V>(val voice: V?) : VoiceLookupResult<V>
    data object TransientError : VoiceLookupResult<Nothing>
}

/**
 * Per-locale offline voice cache keyed by the full normalized BCP-47 `localeKey`.
 * Caches confirmed hits and confirmed misses (`Resolved(null)`), but never caches transient errors.
 */
internal class OfflineVoiceCache<V> {
    private val entries = mutableMapOf<String, V?>()

    fun getOrResolve(localeKey: String, resolver: () -> VoiceLookupResult<V>): V? {
        if (entries.containsKey(localeKey)) {
            return entries[localeKey]
        }
        return when (val result = resolver()) {
            is VoiceLookupResult.Resolved -> {
                entries[localeKey] = result.voice
                result.voice
            }

            VoiceLookupResult.TransientError -> null
        }
    }

    fun remove(localeKey: String) {
        entries.remove(localeKey)
    }

    fun clear() {
        entries.clear()
    }

    fun size(): Int = entries.size
}
