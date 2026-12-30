package io.mixread.reader.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import io.mixread.core.ports.LocalTtsPlugin
import io.mixread.core.ports.TtsProviderKind
import io.mixread.core.ports.TtsRouteDecision
import io.mixread.core.ports.TtsRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Multi-language offline pronunciation player with strict US/GB accent isolation and quiet-mode support.
 *
 * - `en-US` tries bundled Piper MP3 (`mixread/pronunciation/en-us/<slug>.mp3`) before offline `en-US` TTS.
 * - `en-GB` tries only `mixread/pronunciation/en-gb/<slug>.mp3` (never `en-us`), falling back to offline
 *   `en-GB` TTS and then to the highest-quality offline generic `en` voice.
 * - Other locales (`ja-JP`, `ko-KR`, etc.) skip bundled assets and use offline BCP-47 TTS with voices
 *   cached independently by full normalized `localeKey`.
 * - An optional [LocalTtsPlugin] can be registered and is only invoked when [TtsRouter] approves it
 *   within the 50 ms cold-start budget; otherwise playback routes directly to bundled/system TTS.
 * - In night eye-care [quietMode], automatic calls (`userInitiated = false`) are muted while explicit
 *   speaker taps (`userInitiated = true`) still play.
 */
class MixReadSpeech(context: Context) : AutoCloseable {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutableAvailability = MutableStateFlow(MixReadSpeechAvailability.Initializing)
    private val failureCallbacks = mutableMapOf<String, (MixReadSpeechFailure) -> Unit>()
    private val voiceCache = OfflineVoiceCache<Voice>()
    private val pluginLock = Any()

    val availability: StateFlow<MixReadSpeechAvailability> = mutableAvailability.asStateFlow()

    @Volatile
    private var localTtsPlugin: LocalTtsPlugin? = null

    @Volatile
    private var preferredTtsProvider: TtsProviderKind = TtsProviderKind.SYSTEM_OS

    private var bundledPlayer: MediaPlayer? = null
    private var bundledFailureCallback: ((MixReadSpeechFailure) -> Unit)? = null
    private var engine: TextToSpeech? = null
    private var initializationStarted = false
    private var engineReady = false
    private var selectedVoice: Voice? = null
    private var activeLocaleKey: String = ""
    private var pendingSpeech: PendingSpeech? = null
    private var playbackGeneration = 0L

    @Volatile
    private var closed = false

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun initializeEngine() {
        if (closed) return
        initializationStarted = true
        try {
            engine = TextToSpeech(appContext) { status ->
                mainHandler.post { onEngineInitialized(status) }
            }
        } catch (_: RuntimeException) {
            setUnavailable(MixReadSpeechAvailability.EngineUnavailable)
        }
    }

    /**
     * Registers or clears an optional on-device neural TTS plugin.
     *
     * Replacing an existing plugin with a different instance (or `null`) stops and releases the
     * previous plugin safely.
     */
    fun registerLocalTtsPlugin(
        plugin: LocalTtsPlugin?,
        preferred: TtsProviderKind = if (plugin != null) {
            TtsProviderKind.LOCAL_NEURAL_PLUGIN
        } else {
            TtsProviderKind.SYSTEM_OS
        },
    ) {
        var previous: LocalTtsPlugin? = null
        var releaseIncoming = false
        synchronized(pluginLock) {
            if (closed) {
                releaseIncoming = plugin != null && plugin !== localTtsPlugin
            } else {
                previous = localTtsPlugin.takeIf { it !== plugin }
                localTtsPlugin = plugin
                preferredTtsProvider = preferred
            }
        }
        previous?.let { oldPlugin ->
            runCatching { oldPlugin.stop() }
            runCatching { oldPlugin.release() }
        }
        if (releaseIncoming) {
            runCatching { plugin?.release() }
        }
    }

    internal fun resolveSpeakRoute(
        preferred: TtsProviderKind = preferredTtsProvider,
        plugin: LocalTtsPlugin? = localTtsPlugin,
    ): TtsRouteDecision = Companion.resolveSpeakRoute(preferred, plugin)

