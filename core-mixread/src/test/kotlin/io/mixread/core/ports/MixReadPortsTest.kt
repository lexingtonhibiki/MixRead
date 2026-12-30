package io.mixread.core.ports

import io.mixread.core.engine.MixReadChapterPlanner
import io.mixread.core.engine.MixReadCompoundShield
import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.FsrsRating
import io.mixread.core.fsrs.WordVisibilityStatus
import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.VocabTier
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadPortsTest {

    @Test
    fun languagePairAndLexicalTierValidateAndNormalize() {
        val zhEn = LanguagePair("zh", "en")
        assertEquals("zh-en", zhEn.code)
        assertEquals(LanguagePair("en", "zh"), zhEn.reversed())
        assertEquals(LanguagePair("zh", "ja"), LanguagePair.parse("zh-ja"))
        assertEquals(LanguagePair("en", "ja"), LanguagePair.parse("en -> ja"))

        assertThrows(IllegalArgumentException::class.java) { LanguagePair("", "en") }
        assertThrows(IllegalArgumentException::class.java) { LanguagePair("en", "EN") }

        assertEquals(LexicalTier.TIER_1_FOUNDATION, LexicalTier.fromLevel(0))
        assertEquals(LexicalTier.TIER_3_SENIOR, LexicalTier.fromLevel(3))
        assertEquals(LexicalTier.TIER_6_SPECIALIST, LexicalTier.fromLevel(99))
        assertTrue(LexicalTier.isValid(1))
        assertTrue(LexicalTier.isValid(6))
        assertFalse(LexicalTier.isValid(7))
    }

    @Test
    fun piiRedactorMasksAndRestoresEmailsPhonesCardsAndSecretKeysLosslessly() {
        val email = "alice.chen@example.com"
        val cnMobile = "13812345678"
        val cnSpaced = "+86 139 0013 9000"
        val cnLandline = "010-88886666"
        val intlPhone = "+1 (415) 555-0199"
        val card16 = "4532-0151-1283-0366"
        val card19 = "6222021234567890123"
        val card13 = "4111111111111"
        val openAiKey = "sk-proj-abc1234567890xyz"
        val ghClassic = "ghp_1234567890abcdef123456"
        val ghFine = "github_pat_11ABCDEFG_9876543210"
        val googleKey = "AIzaSyDummyTestKey1234567890"

        val raw = buildString {
            append("请于2026-12-30第12345章前联系")
            append(email).append("，手机").append(cnMobile)
            append("或").append(cnSpaced).append("，座机").append(cnLandline)
            append("，海外").append(intlPhone)
            append("；卡号").append(card16).append(" / ").append(card19).append(" / ").append(card13)
            append("；密钥 ").append(openAiKey).append(", ").append(ghClassic)
            append(", ").append(ghFine).append(", ").append(googleKey)
            append("。普通数字10000不应被替换。")
        }

        val redacted = PiiRedactor.redact(raw)
        assertTrue(redacted.hasRedactions)
        assertEquals(12, redacted.tokens.size)

        val sensitiveValues = listOf(
            email, cnMobile, cnSpaced, cnLandline, intlPhone,
            card16, card19, card13, openAiKey, ghClassic, ghFine, googleKey,
        )
        for (secret in sensitiveValues) {
            assertFalse("Raw PII leaked into masked text: $secret", secret in redacted.masked)
        }
        assertTrue(redacted.tokens.keys.all { it.startsWith("[[MIXREAD_PII_") && it.endsWith("]]") })
        assertTrue("Non-PII date should stay intact", "2026-12-30" in redacted.masked)
        assertTrue("Non-PII chapter number should stay intact", "第12345章" in redacted.masked)
        assertTrue("Non-PII ordinary number should stay intact", "10000" in redacted.masked)

        assertEquals(raw, PiiRedactor.restore(redacted))
    }

    @Test
    fun piiRedactorAvoidsCollisionWithLiteralPlaceholdersInInput() {
        val raw = "Literal [[MIXREAD_PII_0]] stays, while bob@example.com is masked."
        val redacted = PiiRedactor.redact(raw)

        assertFalse("bob@example.com" in redacted.masked)
        assertTrue("[[MIXREAD_PII_0]]" in redacted.masked)
        assertTrue("[[MIXREAD_PII_1]]" in redacted.tokens)
        assertEquals(raw, PiiRedactor.restore(redacted))
    }

    @Test
    fun safeRemoteTranslationGatewayNeverLeaksRawPiiToRemoteMockAndRestoresResult() = runTest {
        val capturedRequests = ArrayList<TranslationRequest>()
        val remoteMock = object : TranslationPort {
            override val providerId: String = "mock-remote-llm"
            override val isLocal: Boolean = false
            override suspend fun translate(request: TranslationRequest): TranslationResult {
                capturedRequests.add(request)
                return TranslationResult(
                    translatedText = "[EN] ${request.text}",
                    providerId = providerId,
                )
            }
        }

        val gateway = SafeRemoteTranslationGateway(remoteMock)
        val rawEmail = "reader@mixread.example"
        val rawPhone = "13812345678"
        val rawIntlPhone = "+44 20 7946 0958"
        val rawCard = "4532 0151 1283 0366"
        val rawSkKey = "sk-ant-api03-secret987654321"
        val rawGhKey = "ghp_secretTokenValue123456"
        val rawFineKey = "github_pat_secretFineGrained999"
        val rawGoogleKey = "AIzaSySecretGoogleKey987654"

        val request = TranslationRequest(
            text = "Contact $rawEmail or $rawPhone / $rawIntlPhone, card $rawCard, key $rawSkKey.",
            languagePair = LanguagePair.ZH_EN,
            context = "Backup tokens: $rawGhKey, $rawFineKey, $rawGoogleKey",
            preservedTerms = setOf("idempotent", rawEmail),
        )

        val result = gateway.translate(request)
        assertEquals(1, capturedRequests.size)
        val sent = capturedRequests.single()

        val allSecrets = listOf(
            rawEmail, rawPhone, rawIntlPhone, rawCard,
            rawSkKey, rawGhKey, rawFineKey, rawGoogleKey,
        )
        for (secret in allSecrets) {
            assertFalse("Remote text leaked raw PII: $secret", secret in sent.text)
            assertFalse("Remote context leaked raw PII: $secret", sent.context?.contains(secret) == true)
            assertFalse(
                "Remote preservedTerms leaked raw PII: $secret",
                sent.preservedTerms.any { secret in it },
            )
        }

        assertTrue(result.wasRedacted)
        assertEquals(9, result.redactedTokenCount)
        assertEquals("[EN] ${request.text}", result.translatedText)
    }

    @Test
    fun safeRemoteTranslationGatewaySkipsRedactionForLocalPort() = runTest {
        var receivedText = ""
        val localPort = object : TranslationPort {
            override val providerId: String = "on-device-local"
            override val isLocal: Boolean = true
            override suspend fun translate(request: TranslationRequest): TranslationResult {
                receivedText = request.text
                return TranslationResult(translatedText = request.text, providerId = providerId)
            }
        }

        val gateway = SafeRemoteTranslationGateway(localPort)
        val original = "Local note for alice@example.com"
        val result = gateway.translate(TranslationRequest(original, LanguagePair.ZH_EN))

        assertEquals(original, receivedText)
        assertFalse(result.wasRedacted)
        assertEquals(0, result.redactedTokenCount)
        assertEquals(original, result.translatedText)
    }

    @Test
    fun ttsContentExtractorAndMemorySchedulerPortsSatisfyContracts() = runTest {
        val now = 1_700_000_000_000L
        val scheduler: MemorySchedulerPort = Fsrs5MemorySchedulerAdapter
        val reviewed = scheduler.review(FsrsCardState(), FsrsRating.GOOD, now)
        assertEquals(3.2, reviewed.stabilityDays, 1e-9)
        assertEquals(
            Fsrs5Scheduler.RETRIEVABILITY_TARGET,
            scheduler.retrievability(reviewed, reviewed.dueMillis),
            1e-9,
        )
        val deferred = scheduler.deferAsTooEasy(reviewed, now)
        assertEquals(WordVisibilityStatus.DORMANT, deferred.status)
        assertTrue(scheduler.dormancyDaysRemaining(deferred, now) in 30..365)

        val extractor = object : ContentExtractorPort {
            override val extractorId: String = "mock-article"
            override fun supports(sourceUri: String): Boolean = sourceUri.startsWith("https://")
            override suspend fun extract(sourceUri: String): ExtractedDocument = ExtractedDocument(
                sourceUri = sourceUri,
                title = "Sample",
                author = "Author",
                paragraphs = listOf("First paragraph.", "Second paragraph."),
            )
        }
        assertTrue(extractor.supports("https://example.com/a"))
        val doc = extractor.extract("https://example.com/a")
        assertEquals("First paragraph.\n\nSecond paragraph.", doc.fullText)

        val tts = object : TtsPort {
            override val providerId: String = "mock-local-tts"
            override val isLocal: Boolean = true
            override val supportedLocales: Set<String> = setOf("en-US", "en-GB")
            override suspend fun speak(text: String, locale: String, rate: Float): Boolean =
                text.isNotBlank() && locale in supportedLocales && rate > 0f
        }
        assertTrue(tts.speak("idempotent", "en-US", 1.0f))
        assertFalse(tts.speak("idempotent", "zh-CN", 1.0f))
    }

    @Test
    fun compoundShieldBlocksEverydayCompoundSplitsWithoutBreakingWholeWordMatches() {
        val singleCharRules = listOf(
            MixReadRule("b:water", "水", "water", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:flat", "平", "flat", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:out", "出", "out", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:mouth", "口", "mouth", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:hand", "手", "hand", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:face", "面", "face", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:mountain", "山", "mountain", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:wind", "风", "wind", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:rain", "雨", "rain", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:longevity", "长生", "longevity", level = 2, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
        )

        val shieldedSentence = "他的技术水平很高，亲自出手又出面，愿得长生不老、天长地久，一路山水风雨。"
        val blockedHits = MixReadChapterPlanner.planWithRules(
            content = shieldedSentence,
            rules = singleCharRules,
            densityLevel = 4,
            nowMillis = 0L,
        )
        assertTrue("Expected zero split matches inside shielded compounds, got $blockedHits", blockedHits.isEmpty())

        // Standalone single-char `水` and whole-compound `出口` and `长生` still match normally.
        val wholeCompoundRules = singleCharRules + listOf(
            MixReadRule("b:exit", "出口", "exit", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
        )
        val legitWater = MixReadChapterPlanner.planWithRules(
            content = "他喝了一口水。",
            rules = listOf(singleCharRules.first()),
            densityLevel = 4,
            nowMillis = 0L,
        )
        assertEquals(listOf("b:water"), legitWater.map { it.tokenId })

        val legitExit = MixReadChapterPlanner.planWithRules(
            content = "他顺着灯光找到了地下室的出口。",
            rules = wholeCompoundRules,
            densityLevel = 4,
            nowMillis = 0L,
        )
        assertEquals(listOf("b:exit"), legitExit.map { it.tokenId })

        val legitLongevity = MixReadChapterPlanner.planWithRules(
            content = "他在山中苦修，只为求得长生。",
            rules = listOf(singleCharRules.last()),
            densityLevel = 4,
            nowMillis = 0L,
        )
        assertEquals(listOf("b:longevity"), legitLongevity.map { it.tokenId })
    }

    @Test
    fun compoundShieldBlocksClassicalCourtesyAndPersonalNamesWithoutFalsePositivesOnProse() {
        val rules = listOf(
            MixReadRule("b:longevity", "长生", "longevity", level = 2, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:cloud", "云", "cloud", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:long", "长", "long", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:feather", "羽", "feather", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:fly", "飞", "fly", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:virtue", "德", "virtue", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:white", "白", "white", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
        )

        val classicalText = "关羽，字云长，本字长生，河东解人也。姓刘，名备，字玄德；姓关名羽字云长；姓张，名飞，字翼德。李白，字太白，号青莲居士。"
        val classicalHits = MixReadChapterPlanner.planWithRules(
            content = classicalText,
            rules = rules,
            densityLevel = 4,
            nowMillis = 0L,
        )
        // Only `羽` inside `关羽` (not preceded by `名`) or `白` inside `李白` could match if not guarded,
        // so verify specifically that NO match lands inside `字云长`, `字长生`, `字玄德`, `名羽`, `名飞`, `字翼德`, `字太白`.
        val spans = MixReadCompoundShield.findShieldSpans(classicalText)
        for (token in listOf("字云长", "字长生", "字玄德", "名羽", "名飞", "字翼德", "字太白")) {
            val idx = classicalText.indexOf(token)
            assertTrue("Missing test token $token", idx >= 0)
            assertTrue(
                "Expected sub-span inside $token to be shielded",
                MixReadCompoundShield.isStrictlyInsideShield(spans, idx + 1, idx + token.length),
            )
            assertTrue(
                "Expected no planned replacement inside $token",
                classicalHits.none { it.originalStart >= idx && it.originalEnd <= idx + token.length },
            )
        }

        // Direct short-string checks (2-char `名羽` and 3-char `字长生`).
        assertTrue(
            MixReadCompoundShield.isStrictlyInsideShield(
                MixReadCompoundShield.findShieldSpans("字长生"),
                1,
                3,
            ),
        )
        assertTrue(
            MixReadCompoundShield.isStrictlyInsideShield(
                MixReadCompoundShield.findShieldSpans("名羽"),
                1,
                2,
            ),
        )

        // Ordinary prose MUST NOT be falsely blocked (`名字`, `字迹`, `著名`, `作家`, `男孩`, `线索`, `名单`, `名片`, `字母`).
        val proseRules = listOf(
            MixReadRule("b:name", "名字", "name", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:handwriting", "字迹", "handwriting", level = 2, tier = VocabTier.G2_JUNIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:famous", "著名", "famous", level = 2, tier = VocabTier.G2_JUNIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:writer", "作家", "writer", level = 2, tier = VocabTier.G2_JUNIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:boy", "男孩", "boy", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:clue", "线索", "clue", level = 2, tier = VocabTier.G2_JUNIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:roster", "名单", "roster", level = 2, tier = VocabTier.G3_SENIOR, origin = MixReadRuleOrigin.BUILTIN),
            MixReadRule("b:letter", "字母", "letter", level = 1, tier = VocabTier.G1_FOUNDATION, origin = MixReadRuleOrigin.BUILTIN),
        )

        assertEquals(
            listOf("b:handwriting"),
            MixReadChapterPlanner.planWithRules("她认出纸上的字迹模糊。", proseRules, densityLevel = 4, nowMillis = 0L).map { it.tokenId },
        )
        assertEquals(
            listOf("b:name"),
            MixReadChapterPlanner.planWithRules("请告诉我你的名字。", proseRules, densityLevel = 4, nowMillis = 0L).map { it.tokenId },
        )
        assertEquals(
            listOf("b:famous"),
            MixReadChapterPlanner.planWithRules("他是一位著名作家。", listOf(proseRules[2]), densityLevel = 4, nowMillis = 0L).map { it.tokenId },
        )
        assertEquals(
            listOf("b:writer"),
            MixReadChapterPlanner.planWithRules("他是一位著名作家。", listOf(proseRules[3]), densityLevel = 4, nowMillis = 0L).map { it.tokenId },
        )
        assertTrue(
            "Ordinary prose '著名作家' must produce no shield spans",
            MixReadCompoundShield.findShieldSpans("他是一位著名作家。").isEmpty(),
        )
        assertEquals(
            listOf("b:boy", "b:clue"),
            MixReadChapterPlanner.planWithRules("一名男孩发现了文字线索。", proseRules, densityLevel = 4, nowMillis = 0L).map { it.tokenId },
        )
        assertEquals(
            listOf("b:roster", "b:letter"),
            MixReadChapterPlanner.planWithRules("这份名单上的字母很清晰。", proseRules, densityLevel = 4, nowMillis = 0L).map { it.tokenId },
        )
    }
}
