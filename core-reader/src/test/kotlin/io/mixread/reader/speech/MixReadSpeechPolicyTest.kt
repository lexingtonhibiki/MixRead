package io.mixread.reader.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadSpeechPolicyTest {

    private data class FakeVoice(
        val name: String,
        val language: String,
        val country: String = "",
        val script: String = "",
        val quality: Int = 300,
        val latency: Int = 300,
        val networkRequired: Boolean = false,
        val notInstalled: Boolean = false,
    )

    private fun selectVoice(
        voices: List<FakeVoice>,
        targetLocale: String,
    ): FakeVoice? {
        val parts = parseSpeechLocaleParts(targetLocale)
        return pickPreferredOfflineVoice(
            voices = voices,
            targetLanguage = parts.language,
            targetCountry = parts.country,
            targetScript = parts.script,
            languageOf = { it.language },
            countryOf = { it.country },
            scriptOf = { it.script },
            isNetworkRequired = { it.networkRequired },
            isNotInstalled = { it.notInstalled },
            qualityOf = { it.quality },
            latencyOf = { it.latency },
        )
    }

    @Test
    fun slugNormalizesCaseWhitespacePunctuationAndDigits() {
        assertEquals("bitter-cold", mixReadPronunciationSlug("Bitter Cold"))
        assertEquals("take-your-time", mixReadPronunciationSlug("  Take, your... TIME!  "))
        assertEquals("don-t", mixReadPronunciationSlug("don't"))
        assertEquals("level-2", mixReadPronunciationSlug("Level_2"))
        assertEquals("", mixReadPronunciationSlug("   "))
        assertEquals("", mixReadPronunciationSlug("---!!!---"))
        assertEquals("", mixReadPronunciationSlug("故乡"))
    }

    @Test
    fun assetPathStrictlyIsolatesUsAndGbAndSkipsOtherLocales() {
        val usPath = mixReadPronunciationAssetPath("Bitter Cold", "en-US")
        val usUnderscorePath = mixReadPronunciationAssetPath("Bitter Cold", " en_US ")
        val gbPath = mixReadPronunciationAssetPath("Bitter Cold", "en-GB")
        val gbUnderscorePath = mixReadPronunciationAssetPath("Bitter Cold", "en_gb")

        assertEquals("mixread/pronunciation/en-us/bitter-cold.mp3", usPath)
        assertEquals(usPath, usUnderscorePath)
        assertEquals("mixread/pronunciation/en-gb/bitter-cold.mp3", gbPath)
        assertEquals(gbPath, gbUnderscorePath)
        assertNotEquals(usPath, gbPath)

        val gbCandidates = mixReadPronunciationAssetCandidates("bitter cold", "en-GB")
        assertEquals(listOf("mixread/pronunciation/en-gb/bitter-cold.mp3"), gbCandidates)
        assertTrue(gbCandidates.none { it.contains("/en-us/") })

        // Unspecified or other English regions and non-English locales bypass bundled assets.
        assertNull(mixReadPronunciationAssetPath("hello", "en"))
        assertNull(mixReadPronunciationAssetPath("hello", "en-AU"))
        assertNull(mixReadPronunciationAssetPath("hello", "en-CA"))
        assertNull(mixReadPronunciationAssetPath("こんにちは", "ja-JP"))
        assertNull(mixReadPronunciationAssetPath("hello", "ja-JP"))
        assertNull(mixReadPronunciationAssetPath("hello", "ko-KR"))
        assertNull(mixReadPronunciationAssetPath("hello", "zh-Hans-CN"))

        // Empty slug and path traversal attempts never resolve to an asset path.
        assertNull(mixReadPronunciationAssetPath("!!!", "en-US"))
        assertNull(mixReadPronunciationAssetPath("hello", "../en-us"))
        assertNull(mixReadPronunciationAssetPath("hello", "en-us/../../secret"))
    }

    @Test
    fun localeKeyNormalizationAndParsingPreserveFullBcp47Tag() {
        assertEquals("en-us", normalizePronunciationLocaleKey(""))
        assertEquals("en-us", normalizePronunciationLocaleKey("   "))
        assertEquals("en-us", normalizePronunciationLocaleKey("en_US"))
        assertEquals("en-gb", normalizePronunciationLocaleKey(" EN-gb "))
        assertEquals("ja-jp", normalizePronunciationLocaleKey("ja_JP"))
        assertEquals("ko-kr", normalizePronunciationLocaleKey("ko-KR"))
        assertEquals("zh-hans-cn", normalizePronunciationLocaleKey("zh_Hans_CN"))

        val zhParts = parseSpeechLocaleParts("zh_Hans_CN")
        assertEquals("zh-hans-cn", zhParts.localeKey)
        assertEquals("zh", zhParts.language)
        assertEquals("Hans", zhParts.script)
        assertEquals("CN", zhParts.country)

        val fallbackParts = parseSpeechLocaleParts("   ")
        assertEquals("en-us", fallbackParts.localeKey)
        assertEquals("en", fallbackParts.language)
        assertEquals("US", fallbackParts.country)

        val malformedParts = parseSpeechLocaleParts("../invalid")
        assertEquals("en-us", malformedParts.localeKey)
        assertEquals("en", malformedParts.language)
        assertEquals("US", malformedParts.country)
    }

    @Test
    fun exactAccentMatchBeatsHigherQualitySiblingVoice() {
        val usHigh = FakeVoice("us-high", language = "en", country = "US", quality = 500, latency = 100)
        val gbNormal = FakeVoice("gb-normal", language = "en", country = "GB", quality = 300, latency = 300)
        val voices = listOf(usHigh, gbNormal)

        assertSame(gbNormal, selectVoice(voices, "en-GB"))
        assertSame(usHigh, selectVoice(voices, "en-US"))
    }

    @Test
    fun enGbFallsBackToHighestQualityLowestLatencyOfflineEnglishVoice() {
        val gbOnline = FakeVoice(
            name = "gb-online",
            language = "en",
            country = "GB",
            quality = 500,
            latency = 50,
            networkRequired = true,
        )
        val gbUninstalled = FakeVoice(
            name = "gb-missing",
            language = "en",
            country = "GB",
            quality = 500,
            latency = 50,
            notInstalled = true,
        )
        val auMid = FakeVoice("au-mid", language = "en", country = "AU", quality = 350, latency = 100)
        val usHighSlow = FakeVoice("us-slow", language = "en", country = "US", quality = 450, latency = 300)
        val usHighFast = FakeVoice("us-fast", language = "en", country = "US", quality = 450, latency = 150)
        val jaHigh = FakeVoice("ja-high", language = "ja", country = "JP", quality = 500, latency = 10)

        val voices = listOf(gbOnline, gbUninstalled, auMid, usHighSlow, usHighFast, jaHigh)
        assertSame(usHighFast, selectVoice(voices, "en-GB"))
    }

    @Test
    fun voiceSelectionNeverUsesOnlineOnlyOrCrossLanguageVoices() {
        val usOnline = FakeVoice("us-online", language = "en", country = "US", networkRequired = true)
        val koOffline = FakeVoice("ko-offline", language = "ko", country = "KR", quality = 400)
        val voices = listOf(usOnline, koOffline)

        assertNull(selectVoice(voices, "en-US"))
        assertNull(selectVoice(voices, "en-GB"))
        assertNull(selectVoice(voices, "ja-JP"))
        assertSame(koOffline, selectVoice(voices, "ko-KR"))
    }

    @Test
    fun chineseVoiceSelectionHonorsScriptBeforeCountryFallback() {
        val hantTw = FakeVoice("hant-tw", language = "zh", country = "TW", script = "Hant", quality = 500)
        val hansCn = FakeVoice("hans-cn", language = "zh", country = "CN", script = "Hans", quality = 300)
        val hansOnly = FakeVoice("hans-generic", language = "zh", script = "Hans", quality = 400)
        val voices = listOf(hantTw, hansCn, hansOnly)

        assertSame(hansCn, selectVoice(voices, "zh-Hans-CN"))
        assertSame(hansOnly, selectVoice(voices, "zh-Hans"))
        assertSame(hantTw, selectVoice(voices, "zh-Hant-TW"))
    }

    @Test
    fun offlineVoiceCacheIsolatesEntriesByFullLocaleKeyAndSkipsTransientErrors() {
        val cache = OfflineVoiceCache<FakeVoice>()
        val usVoice = FakeVoice("us", language = "en", country = "US")
        val jaVoice = FakeVoice("ja", language = "ja", country = "JP")
        val calls = mutableListOf<String>()

        // en-GB falls back to usVoice without touching the en-us slot.
        val resolvedGb = cache.getOrResolve(normalizePronunciationLocaleKey("en-GB")) {
            calls += "en-gb"
            VoiceLookupResult.Resolved(usVoice)
        }
        val resolvedGbAgain = cache.getOrResolve(normalizePronunciationLocaleKey("en_gb")) {
            calls += "en-gb-dup"
            VoiceLookupResult.Resolved(null)
        }
        val resolvedUs = cache.getOrResolve(normalizePronunciationLocaleKey("en-US")) {
            calls += "en-us"
            VoiceLookupResult.Resolved(usVoice)
        }
        val resolvedJa = cache.getOrResolve(normalizePronunciationLocaleKey("ja-JP")) {
            calls += "ja-jp"
            VoiceLookupResult.Resolved(jaVoice)
        }
        val resolvedKoMissing = cache.getOrResolve(normalizePronunciationLocaleKey("ko-KR")) {
            calls += "ko-kr"
            VoiceLookupResult.Resolved(null)
        }
        val resolvedKoAgain = cache.getOrResolve(normalizePronunciationLocaleKey("ko-KR")) {
            calls += "ko-kr-dup"
            VoiceLookupResult.Resolved(jaVoice)
        }

        assertSame(usVoice, resolvedGb)
        assertSame(usVoice, resolvedGbAgain)
        assertSame(usVoice, resolvedUs)
        assertSame(jaVoice, resolvedJa)
        assertNull(resolvedKoMissing)
        assertNull(resolvedKoAgain)
        assertEquals(listOf("en-gb", "en-us", "ja-jp", "ko-kr"), calls)
        assertEquals(4, cache.size())

        // Transient errors are not cached so subsequent calls retry.
        assertNull(
            cache.getOrResolve("fr-fr") {
                calls += "fr-fr-err"
                VoiceLookupResult.TransientError
            },
        )
        assertEquals(4, cache.size())
        val frVoice = FakeVoice("fr", language = "fr", country = "FR")
        val resolvedFr = cache.getOrResolve("fr-fr") {
            calls += "fr-fr-ok"
            VoiceLookupResult.Resolved(frVoice)
        }
        assertSame(frVoice, resolvedFr)
        assertEquals(listOf("en-gb", "en-us", "ja-jp", "ko-kr", "fr-fr-err", "fr-fr-ok"), calls)

        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun quietModeSuppressesOnlyAutomaticPlayback() {
        assertFalse(shouldSuppressSpeech(quietMode = false, userInitiated = false))
        assertFalse(shouldSuppressSpeech(quietMode = false, userInitiated = true))
        assertTrue(shouldSuppressSpeech(quietMode = true, userInitiated = false))
        assertFalse(shouldSuppressSpeech(quietMode = true, userInitiated = true))
    }
}