    /**
     * Speaks [word] using [targetLocale] (BCP-47).
     *
     * Queues only the latest utterance while the system TTS engine initializes.
     * Pass `userInitiated = false` for automatic playback so night [quietMode] mutes it cleanly.
     */
    fun speak(
        word: String,
        targetLocale: String = DEFAULT_SPEECH_LOCALE_TAG,
        quietMode: Boolean = false,
        userInitiated: Boolean = true,
        onFailure: (MixReadSpeechFailure) -> Unit = {},
    ) {
        val normalized = word.trim()
        val normalizedLocale = targetLocale.trim().ifEmpty { DEFAULT_SPEECH_LOCALE_TAG }
        if (normalized.isEmpty()) {
            runOnMain { onFailure(MixReadSpeechFailure.EmptyWord) }
            return
        }

        runOnMain {
            if (closed) {
                onFailure(MixReadSpeechFailure.Closed)
                return@runOnMain
            }
            if (shouldSuppressSpeech(quietMode = quietMode, userInitiated = userInitiated)) {
                onFailure(MixReadSpeechFailure.SuppressedByQuietMode)
                return@runOnMain
            }

            cancelActivePlayback(MixReadSpeechFailure.PendingReplaced)
            val plugin = localTtsPlugin
            if (plugin == null) {
                speakWithBundledOrSystem(normalized, normalizedLocale, onFailure)
                return@runOnMain
            }

            val generation = playbackGeneration
            dispatchSpeak(
                word = normalized,
                locale = normalizedLocale,
                preferred = preferredTtsProvider,
                plugin = plugin,
                onPluginErrorFallback = { triggerFallback ->
                    runOnMain {
                        if (!closed && playbackGeneration == generation) {
                            triggerFallback()
                        }
                    }
                },
                fallbackSpeak = { speakWithBundledOrSystem(normalized, normalizedLocale, onFailure) },
            )
        }
    }

    private fun speakWithBundledOrSystem(
        word: String,
        targetLocale: String,
        onFailure: (MixReadSpeechFailure) -> Unit,
    ) {
        if (closed) {
            onFailure(MixReadSpeechFailure.Closed)
            return
        }
        val playedBundled = playBundled(
            word = word,
            targetLocale = targetLocale,
            onFailure = onFailure,
            onFallbackToTts = { speakWithSystemVoice(word, targetLocale, onFailure) },
        )
        if (!playedBundled) {
            speakWithSystemVoice(word, targetLocale, onFailure)
        }
    }

    private fun speakWithSystemVoice(
        word: String,
        targetLocale: String,
        onFailure: (MixReadSpeechFailure) -> Unit,
    ) {
        if (closed) {
            onFailure(MixReadSpeechFailure.Closed)
            return
        }
        when {
            !engineReady && mutableAvailability.value == MixReadSpeechAvailability.Initializing -> {
                pendingSpeech?.onFailure?.invoke(MixReadSpeechFailure.PendingReplaced)
                pendingSpeech = PendingSpeech(word, targetLocale, onFailure)
                if (!initializationStarted) initializeEngine()
            }

            engineReady -> speakReady(word, targetLocale, onFailure)

            mutableAvailability.value == MixReadSpeechAvailability.EngineUnavailable ->
                onFailure(MixReadSpeechFailure.EngineUnavailable)

            mutableAvailability.value == MixReadSpeechAvailability.Closed ->
                onFailure(MixReadSpeechFailure.Closed)

            else -> onFailure(MixReadSpeechFailure.OfflineVoiceUnavailable)
        }
    }

    private fun playBundled(
        word: String,
        targetLocale: String,
        onFailure: (MixReadSpeechFailure) -> Unit,
        onFallbackToTts: () -> Unit,
    ): Boolean {
        val assetPath = mixReadPronunciationAssetPath(word, targetLocale) ?: return false
        val startedAt = SystemClock.elapsedRealtime()
        // Probe and open the asset descriptor before allocating a native MediaPlayer to avoid
        // unnecessary allocations on cache misses (especially for en-GB).
        val descriptor = runCatching { appContext.assets.openFd(assetPath) }.getOrNull() ?: return false
        val player = runCatching { MediaPlayer() }.getOrNull()
        if (player == null) {
            runCatching { descriptor.close() }
            return false
        }
        bundledPlayer = player
        bundledFailureCallback = onFailure

        fun fallback() {
            if (bundledPlayer === player) {
                releaseBundledPlayer(notifyFailure = null)
                onFallbackToTts()
            }
        }

        val prepared = runCatching {
            descriptor.use { source ->
                player.setDataSource(source.fileDescriptor, source.startOffset, source.length)
            }
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            player.setOnPreparedListener {
                if (bundledPlayer === player) {
                    runCatching { player.start() }
                        .onSuccess { debugLog { "bundled start $assetPath in ${SystemClock.elapsedRealtime() - startedAt}ms" } }
                        .onFailure { fallback() }
                }
            }
            player.setOnCompletionListener {
                if (bundledPlayer === player) {
                    debugLog { "bundled done $assetPath" }
                    releaseBundledPlayer(notifyFailure = null)
                }
            }
            player.setOnErrorListener { _, _, _ ->
                fallback()
                true
            }
            player.prepareAsync()
        }.isSuccess

        if (!prepared) {
            releaseBundledPlayer(notifyFailure = null)
        }
        return prepared
    }

