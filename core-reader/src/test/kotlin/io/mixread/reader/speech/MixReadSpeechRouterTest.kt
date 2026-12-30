package io.mixread.reader.speech

import io.mixread.core.ports.LocalTtsPlugin
import io.mixread.core.ports.TtsProviderKind
import io.mixread.core.ports.TtsRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixReadSpeechRouterTest {

    private class FakeLocalTtsPlugin(
        override val pluginId: String = "fake-local-tts",
        override val isReady: Boolean = true,
        override val estimatedColdStartMs: Long = 12L,
        private val speakAction: (
            text: String,
            locale: String,
            onComplete: () -> Unit,
            onError: () -> Unit,
        ) -> Boolean = { _, _, onComplete, _ ->
            onComplete()
            true
        },
    ) : LocalTtsPlugin {
        val spokenRequests = mutableListOf<Pair<String, String>>()
        var stopCount = 0
            private set
        var releaseCount = 0
            private set

        override fun speak(
            text: String,
            locale: String,
            onComplete: () -> Unit,
            onError: () -> Unit,
        ): Boolean {
            spokenRequests += text to locale
            return speakAction(text, locale, onComplete, onError)
        }

        override fun stop() {
            stopCount++
        }

        override fun release() {
            releaseCount++
        }
    }

    @Test
    fun nullPluginRoutesToSystemOs() {
        val defaultDecision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.SYSTEM_OS,
            plugin = null,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, defaultDecision.provider)
        assertFalse(defaultDecision.fellBackToSystem)

        val localPreferredDecision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = null,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, localPreferredDecision.provider)
        assertTrue(localPreferredDecision.fellBackToSystem)

        val cloudPreferredDecision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.BYOK_CLOUD,
            plugin = null,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, cloudPreferredDecision.provider)
        assertTrue(cloudPreferredDecision.fellBackToSystem)

        var fallbackCalls = 0
        val dispatched = MixReadSpeech.dispatchSpeak(
            word = "hello",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = null,
            fallbackSpeak = { fallbackCalls++ },
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, dispatched.provider)
        assertTrue(dispatched.fellBackToSystem)
        assertEquals(1, fallbackCalls)
    }

    @Test
    fun piper634msColdStartIsRejectedBy50msBudget() {
        val piper = FakeLocalTtsPlugin(
            pluginId = "piper-en-us",
            isReady = true,
            estimatedColdStartMs = 634L,
        )
        val decision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = piper,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, decision.provider)
        assertTrue(decision.fellBackToSystem)

        var fallbackCalls = 0
        MixReadSpeech.dispatchSpeak(
            word = "bitter cold",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = piper,
            fallbackSpeak = { fallbackCalls++ },
        )
        assertTrue(piper.spokenRequests.isEmpty())
        assertEquals(1, fallbackCalls)
    }

    @Test
    fun kokoroInt81095msColdStartIsRejectedBy50msBudget() {
        val kokoro = FakeLocalTtsPlugin(
            pluginId = "kokoro-int8",
            isReady = true,
            estimatedColdStartMs = 1095L,
        )
        val decision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = kokoro,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, decision.provider)
        assertTrue(decision.fellBackToSystem)

        var fallbackCalls = 0
        MixReadSpeech.dispatchSpeak(
            word = "serendipity",
            locale = "en-GB",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = kokoro,
            fallbackSpeak = { fallbackCalls++ },
        )
        assertTrue(kokoro.spokenRequests.isEmpty())
        assertEquals(1, fallbackCalls)
    }

    @Test
    fun fastReadyLocalPlugin12msSelectsLocalNeuralPlugin() {
        val fastPlugin = FakeLocalTtsPlugin(
            pluginId = "fast-local-neural",
            isReady = true,
            estimatedColdStartMs = 12L,
        )
        val decision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = fastPlugin,
        )
        assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, decision.provider)
        assertFalse(decision.fellBackToSystem)

        var fallbackCalls = 0
        val dispatched = MixReadSpeech.dispatchSpeak(
            word = "luminous",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = fastPlugin,
            fallbackSpeak = { fallbackCalls++ },
        )
        assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, dispatched.provider)
        assertFalse(dispatched.fellBackToSystem)
        assertEquals(listOf("luminous" to "en-US"), fastPlugin.spokenRequests)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun fastUnreadyLocalPlugin12msFallsBackToSystemOs() {
        val unreadyPlugin = FakeLocalTtsPlugin(
            pluginId = "fast-local-warming",
            isReady = false,
            estimatedColdStartMs = 12L,
        )
        val decision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = unreadyPlugin,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, decision.provider)
        assertTrue(decision.fellBackToSystem)

        var fallbackCalls = 0
        MixReadSpeech.dispatchSpeak(
            word = "ephemeral",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = unreadyPlugin,
            fallbackSpeak = { fallbackCalls++ },
        )
        assertTrue(unreadyPlugin.spokenRequests.isEmpty())
        assertEquals(1, fallbackCalls)
    }

    @Test
    fun exact50msBoundaryAccepts50msAndRejects51ms() {
        assertEquals(50L, TtsRouter.MAX_LOCAL_NEURAL_COLD_START_MS)

        val atBoundary = FakeLocalTtsPlugin(
            pluginId = "boundary-50ms",
            isReady = true,
            estimatedColdStartMs = 50L,
        )
        val decisionAt50 = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = atBoundary,
        )
        assertEquals(TtsProviderKind.LOCAL_NEURAL_PLUGIN, decisionAt50.provider)
        assertFalse(decisionAt50.fellBackToSystem)

        val overBoundary = FakeLocalTtsPlugin(
            pluginId = "boundary-51ms",
            isReady = true,
            estimatedColdStartMs = 51L,
        )
        val decisionAt51 = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = overBoundary,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, decisionAt51.provider)
        assertTrue(decisionAt51.fellBackToSystem)
    }

    @Test
    fun systemOsPreferenceBypassesFastReadyPlugin() {
        val fastPlugin = FakeLocalTtsPlugin(
            pluginId = "fast-local-neural",
            isReady = true,
            estimatedColdStartMs = 12L,
        )
        val decision = MixReadSpeech.resolveSpeakRoute(
            preferred = TtsProviderKind.SYSTEM_OS,
            plugin = fastPlugin,
        )
        assertEquals(TtsProviderKind.SYSTEM_OS, decision.provider)
        assertFalse(decision.fellBackToSystem)

        var fallbackCalls = 0
        MixReadSpeech.dispatchSpeak(
            word = "quiet",
            locale = "en-US",
            preferred = TtsProviderKind.SYSTEM_OS,
            plugin = fastPlugin,
            fallbackSpeak = { fallbackCalls++ },
        )
        assertTrue(fastPlugin.spokenRequests.isEmpty())
        assertEquals(1, fallbackCalls)
    }

    @Test
    fun localPluginFalseExceptionAndErrorCallbackFallBackSeamlesslyOnce() {
        val rejectingPlugin = FakeLocalTtsPlugin(
            isReady = true,
            estimatedColdStartMs = 12L,
            speakAction = { _, _, _, _ -> false },
        )
        var rejectFallbacks = 0
        MixReadSpeech.dispatchSpeak(
            word = "fallback-false",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = rejectingPlugin,
            fallbackSpeak = { rejectFallbacks++ },
        )
        assertEquals(listOf("fallback-false" to "en-US"), rejectingPlugin.spokenRequests)
        assertEquals(1, rejectFallbacks)

        val throwingPlugin = FakeLocalTtsPlugin(
            isReady = true,
            estimatedColdStartMs = 12L,
            speakAction = { _, _, _, _ -> throw IllegalStateException("onnx runtime busy") },
        )
        var throwFallbacks = 0
        MixReadSpeech.dispatchSpeak(
            word = "fallback-throw",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = throwingPlugin,
            fallbackSpeak = { throwFallbacks++ },
        )
        assertEquals(1, throwFallbacks)

        var deferredError: (() -> Unit)? = null
        val asyncErrorPlugin = FakeLocalTtsPlugin(
            isReady = true,
            estimatedColdStartMs = 12L,
            speakAction = { _, _, _, onError ->
                deferredError = onError
                true
            },
        )
        var asyncFallbacks = 0
        MixReadSpeech.dispatchSpeak(
            word = "fallback-async",
            locale = "en-GB",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = asyncErrorPlugin,
            fallbackSpeak = { asyncFallbacks++ },
        )
        assertEquals(0, asyncFallbacks)
        deferredError?.invoke()
        assertEquals(1, asyncFallbacks)
        // Duplicate error callbacks never trigger a second fallback.
        deferredError?.invoke()
        assertEquals(1, asyncFallbacks)

        val syncErrorAndFalsePlugin = FakeLocalTtsPlugin(
            isReady = true,
            estimatedColdStartMs = 12L,
            speakAction = { _, _, _, onError ->
                onError()
                false
            },
        )
        var syncFallbacks = 0
        MixReadSpeech.dispatchSpeak(
            word = "fallback-dedup",
            locale = "en-US",
            preferred = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            plugin = syncErrorAndFalsePlugin,
            fallbackSpeak = { syncFallbacks++ },
        )
        assertEquals(1, syncFallbacks)
    }
}
