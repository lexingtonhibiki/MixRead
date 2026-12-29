package io.mixread.reader.pipeline

import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

const val READER_FIRST_FRAME_TAG = "ReaderFirstFrame"
const val EXTRA_FIRST_FRAME_STARTED_AT_NANOS = "readerFirstFrameStartedAtNanos"
const val DEFAULT_READER_RENDERER_NAME = "native-view"

enum class ReaderStartupFramePhase(val logValue: String) {
    LOADING("loading"),
    CONTENT("content"),
}

/**
 * Formats telemetry matching R14/R15 `ReaderFirstFrame` logs:
 * `renderer=<name> phase=loading|content durationMs=<float>[ chapterIndex=<i> cacheSource=<s>]`
 *
 * Keeping `Log.i` unstripped via `proguard-rules.pro` allows opt-in Release
 * comparison on RMX3700 via `adb shell setprop log.tag.ReaderFirstFrame INFO`.
 */
fun readerFirstFrameLogMessage(
    durationMillis: Float,
    phase: ReaderStartupFramePhase = ReaderStartupFramePhase.CONTENT,
    renderer: String = DEFAULT_READER_RENDERER_NAME,
    chapterIndex: Int? = null,
    cacheSource: ChapterCacheSource? = null,
): String {
    val safeDuration = durationMillis.coerceAtLeast(0f)
    return buildString(64) {
        append("renderer=")
        append(renderer)
        append(" phase=")
        append(phase.logValue)
        append(" durationMs=")
        append(safeDuration)
        if (chapterIndex != null) {
            append(" chapterIndex=")
            append(chapterIndex)
        }
        if (cacheSource != null) {
            append(" cacheSource=")
            append(cacheSource.logValue)
        }
    }
}

/**
 * Lightweight first-frame probe measuring elapsed time from launch start to the
 * first loading frame and the first non-empty content frame independently.
 */
class ReaderFirstFrameTracker(
    private val startedAtNanos: Long = defaultElapsedRealtimeNanos(),
    private val renderer: String = DEFAULT_READER_RENDERER_NAME,
    private val debugEnabled: Boolean = false,
    private val nanoTime: () -> Long = ::defaultElapsedRealtimeNanos,
    private val isLoggable: () -> Boolean = ::defaultIsLoggable,
    private val logInfo: (tag: String, message: String) -> Unit = ::defaultLogInfo,
) {
    private val loadingReported = AtomicBoolean(false)
    private val contentReported = AtomicBoolean(false)

    fun report(
        phase: ReaderStartupFramePhase = ReaderStartupFramePhase.CONTENT,
        chapterIndex: Int? = null,
        cacheSource: ChapterCacheSource? = null,
    ): Boolean {
        val enabled = debugEnabled || runCatching { isLoggable() }.getOrDefault(false)
        if (!enabled) return false

        when (phase) {
            ReaderStartupFramePhase.LOADING -> {
                if (contentReported.get()) return false
                if (!loadingReported.compareAndSet(false, true)) return false
            }

            ReaderStartupFramePhase.CONTENT -> {
                if (!contentReported.compareAndSet(false, true)) return false
            }
        }

        val elapsedNanos = (nanoTime() - startedAtNanos).coerceAtLeast(0L)
        val durationMillis = elapsedNanos / 1_000_000f
        logInfo(
            READER_FIRST_FRAME_TAG,
            readerFirstFrameLogMessage(
                durationMillis = durationMillis,
                phase = phase,
                renderer = renderer,
                chapterIndex = chapterIndex,
                cacheSource = cacheSource,
            ),
        )
        return true
    }

    fun hasReported(phase: ReaderStartupFramePhase): Boolean = when (phase) {
        ReaderStartupFramePhase.LOADING -> loadingReported.get()
        ReaderStartupFramePhase.CONTENT -> contentReported.get()
    }
}

internal fun defaultElapsedRealtimeNanos(): Long =
    try {
        SystemClock.elapsedRealtimeNanos()
    } catch (_: Throwable) {
        System.nanoTime()
    }

internal fun defaultIsLoggable(): Boolean =
    try {
        Log.isLoggable(READER_FIRST_FRAME_TAG, Log.INFO)
    } catch (_: Throwable) {
        false
    }

internal fun defaultLogInfo(tag: String, message: String) {
    try {
        Log.i(tag, message)
    } catch (_: Throwable) {
        // Ignore stubbed Android Log in pure JVM unit tests.
    }
}