    private fun releaseBundledPlayer(notifyFailure: MixReadSpeechFailure?) {
        val player = bundledPlayer
        val callback = bundledFailureCallback
        bundledPlayer = null
        bundledFailureCallback = null
        if (player != null) {
            runCatching { player.setOnPreparedListener(null) }
            runCatching { player.setOnCompletionListener(null) }
            runCatching { player.setOnErrorListener(null) }
            runCatching { player.release() }
        }
        if (notifyFailure != null) {
            callback?.invoke(notifyFailure)
        }
    }

    private fun cancelActivePlayback(reason: MixReadSpeechFailure) {
        playbackGeneration++
        releaseBundledPlayer(notifyFailure = reason)
        pendingSpeech?.onFailure?.invoke(reason)
        pendingSpeech = null
        val pendingCallbacks = failureCallbacks.values.toList()
        failureCallbacks.clear()
        pendingCallbacks.forEach { it(reason) }
        runCatching { localTtsPlugin?.stop() }
        runCatching { engine?.stop() }
    }

    /** Stops any bundled or TTS playback and cancels pending callbacks without closing the engine. */
    fun stop() {
        runOnMain {
            if (closed) return@runOnMain
            cancelActivePlayback(MixReadSpeechFailure.Cancelled)
        }
    }

    /** Releases all `MediaPlayer`, `TextToSpeech`, plugin, listener, and cache resources permanently. */
    override fun close() {
        runOnMain {
            var shouldClose = false
            var pluginToRelease: LocalTtsPlugin? = null
            synchronized(pluginLock) {
                if (!closed) {
                    closed = true
                    shouldClose = true
                    pluginToRelease = localTtsPlugin
                    localTtsPlugin = null
                    preferredTtsProvider = TtsProviderKind.SYSTEM_OS
                }
            }
            if (!shouldClose) return@runOnMain
            cancelActivePlayback(MixReadSpeechFailure.Closed)
            pluginToRelease?.let { plugin ->
                runCatching { plugin.stop() }
                runCatching { plugin.release() }
            }
            val tts = engine
            engine = null
            if (tts != null) {
                runCatching { tts.setOnUtteranceProgressListener(null) }
                runCatching { tts.stop() }
                runCatching { tts.shutdown() }
            }
            engineReady = false
            selectedVoice = null
            activeLocaleKey = ""
            voiceCache.clear()
            mainHandler.removeCallbacksAndMessages(null)
            mutableAvailability.value = MixReadSpeechAvailability.Closed
        }
    }

