package io.mixread.core.ports

import io.mixread.core.engine.PlannedReplacement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PortContractsTest {

    private fun fakePlugin(
        id: String,
        ready: Boolean,
        coldStartMs: Long,
        speakResult: Boolean = true,
    ): LocalTtsPlugin = object : LocalTtsPlugin {
        override val pluginId: String = id
        override val isReady: Boolean = ready
        override val estimatedColdStartMs: Long = coldStartMs
        override fun speak(
            text: String,
            locale: String,
            onComplete: () -> Unit,
            onError: () -> Unit,
        ): Boolean {
            if (speakResult) onComplete() else onError()
            return speakResult
        }

        override fun stop() = Unit
        override fun release() = Unit
    }

    private fun sampleReplacement(
        start: Int,
        end: Int,
        tokenId: String,
        source: String,
        target: String,
        meaning: String = source,
    ): PlannedReplacement = PlannedReplacement(
        originalStart = start,
        originalEnd = end,
        tokenId = tokenId,
        source = source,
        target = target,
        reading = "/$target/",
        ipaUk = "/$target/",
        meaning = meaning,
        pos = "n.",
        level = 2,
        tier = 3,
        lang = "en",
        stage = 1,
        hintOpacity = 0.85f,
        showHint = true,
        showUnderline = true,
    )

    // --- Part 1: Local TTS 50ms Latency-Budget Router (PortContracts.lean Theorems 1–3) ---

    @Test
    fun ttsRouterRejectsPiper634MsAndKokoro1095MsUnder50MsBudget() {
        assertEquals(50L, TtsRouter.MAX_LOCAL_NEURAL_COLD_START_MS)

        val piper = fakePlugin(id = "piper-en-us-lessac", ready = true, coldStartMs = 634L)
        val piperDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, piper)
        assertEquals(TtsProviderKind.SYSTEM_OS, piperDecision.provider)
        assertTrue(piperDecision.fellBackToSystem)
        assertTrue(piperDecision.reason.contains("634"))

        val kokoro = fakePlugin(id = "kokoro-int8", ready = true, coldStartMs = 1095L)
        val kokoroDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, kokoro)
        assertEquals(TtsProviderKind.SYSTEM_OS, kokoroDecision.provider)
        assertTrue(kokoroDecision.fellBackToSystem)
        assertTrue(kokoroDecision.reason.contains("1095"))

        val justOverBudget = fakePlugin(id = "borderline-slow", ready = true, coldStartMs = 51L)
        val slowDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, justOverBudget)
        assertEquals(TtsProviderKind.SYSTEM_OS, slowDecision.provider)
        assertTrue(slowDecision.fellBackToSystem)
    }

    @Test
    fun ttsRouterSelectsFastReadyPluginUpToExactBudgetAndRejectsNullOrUnready() {
        val fast = fakePlugin(id = "fast-neural", ready = true, coldStartMs = 12L)
        val fastDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, fast)
        assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, fastDecision.provider)
        assertFalse(fastDecision.fellBackToSystem)
        assertTrue(fastDecision.reason.isNotBlank())

        val exactBoundary = fakePlugin(id = "exact-50ms", ready = true, coldStartMs = 50L)
        val boundaryDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, exactBoundary)
        assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, boundaryDecision.provider)
        assertFalse(boundaryDecision.fellBackToSystem)

        val zeroWarm = fakePlugin(id = "warmed-0ms", ready = true, coldStartMs = 0L)
        val warmDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, zeroWarm)
        assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, warmDecision.provider)
        assertFalse(warmDecision.fellBackToSystem)

        val notReady = fakePlugin(id = "warming-up", ready = false, coldStartMs = 10L)
        val unreadyDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, notReady)
        assertEquals(TtsProviderKind.SYSTEM_OS, unreadyDecision.provider)
        assertTrue(unreadyDecision.fellBackToSystem)

        val missingDecision = TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, null)
        assertEquals(TtsProviderKind.SYSTEM_OS, missingDecision.provider)
        assertTrue(missingDecision.fellBackToSystem)

        // Custom latency budget override obeys coldStartMs <= maxColdStartMs.
        assertEquals(
            TtsProviderKind.SYSTEM_OS,
            TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, fast, maxColdStartMs = 11L).provider,
        )
        assertEquals(
            TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            TtsRouter.decide(TtsProviderKind.LOCAL_NEURAL_PLUGIN, fast, maxColdStartMs = 12L).provider,
        )
    }

    @Test
    fun ttsRouterSatisfiesLeanTotalityAndFallbackFlagAcrossAllProviderMatrix() {
        val plugins = listOf(
            null,
            fakePlugin("fast-ready", ready = true, coldStartMs = 15L),
            fakePlugin("exact-ready", ready = true, coldStartMs = 50L),
            fakePlugin("fast-unready", ready = false, coldStartMs = 15L),
            fakePlugin("piper-slow", ready = true, coldStartMs = 634L),
            fakePlugin("kokoro-slow", ready = true, coldStartMs = 1095L),
        )

        for (preferred in TtsProviderKind.entries) {
            for (plugin in plugins) {
                val decision = TtsRouter.decide(preferred, plugin)
                assertTrue(decision.reason.isNotBlank())
                val shouldSelectLocal =
                    preferred == TtsProviderKind.LOCAL_NEURAL_PLUGIN &&
                        plugin != null &&
                        plugin.isReady &&
                        plugin.estimatedColdStartMs <= TtsRouter.MAX_LOCAL_NEURAL_COLD_START_MS

                if (shouldSelectLocal) {
                    assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, decision.provider)
                    assertFalse(decision.fellBackToSystem)
                } else {
                    assertEquals(TtsProviderKind.SYSTEM_OS, decision.provider)
                    assertEquals(preferred != TtsProviderKind.SYSTEM_OS, decision.fellBackToSystem)
                }
            }
        }

        // Verify default callback parameters on LocalTtsPlugin.speak compile and behave cleanly.
        val plugin = fakePlugin("default-cb", ready = true, coldStartMs = 10L, speakResult = true)
        assertTrue(plugin.speak("clarity", "en-US"))
        plugin.stop()
        plugin.release()
    }

    // --- Part 2: Whole-Paragraph Contextual Vetter Port (PortContracts.lean Theorems 4–6) ---

    @Test
    fun contextualVetterPassesWholeParagraphEnforcesCapPreservesCoordinatesAndRefinesGloss() = runTest {
        val paragraph = "银行河岸边停着一艘船，他在银行办理了存款，又在河岸望向远方。"
        val c1 = sampleReplacement(0, 2, "bank_id", "银行", "bank", meaning = "河岸/银行")
        val c2 = sampleReplacement(2, 4, "shore_id", "河岸", "shore", meaning = "河岸")
        val c3 = sampleReplacement(13, 15, "bank_id", "银行", "bank", meaning = "河岸/银行")
        val c4 = sampleReplacement(23, 25, "shore_id", "河岸", "shore", meaning = "河岸")
        val c5 = sampleReplacement(27, 29, "distance_id", "远方", "distance", meaning = "远方")
        val candidates = listOf(c1, c2, c3, c4, c5)

        var receivedParagraph: String? = null
        var receivedCandidates: List<PlannedReplacement>? = null
        val vetter = object : ContextualReplacementVetter {
            override val vetterId: String = "mock-local-slm"
            override val isAvailable: Boolean = true
            override suspend fun vetParagraph(
                paragraph: String,
                candidates: List<PlannedReplacement>,
            ): Map<String, CandidateVerdict> {
                receivedParagraph = paragraph
                receivedCandidates = candidates
                return mapOf(
                    // Composite key distinguishes two occurrences of the same tokenId.
                    ContextualVettingGateway.candidateKey(c1) to CandidateVerdict.Drop,
                    ContextualVettingGateway.candidateKey(c3) to CandidateVerdict.RefineGloss("  金融机构（银行） "),
                    // Composite key with blank gloss must keep existing meaning untouched.
                    ContextualVettingGateway.candidateKey(c2) to CandidateVerdict.RefineGloss("   "),
                    // Fallback to bare tokenId when composite key is omitted (applies to c4 only, since c2 matched composite key).
                    "shore_id" to CandidateVerdict.Keep,
                    // Hallucinated / invented key outside candidates must be completely ignored.
                    "99:105:invented_span" to CandidateVerdict.RefineGloss("never-invented"),
                    "unknown_token" to CandidateVerdict.Keep,
                    // c5 intentionally absent -> defaults to Keep.
                )
            }
        }

        val result = ContextualVettingGateway.vetWithFallback(paragraph, candidates, vetter)

        // Whole paragraph and ALL candidates were passed together.
        assertEquals(paragraph, receivedParagraph)
        assertEquals(candidates, receivedCandidates)

        // Theorem 4: result.size <= candidates.size and no invented spans.
        assertTrue(result.size <= candidates.size)
        assertEquals(4, result.size)

        // Theorem 5: coordinate & protected-span invariance — every output span matches an exact input span.
        val inputBySpan = candidates.associateBy { Triple(it.originalStart, it.originalEnd, it.tokenId) }
        for (out in result) {
            val orig = inputBySpan[Triple(out.originalStart, out.originalEnd, out.tokenId)]
            assertTrue("Output span must originate from input candidates: $out", orig != null)
            orig!!
            assertEquals(orig.originalStart, out.originalStart)
            assertEquals(orig.originalEnd, out.originalEnd)
            assertEquals(orig.tokenId, out.tokenId)
            assertEquals(orig.source, out.source)
            assertEquals(orig.target, out.target)
            assertEquals(orig.reading, out.reading)
            assertEquals(orig.ipaUk, out.ipaUk)
            assertEquals(orig.pos, out.pos)
            assertEquals(orig.level, out.level)
            assertEquals(orig.tier, out.tier)
            assertEquals(orig.lang, out.lang)
            assertEquals(orig.stage, out.stage)
            assertEquals(orig.hintOpacity, out.hintOpacity, 0.0f)
            assertEquals(orig.showHint, out.showHint)
            assertEquals(orig.showUnderline, out.showUnderline)
        }

        // Exact verdict outcomes: c1 dropped, c2 blank gloss kept original, c3 refined, c4 kept via tokenId, c5 kept by default.
        assertEquals(listOf(c2.originalStart, c3.originalStart, c4.originalStart, c5.originalStart), result.map { it.originalStart })
        assertEquals("河岸", result[0].meaning)
        assertEquals("金融机构（银行）", result[1].meaning)
        assertEquals("河岸", result[2].meaning)
        assertEquals("远方", result[3].meaning)
    }

    @Test
    fun contextualVetterOfflineNullAndEmptyReturnExactCandidatesWithoutCallingSlm() = runTest {
        val candidates = listOf(
            sampleReplacement(0, 2, "w1", "微光", "glimmer"),
            sampleReplacement(5, 7, "w2", "寂静", "silence"),
        )

        // Null vetter -> exact fallback.
        val nullResult = ContextualVettingGateway.vetWithFallback("微光中的寂静。", candidates, null)
        assertSame(candidates, nullResult)

        // Unavailable vetter -> Theorem 6 exact offline fallback without invoking vetParagraph.
        var called = false
        val offlineVetter = object : ContextualReplacementVetter {
            override val vetterId: String = "offline-slm"
            override val isAvailable: Boolean = false
            override suspend fun vetParagraph(
                paragraph: String,
                candidates: List<PlannedReplacement>,
            ): Map<String, CandidateVerdict> {
                called = true
                return emptyMap()
            }
        }
        val offlineResult = ContextualVettingGateway.vetWithFallback("微光中的寂静。", candidates, offlineVetter)
        assertSame(candidates, offlineResult)
        assertFalse("Offline vetter must not be invoked", called)

        // Empty candidates -> short-circuits even when vetter is available.
        var calledOnEmpty = false
        val onlineVetter = object : ContextualReplacementVetter {
            override val vetterId: String = "online-slm"
            override val isAvailable: Boolean = true
            override suspend fun vetParagraph(
                paragraph: String,
                candidates: List<PlannedReplacement>,
            ): Map<String, CandidateVerdict> {
                calledOnEmpty = true
                return emptyMap()
            }
        }
        val emptyInput = emptyList<PlannedReplacement>()
        val emptyResult = ContextualVettingGateway.vetWithFallback("空白段落。", emptyInput, onlineVetter)
        assertTrue(emptyResult.isEmpty())
        assertFalse("Vetter must not be invoked for empty candidates", calledOnEmpty)
    }

    @Test
    fun contextualVetterFallsBackVerbatimOnErrorAndRethrowsCancellationException() = runTest {
        val candidates = listOf(
            sampleReplacement(0, 2, "w1", "耐心", "patience"),
        )

        val failingVetter = object : ContextualReplacementVetter {
            override val vetterId: String = "flaky-slm"
            override val isAvailable: Boolean = true
            override suspend fun vetParagraph(
                paragraph: String,
                candidates: List<PlannedReplacement>,
            ): Map<String, CandidateVerdict> {
                throw IllegalStateException("local SLM inference timeout")
            }
        }
        val fallback = ContextualVettingGateway.vetWithFallback("保持耐心很重要。", candidates, failingVetter)
        assertSame(candidates, fallback)

        val cancellingVetter = object : ContextualReplacementVetter {
            override val vetterId: String = "cancelling-slm"
            override val isAvailable: Boolean = true
            override suspend fun vetParagraph(
                paragraph: String,
                candidates: List<PlannedReplacement>,
            ): Map<String, CandidateVerdict> {
                throw CancellationException("coroutine cancelled")
            }
        }
        try {
            ContextualVettingGateway.vetWithFallback("保持耐心很重要。", candidates, cancellingVetter)
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected: structured concurrency cancellation must never be swallowed.
        }
    }
}
