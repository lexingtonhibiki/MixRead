package io.legado.app.platform.mixread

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
import io.legado.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

private val ASSET_SEPARATOR = Regex("[^a-z0-9]+")

internal fun mixReadPronunciationSlug(english: String): String =
    english.lowercase(Locale.ROOT).replace(ASSET_SEPARATOR, "-").trim('-')

class MixReadSpeech(context: Context) : AutoCloseable {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutableAvailability = MutableStateFlow(MixReadSpeechAvailability.Initializing)
    private val failureCallbacks = mutableMapOf<String, (MixReadSpeechFailure) -> Unit>()

    val availability: StateFlow<MixReadSpeechAvailability> = mutableAvailability.asStateFlow()

    private var bundledPlayer: MediaPlayer? = null
    private var engine: TextToSpeech? = null
    private var initializationStarted = false
    private var selectedVoice: Voice? = null
    private var pendingSpeech: PendingSpeech? = null
    private var closed = false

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

    /** Queues only the latest word while the system engine initializes. */
    fun speak(
        word: String,
        onFailure: (MixReadSpeechFailure) -> Unit = {},
    ) {
        val normalized = word.trim()
        if (normalized.isEmpty()) {
            mainHandler.post { onFailure(MixReadSpeechFailure.EmptyWord) }
            return
        }

        mainHandler.post {
            if (closed) {
                onFailure(MixReadSpeechFailure.Closed)
                return@post
            }
            releaseBundledPlayer()
            if (playBundled(normalized) { speakWithSystemVoice(normalized, onFailure) }) {
                pendingSpeech?.onFailure?.invoke(MixReadSpeechFailure.PendingReplaced)
                pendingSpeech = null
                engine?.stop()
            } else {
                speakWithSystemVoice(normalized, onFailure)
            }
        }
    }

    private fun speakWithSystemVoice(word: String, onFailure: (MixReadSpeechFailure) -> Unit) {
        when (mutableAvailability.value) {
            MixReadSpeechAvailability.Initializing -> {
                pendingSpeech?.onFailure?.invoke(MixReadSpeechFailure.PendingReplaced)
                pendingSpeech = PendingSpeech(word, onFailure)
                if (!initializationStarted) initializeEngine()
            }

            MixReadSpeechAvailability.Ready -> speakReady(word, onFailure)
            MixReadSpeechAvailability.EnglishOfflineVoiceUnavailable ->
                onFailure(MixReadSpeechFailure.EnglishOfflineVoiceUnavailable)

            MixReadSpeechAvailability.EngineUnavailable ->
                onFailure(MixReadSpeechFailure.EngineUnavailable)

            MixReadSpeechAvailability.Closed -> onFailure(MixReadSpeechFailure.Closed)
        }
    }