    private fun onEngineInitialized(status: Int) {
        if (closed) return
        val tts = engine
        if (status != TextToSpeech.SUCCESS || tts == null) {
            setUnavailable(MixReadSpeechAvailability.EngineUnavailable)
            return
        }
        engineReady = true
        runCatching {
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    debugLog { "start $utteranceId" }
                }

                override fun onDone(utteranceId: String?) {
                    debugLog { "done $utteranceId" }
                    mainHandler.post { utteranceId?.let(failureCallbacks::remove) }
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    debugLog { "stop $utteranceId interrupted=$interrupted" }
                    mainHandler.post { utteranceId?.let(failureCallbacks::remove) }
                }

                @Deprecated("Deprecated in Android")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { failUtterance(utteranceId) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    mainHandler.post { failUtterance(utteranceId) }
                }
            })
        }

        val initialLocaleTag = pendingSpeech?.targetLocale ?: DEFAULT_SPEECH_LOCALE_TAG
        if (!selectOfflineVoice(tts, initialLocaleTag)) {
            setUnavailable(MixReadSpeechAvailability.OfflineVoiceUnavailable)
            return
        }
        mutableAvailability.value = MixReadSpeechAvailability.Ready
        pendingSpeech?.let { pending ->
            pendingSpeech = null
            speakReady(pending.word, pending.targetLocale, pending.onFailure)
        }
    }

    private fun selectOfflineVoice(tts: TextToSpeech, targetLocaleTag: String): Boolean {
        val parts = parseSpeechLocaleParts(targetLocaleTag)
        if (parts.localeKey == activeLocaleKey && selectedVoice != null) return true

        val voice = voiceCache.getOrResolve(parts.localeKey) {
            try {
                val installedVoices = tts.voices.orEmpty()
                val picked = pickPreferredOfflineVoice(
                    voices = installedVoices,
                    targetLanguage = parts.language,
                    targetCountry = parts.country,
                    targetScript = parts.script,
                    languageOf = { it.locale.language },
                    countryOf = { it.locale.country },
                    scriptOf = { it.locale.script },
                    isNetworkRequired = { it.isNetworkConnectionRequired },
                    isNotInstalled = {
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in it.features.orEmpty()
                    },
                    qualityOf = { it.quality },
                    latencyOf = { it.latency },
                )
                VoiceLookupResult.Resolved(picked)
            } catch (_: RuntimeException) {
                VoiceLookupResult.TransientError
            }
        }

        val voiceStatus = voice?.let {
            runCatching { tts.setVoice(it) }.getOrDefault(TextToSpeech.ERROR)
        }
        if (voice == null || voiceStatus != TextToSpeech.SUCCESS) {
            if (voice != null) {
                voiceCache.remove(parts.localeKey)
            }
            activeLocaleKey = parts.localeKey
            selectedVoice = null
            return false
        }
        selectedVoice = voice
        activeLocaleKey = parts.localeKey
        debugLog {
            "ready requested=${parts.localeKey} actual=${voice.locale} offline=${!voice.isNetworkConnectionRequired}"
        }
        return true
    }

    private fun setUnavailable(state: MixReadSpeechAvailability) {
        mutableAvailability.value = state
        val failure = if (state == MixReadSpeechAvailability.EngineUnavailable) {
            MixReadSpeechFailure.EngineUnavailable
        } else {
            MixReadSpeechFailure.OfflineVoiceUnavailable
        }
        pendingSpeech?.onFailure?.invoke(failure)
        pendingSpeech = null
    }

    private fun speakReady(
        word: String,
        targetLocale: String,
        onFailure: (MixReadSpeechFailure) -> Unit,
    ) {
        val tts = engine
        if (tts == null || !selectOfflineVoice(tts, targetLocale)) {
            mutableAvailability.value = if (tts == null) {
                MixReadSpeechAvailability.EngineUnavailable
            } else {
                MixReadSpeechAvailability.OfflineVoiceUnavailable
            }
            onFailure(
                if (tts == null) {
                    MixReadSpeechFailure.EngineUnavailable
                } else {
                    MixReadSpeechFailure.OfflineVoiceUnavailable
                },
            )
            return
        }
        mutableAvailability.value = MixReadSpeechAvailability.Ready
        val utteranceId = UUID.randomUUID().toString()
        failureCallbacks[utteranceId] = onFailure
        val result = try {
            tts.speak(word, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId)
        } catch (_: RuntimeException) {
            TextToSpeech.ERROR
        }
        if (result != TextToSpeech.SUCCESS) {
            failureCallbacks.remove(utteranceId)
            onFailure(MixReadSpeechFailure.SpeakRejected)
        }
    }

    private fun failUtterance(utteranceId: String?) {
        utteranceId?.let(failureCallbacks::remove)?.invoke(MixReadSpeechFailure.SpeakFailed)
    }

    private inline fun debugLog(message: () -> String) {
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, message())
        }
    }

    private data class PendingSpeech(
        val word: String,
        val targetLocale: String,
        val onFailure: (MixReadSpeechFailure) -> Unit,
    )

    companion object {
        const val DEFAULT_LOCALE_TAG = DEFAULT_SPEECH_LOCALE_TAG
        private const val TAG = "MixReadSpeech"

        internal fun resolveSpeakRoute(
            preferred: TtsProviderKind,
            plugin: LocalTtsPlugin?,
        ): TtsRouteDecision = TtsRouter.decide(
            preferred,
            plugin,
            TtsRouter.MAX_LOCAL_NEURAL_COLD_START_MS,
        )

        internal fun dispatchSpeak(
            word: String,
            locale: String,
            preferred: TtsProviderKind,
            plugin: LocalTtsPlugin?,
            onPluginErrorFallback: (() -> Unit) -> Unit = { it() },
            fallbackSpeak: () -> Unit,
        ): TtsRouteDecision {
            val decision = resolveSpeakRoute(preferred = preferred, plugin = plugin)
            if (decision.provider != TtsProviderKind.LOCAL_NEURAL_PLUGIN || plugin == null) {
                fallbackSpeak()
                return decision
            }
            var fallbackTriggered = false
            val handled = runCatching {
                plugin.speak(
                    word,
                    locale,
                    onComplete = {},
                    onError = {
                        onPluginErrorFallback {
                            if (!fallbackTriggered) {
                                fallbackTriggered = true
                                fallbackSpeak()
                            }
                        }
                    },
                )
            }.getOrDefault(false)
            if (!handled && !fallbackTriggered) {
                fallbackTriggered = true
                fallbackSpeak()
            }
            return decision
        }
    }
}

enum class MixReadSpeechAvailability {
    Initializing,
    Ready,
    OfflineVoiceUnavailable,
    EngineUnavailable,
    Closed,
}

enum class MixReadSpeechFailure {
    EmptyWord,
    SuppressedByQuietMode,
    PendingReplaced,
    Cancelled,
    OfflineVoiceUnavailable,
    EngineUnavailable,
    SpeakRejected,
    SpeakFailed,
    Closed,
}