    private fun playBundled(word: String, onError: () -> Unit): Boolean {
        val name = mixReadPronunciationSlug(word)
        if (name.isEmpty()) return false
        val startedAt = SystemClock.elapsedRealtime()
        val player = runCatching { MediaPlayer() }.getOrNull() ?: return false
        bundledPlayer = player

        fun fail() {
            if (bundledPlayer === player) {
                releaseBundledPlayer()
                onError()
            }
        }

        val ready = runCatching {
            appContext.assets.openFd("mixread/pronunciation/en-us/$name.mp3").use { source ->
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
                        .onSuccess {
                            if (BuildConfig.DEBUG) {
                                val elapsedMs = SystemClock.elapsedRealtime() - startedAt
                                Log.d("MixReadSpeech", "bundled start $name in ${elapsedMs}ms")
                            }
                        }
                        .onFailure { fail() }
                }
            }
            player.setOnCompletionListener {
                if (bundledPlayer === player) {
                    if (BuildConfig.DEBUG) Log.d("MixReadSpeech", "bundled done $name")
                    releaseBundledPlayer()
                }
            }
            player.setOnErrorListener { _, _, _ ->
                fail()
                true
            }
            player.prepareAsync()
        }.isSuccess
        if (!ready) releaseBundledPlayer()
        return ready
    }

    private fun releaseBundledPlayer() {
        val player = bundledPlayer
        bundledPlayer = null
        player?.release()
    }

    fun stop() {
        mainHandler.post {
            releaseBundledPlayer()
            pendingSpeech?.onFailure?.invoke(MixReadSpeechFailure.Cancelled)
            pendingSpeech = null
            failureCallbacks.values.toList().forEach { it(MixReadSpeechFailure.Cancelled) }
            failureCallbacks.clear()
            engine?.stop()
        }
    }

    override fun close() {
        mainHandler.post {
            if (closed) return@post
            closed = true
            releaseBundledPlayer()
            pendingSpeech?.onFailure?.invoke(MixReadSpeechFailure.Closed)
            pendingSpeech = null
            failureCallbacks.values.toList().forEach { it(MixReadSpeechFailure.Closed) }
            failureCallbacks.clear()
            engine?.stop()
            engine?.shutdown()
            engine = null
            selectedVoice = null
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

        val languageStatus = runCatching { tts.setLanguage(Locale.US) }
            .getOrDefault(TextToSpeech.ERROR)
        if (languageStatus < TextToSpeech.LANG_AVAILABLE) {
            setUnavailable(MixReadSpeechAvailability.EnglishOfflineVoiceUnavailable)
            return
        }

        val voice = try {
            tts.voices.orEmpty()
                .asSequence()
                .filter { it.locale.language == Locale.US.language }
                .filter { it.locale.country == Locale.US.country }
                .filterNot { it.isNetworkConnectionRequired }
                .filterNot { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in it.features.orEmpty() }
                .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.latency })
                .firstOrNull()
        } catch (_: RuntimeException) {
            null
        }

        val voiceStatus = voice?.let { runCatching { tts.setVoice(it) }.getOrDefault(TextToSpeech.ERROR) }
        if (voice == null || voiceStatus != TextToSpeech.SUCCESS) {
            setUnavailable(MixReadSpeechAvailability.EnglishOfflineVoiceUnavailable)
            return
        }

        selectedVoice = voice
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (BuildConfig.DEBUG) Log.d("MixReadSpeech", "start $utteranceId")
            }

            override fun onDone(utteranceId: String?) {
                if (BuildConfig.DEBUG) Log.d("MixReadSpeech", "done $utteranceId")
                mainHandler.post { utteranceId?.let(failureCallbacks::remove) }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (BuildConfig.DEBUG) Log.d("MixReadSpeech", "stop $utteranceId interrupted=$interrupted")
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
        mutableAvailability.value = MixReadSpeechAvailability.Ready
        if (BuildConfig.DEBUG) Log.d("MixReadSpeech", "ready locale=${voice.locale} offline=${!voice.isNetworkConnectionRequired}")
        pendingSpeech?.let { pending ->
            pendingSpeech = null
            speakReady(pending.word, pending.onFailure)
        }
    }

    private fun setUnavailable(state: MixReadSpeechAvailability) {
        mutableAvailability.value = state
        pendingSpeech?.onFailure?.invoke(
            if (state == MixReadSpeechAvailability.EngineUnavailable) {
                MixReadSpeechFailure.EngineUnavailable
            } else {
                MixReadSpeechFailure.EnglishOfflineVoiceUnavailable
            },
        )
        pendingSpeech = null
    }

    private fun speakReady(word: String, onFailure: (MixReadSpeechFailure) -> Unit) {
        val tts = engine
        if (tts == null || selectedVoice == null) {
            onFailure(MixReadSpeechFailure.EnglishOfflineVoiceUnavailable)
            return
        }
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

    private data class PendingSpeech(
        val word: String,
        val onFailure: (MixReadSpeechFailure) -> Unit,
    )

}

enum class MixReadSpeechAvailability {
    Initializing,
    Ready,
    EnglishOfflineVoiceUnavailable,
    EngineUnavailable,
    Closed,
}

enum class MixReadSpeechFailure {
    EmptyWord,
    PendingReplaced,
    Cancelled,
    EnglishOfflineVoiceUnavailable,
    EngineUnavailable,
    SpeakRejected,
    SpeakFailed,
    Closed,
}
