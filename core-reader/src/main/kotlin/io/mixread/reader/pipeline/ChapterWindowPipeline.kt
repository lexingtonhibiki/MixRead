package io.mixread.reader.pipeline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * Concurrent 3-chapter preload pipeline inspired by high-speed native readers:
 *
 * 1. `openBook(bookId, chapterIndex, charOffset)` immediately dispatches
 *    `cur`, `cur+1`, and `cur-1` concurrently without waiting for `cur` to finish.
 * 2. Pipeline stages:
 *    `L1 layout LRU -> L1 raw LRU -> L2 disk cache -> L3 remote fetch (+ async atomic write)`
 *    `-> ContentPurifier -> MixReadChapterPlanner -> streaming MixReadPaginator`.
 * 3. Monotonic `generation` counter cancels all stale in-flight jobs and clears
 *    old-generation layout entries whenever theme, dark mode, lexicon, density,
 *    or vocab tier changes, while retaining raw chapter text to avoid re-fetching.
 */
class ChapterWindowPipeline<TPlan, TPage>(
    private val scope: CoroutineScope,
    private val diskCache: ChapterDiskCache,
    private val catalogResolver: ChapterCatalogResolver,
    private val fetcher: ChapterContentFetcher,
    private val planner: ChapterMixReadPlanner<TPlan>,
    private val paginator: ChapterPaginator<TPlan, TPage>,
    initialLayoutConfig: ChapterLayoutConfig,
    private val purifier: ChapterContentPurifier = ChapterContentPurifier { _, raw -> raw },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val prefetchDispatcher: CoroutineDispatcher = ioDispatcher,
    private val layoutDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val maxLayoutChapters: Int = DEFAULT_MAX_LAYOUT_CHAPTERS,
    private val maxRawChapters: Int = DEFAULT_MAX_RAW_CHAPTERS,
    private val firstFrameTracker: ReaderFirstFrameTracker? = null,
    private val onFirstPageReady: ((PreparedChapter<TPage>) -> Unit)? = null,
    private val pageOffsetResolver: ((pages: List<TPage>, charOffset: Int) -> Int)? = null,
) {
    init {
        require(maxLayoutChapters >= 1) { "maxLayoutChapters must be >= 1" }
        require(maxRawChapters >= 1) { "maxRawChapters must be >= 1" }
    }

    private data class RawChapterKey(
        val bookId: String,
        val chapterIndex: Int,
        val chapterUrl: String,
        val chapterTitle: String,
    )

    private data class LayoutCacheKey(
        val bookId: String,
        val chapterIndex: Int,
        val generation: Long,
        val layoutConfig: ChapterLayoutConfig,
    )

    private data class InFlightKey(
        val bookId: String,
        val chapterIndex: Int,
        val generation: Long,
    )

    private class TrackedJob(
        val slot: ChapterWindowSlot,
        targetCharOffset: Int,
        val generation: Long,
    ) {
        val isCurrent = AtomicBoolean(slot == ChapterWindowSlot.CURRENT)
        val cancelled = AtomicBoolean(false)
        val charOffset = AtomicInteger(targetCharOffset)

        @Volatile
        var job: Job? = null
    }

    private val stateLock = Any()
    private var currentGeneration: Long = 0L
    private var currentLayoutConfig: ChapterLayoutConfig = initialLayoutConfig
    private var activeBookId: String? = null
    private var activeChapterIndex: Int = 0
    private var activeCharOffset: Int = 0

    // Access-ordered LRU caches guarded exclusively by stateLock.
    private val layoutLru = object : LinkedHashMap<LayoutCacheKey, PreparedChapter<TPage>>(
        maxLayoutChapters + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<LayoutCacheKey, PreparedChapter<TPage>>?,
        ): Boolean = size > maxLayoutChapters
    }

    private val rawLru = object : LinkedHashMap<RawChapterKey, String>(
        maxRawChapters + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RawChapterKey, String>?): Boolean =
            size > maxRawChapters
    }

    private val inFlightJobs = HashMap<InFlightKey, TrackedJob>()
    private val _windowState = MutableStateFlow(ChapterWindowState<TPage>())
    val windowState: StateFlow<ChapterWindowState<TPage>> = _windowState.asStateFlow()

    fun currentGeneration(): Long = synchronized(stateLock) { currentGeneration }

    fun layoutCacheSize(): Int = synchronized(stateLock) { layoutLru.size }

    fun rawCacheSize(): Int = synchronized(stateLock) { rawLru.size }

    /**
     * Opens [bookId] at [chapterIndex]/[charOffset] and immediately dispatches
     * concurrent loads for `cur`, `cur+1`, and `cur-1`.
     */
    fun openBook(
        bookId: String,
        chapterIndex: Int,
        charOffset: Int = 0,
    ) {
        require(chapterIndex >= 0) { "chapterIndex must be non-negative, got $chapterIndex" }
        val safeOffset = charOffset.coerceAtLeast(0)
        dispatchWindow(
            bookId = bookId,
            chapterIndex = chapterIndex,
            charOffset = safeOffset,
            tracker = firstFrameTracker,
        )
    }

    /**
     * Applies a new layout/MixRead config. When changed, increments `generation`,
     * cancels all obsolete in-flight jobs, drops stale layout cache entries,
     * preserves raw text cache, and reloads the active 3-chapter window anchored
     * at [anchorCharOffset] (falling back to the stored active anchor offset).
     */
    fun updateLayoutConfig(
        newConfig: ChapterLayoutConfig,
        reloadActiveWindow: Boolean = true,
        anchorCharOffset: Int? = null,
    ): Long {
        val jobsToCancel: List<Job>
        val nextGen: Long
        val bookId: String?
        val chapterIndex: Int
        val charOffset: Int

        synchronized(stateLock) {
            val resolvedOffset = (anchorCharOffset ?: activeCharOffset).coerceAtLeast(0)
            if (newConfig == currentLayoutConfig) {
                if (anchorCharOffset != null) {
                    activeCharOffset = resolvedOffset
                }
                return currentGeneration
            }
            currentLayoutConfig = newConfig
            activeCharOffset = resolvedOffset
            nextGen = ++currentGeneration
            layoutLru.clear()
            jobsToCancel = drainAllInFlightLocked()
            bookId = activeBookId
            chapterIndex = activeChapterIndex
            charOffset = resolvedOffset
        }

        cancelJobs(jobsToCancel, "Superseded by generation $nextGen")

        if (reloadActiveWindow && bookId != null) {
            dispatchWindow(
                bookId = bookId,
                chapterIndex = chapterIndex,
                charOffset = charOffset,
                tracker = null,
            )
        } else {
            _windowState.value = _windowState.value.copy(
                generation = nextGen,
                targetCharOffset = charOffset,
            )
        }
        return nextGen
    }

    /**
     * Forces a generation bump even if [ChapterLayoutConfig] fields match
     * (for example, after word familiarity stage transitions or external lexicon edits).
     */
    fun bumpGeneration(
        reloadActiveWindow: Boolean = true,
        anchorCharOffset: Int? = null,
    ): Long {
        val jobsToCancel: List<Job>
        val nextGen: Long
        val bookId: String?
        val chapterIndex: Int
        val charOffset: Int

        synchronized(stateLock) {
            val resolvedOffset = (anchorCharOffset ?: activeCharOffset).coerceAtLeast(0)
            activeCharOffset = resolvedOffset
            nextGen = ++currentGeneration
            layoutLru.clear()
            jobsToCancel = drainAllInFlightLocked()
            bookId = activeBookId
            chapterIndex = activeChapterIndex
            charOffset = resolvedOffset
        }

        cancelJobs(jobsToCancel, "Generation bumped to $nextGen")

        if (reloadActiveWindow && bookId != null) {
            dispatchWindow(
                bookId = bookId,
                chapterIndex = chapterIndex,
                charOffset = charOffset,
                tracker = null,
            )
        } else {
            _windowState.value = _windowState.value.copy(
                generation = nextGen,
                bookId = bookId,
                targetChapterIndex = chapterIndex,
                targetCharOffset = charOffset,
            )
        }
        return nextGen
    }

    /**
     * Invalidates raw text (e.g., after purify-rule changes or book reload) and
     * bumps generation so the active window re-reads from disk/source cleanly.
     */
    fun invalidateRawCache(
        bookId: String? = null,
        reloadActiveWindow: Boolean = true,
    ): Long {
        synchronized(stateLock) {
            if (bookId == null) {
                rawLru.clear()
            } else {
                rawLru.entries.removeAll { it.key.bookId == bookId }
            }
        }
        return bumpGeneration(reloadActiveWindow = reloadActiveWindow)
    }

    /**
     * Cancels all in-flight pipeline work without shutting down the caller's [scope].
     */
    fun cancelAll() {
        val jobsToCancel = synchronized(stateLock) {
            activeBookId = null
            drainAllInFlightLocked()
        }
        cancelJobs(jobsToCancel, "Pipeline cancelled")
    }

    fun clearMemoryCache() {
        synchronized(stateLock) {
            layoutLru.clear()
            rawLru.clear()
        }
    }

    private fun dispatchWindow(
        bookId: String,
        chapterIndex: Int,
        charOffset: Int,
        tracker: ReaderFirstFrameTracker?,
    ) {
        val targets = buildWindowTargets(chapterIndex)
        val targetIndices = targets.mapTo(HashSet(targets.size)) { it.second }

        val jobsToCancel = ArrayList<Job>()
        val jobsToLaunch = ArrayList<Pair<ChapterWindowSlot, Int>>(targets.size)
        val gen: Long
        val layout: ChapterLayoutConfig
        val initialSnapshot: ChapterWindowState<TPage>
        var cachedCurrent: PreparedChapter<TPage>? = null

        synchronized(stateLock) {
            gen = currentGeneration
            layout = currentLayoutConfig
            activeBookId = bookId
            activeChapterIndex = chapterIndex
            activeCharOffset = charOffset

            // Cancel stale-generation, different-book, or out-of-window jobs.
            val iterator = inFlightJobs.entries.iterator()
            while (iterator.hasNext()) {
                val (key, tracked) = iterator.next()
                val keep = key.generation == gen &&
                    key.bookId == bookId &&
                    key.chapterIndex in targetIndices
                if (!keep) {
                    tracked.cancelled.set(true)
                    tracked.job?.let(jobsToCancel::add)
                    iterator.remove()
                }
            }

            var cachedNext: PreparedChapter<TPage>? = null
            var cachedPrev: PreparedChapter<TPage>? = null

            // Check L1 layout cache and existing in-flight tasks in priority order: cur, cur+1, cur-1.
            for ((slot, targetIdx) in targets) {
                val layoutKey = LayoutCacheKey(bookId, targetIdx, gen, layout)
                val cached = layoutLru[layoutKey]
                if (cached != null) {
                    when (slot) {
                        ChapterWindowSlot.CURRENT -> {
                            val resolved = when {
                                cached.charOffset == charOffset -> cached.copy(
                                    cacheSource = ChapterCacheSource.MEMORY_LAYOUT,
                                )

                                pageOffsetResolver != null -> {
                                    val maxIdx = (cached.pages.size - 1).coerceAtLeast(0)
                                    val newPageIdx = pageOffsetResolver.invoke(cached.pages, charOffset)
                                        .coerceIn(0, maxIdx)
                                    cached.copy(
                                        cacheSource = ChapterCacheSource.MEMORY_LAYOUT,
                                        initialPageIndex = newPageIdx,
                                        charOffset = charOffset,
                                    )
                                }

                                else -> null
                            }
                            if (resolved != null) {
                                cachedCurrent = resolved
                                continue
                            }
                        }

                        ChapterWindowSlot.NEXT -> {
                            cachedNext = cached.copy(cacheSource = ChapterCacheSource.MEMORY_LAYOUT)
                            continue
                        }

                        ChapterWindowSlot.PREVIOUS -> {
                            cachedPrev = cached.copy(cacheSource = ChapterCacheSource.MEMORY_LAYOUT)
                            continue
                        }
                    }
                }

                val flightKey = InFlightKey(bookId, targetIdx, gen)
                val existing = inFlightJobs[flightKey]
                if (existing != null && existing.job?.isActive == true) {
                    if (slot == ChapterWindowSlot.CURRENT) {
                        existing.charOffset.set(charOffset)
                        existing.isCurrent.set(true)
                    }
                    continue
                }

                jobsToLaunch.add(slot to targetIdx)
            }

            initialSnapshot = ChapterWindowState(
                bookId = bookId,
                generation = gen,
                targetChapterIndex = chapterIndex,
                targetCharOffset = charOffset,
                isLoading = cachedCurrent == null,
                currentChapter = cachedCurrent,
                nextChapter = cachedNext,
                previousChapter = cachedPrev,
                error = null,
            )
        }

        cancelJobs(jobsToCancel, "Out of reading window")
        _windowState.value = initialSnapshot

        val hitCur = cachedCurrent
        if (hitCur != null) {
            tracker?.report(
                phase = ReaderStartupFramePhase.CONTENT,
                chapterIndex = chapterIndex,
                cacheSource = ChapterCacheSource.MEMORY_LAYOUT,
            )
            onFirstPageReady?.invoke(hitCur)
        } else {
            tracker?.report(
                phase = ReaderStartupFramePhase.LOADING,
                chapterIndex = chapterIndex,
            )
        }

        // Launch cur, cur+1, cur-1 back-to-back with ZERO intervening await().
        for ((slot, targetIdx) in jobsToLaunch) {
            val flightKey = InFlightKey(bookId, targetIdx, gen)
            val tracked = TrackedJob(
                slot = slot,
                targetCharOffset = if (slot == ChapterWindowSlot.CURRENT) charOffset else 0,
                generation = gen,
            )
            val registered = synchronized(stateLock) {
                if (currentGeneration != gen || activeBookId != bookId) {
                    false
                } else {
                    inFlightJobs[flightKey]?.let { old ->
                        old.cancelled.set(true)
                        old.job?.cancel(CancellationException("Replaced by newer slot task"))
                    }
                    inFlightJobs[flightKey] = tracked
                    true
                }
            }
            if (!registered) continue

            val dispatch = if (slot == ChapterWindowSlot.CURRENT) ioDispatcher else prefetchDispatcher
            val job = scope.launch(dispatch) {
                if (tracked.cancelled.get()) return@launch
                try {
                    loadChapter(
                        bookId = bookId,
                        chapterIndex = targetIdx,
                        generation = gen,
                        layoutConfig = layout,
                        tracked = tracked,
                        tracker = tracker,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    publishErrorIfCurrent(
                        bookId = bookId,
                        chapterIndex = targetIdx,
                        generation = gen,
                        tracked = tracked,
                        reason = error.message ?: error::class.simpleName.orEmpty(),
                        cause = error,
                    )
                } finally {
                    synchronized(stateLock) {
                        if (inFlightJobs[flightKey] === tracked) {
                            inFlightJobs.remove(flightKey)
                        }
                    }
                }
            }
            tracked.job = job
            if (tracked.cancelled.get() || isGenerationStale(gen)) {
                job.cancel(CancellationException("Cancelled immediately after launch"))
            }
        }
    }

    private suspend fun loadChapter(
        bookId: String,
        chapterIndex: Int,
        generation: Long,
        layoutConfig: ChapterLayoutConfig,
        tracked: TrackedJob,
        tracker: ReaderFirstFrameTracker?,
    ) {
        coroutineContext.ensureActive()
        val chapter = catalogResolver.resolveChapter(bookId, chapterIndex)
        coroutineContext.ensureActive()
        if (isGenerationStale(generation)) return
        if (chapter == null) {
            publishErrorIfCurrent(
                bookId = bookId,
                chapterIndex = chapterIndex,
                generation = generation,
                tracked = tracked,
                reason = "chapter_not_found",
                cause = null,
            )
            return
        }

        val (rawContent, source) = loadRawContent(chapter) ?: run {
            publishErrorIfCurrent(
                bookId = bookId,
                chapterIndex = chapterIndex,
                generation = generation,
                tracked = tracked,
                reason = "empty_or_unavailable",
                cause = null,
            )
            return
        }

        coroutineContext.ensureActive()
        if (isGenerationStale(generation)) return

        val purified = purifier.purify(chapter, rawContent)
        coroutineContext.ensureActive()
        if (isGenerationStale(generation)) return

        val plan = withContext(layoutDispatcher) {
            coroutineContext.ensureActive()
            planner.plan(chapter, purified, layoutConfig)
        }
        coroutineContext.ensureActive()
        if (isGenerationStale(generation)) return

        val targetOffset = if (tracked.isCurrent.get()) tracked.charOffset.get() else 0
        val firstPageDelivered = AtomicBoolean(false)

        val paginated = withContext(layoutDispatcher) {
            coroutineContext.ensureActive()
            paginator.paginate(
                chapter = chapter,
                plan = plan,
                layoutConfig = layoutConfig,
                targetCharOffset = targetOffset,
            ) { firstPage, _ ->
                if (!tracked.isCurrent.get()) return@paginate
                if (isGenerationStale(generation)) return@paginate
                if (!firstPageDelivered.compareAndSet(false, true)) return@paginate

                val partial = PreparedChapter(
                    chapter = chapter,
                    generation = generation,
                    layoutConfig = layoutConfig,
                    cacheSource = source,
                    pages = listOf(firstPage),
                    initialPageIndex = 0,
                    charOffset = tracked.charOffset.get(),
                    isComplete = false,
                )
                if (publishFirstScreenIfCurrent(bookId, chapterIndex, generation, partial)) {
                    tracker?.report(
                        phase = ReaderStartupFramePhase.CONTENT,
                        chapterIndex = chapterIndex,
                        cacheSource = source,
                    )
                    onFirstPageReady?.invoke(partial)
                }
            }
        }

        coroutineContext.ensureActive()
        val complete = PreparedChapter(
            chapter = chapter,
            generation = generation,
            layoutConfig = layoutConfig,
            cacheSource = source,
            pages = paginated.pages,
            initialPageIndex = paginated.initialPageIndex,
            charOffset = if (tracked.isCurrent.get()) tracked.charOffset.get() else 0,
            isComplete = true,
        )

        val committed = commitCompleteChapter(
            bookId = bookId,
            chapterIndex = chapterIndex,
            generation = generation,
            layoutConfig = layoutConfig,
            prepared = complete,
        )

        if (committed && tracked.isCurrent.get() && !firstPageDelivered.get()) {
            tracker?.report(
                phase = ReaderStartupFramePhase.CONTENT,
                chapterIndex = chapterIndex,
                cacheSource = source,
            )
            onFirstPageReady?.invoke(complete)
        }
    }

    private suspend fun loadRawContent(chapter: ChapterRef): Pair<String, ChapterCacheSource>? {
        val rawKey = RawChapterKey(
            bookId = chapter.bookId,
            chapterIndex = chapter.chapterIndex,
            chapterUrl = chapter.chapterUrl,
            chapterTitle = chapter.chapterTitle,
        )

        synchronized(stateLock) {
            rawLru[rawKey]
        }?.let { cachedRaw ->
            return cachedRaw to ChapterCacheSource.MEMORY_RAW
        }

        val bookKey = chapter.toCacheBookKey()
        val chapterKey = chapter.toCacheChapterKey()

        val diskHit = diskCache.read(bookKey, chapterKey)
        coroutineContext.ensureActive()
        if (!diskHit.isNullOrEmpty()) {
            synchronized(stateLock) {
                rawLru[rawKey] = diskHit
            }
            return diskHit to ChapterCacheSource.DISK
        }

        val fetched = fetcher.fetchContent(chapter)
        coroutineContext.ensureActive()
        if (fetched.isNullOrEmpty()) return null

        synchronized(stateLock) {
            rawLru[rawKey] = fetched
        }
        // Persist asynchronously off the first-frame render path; atomic .tmp -> renameTo.
        scope.launch(ioDispatcher) {
            runCatching { diskCache.write(bookKey, chapterKey, fetched) }
        }
        return fetched to ChapterCacheSource.REMOTE
    }

    private fun publishFirstScreenIfCurrent(
        bookId: String,
        chapterIndex: Int,
        generation: Long,
        partial: PreparedChapter<TPage>,
    ): Boolean = synchronized(stateLock) {
        if (generation != currentGeneration ||
            bookId != activeBookId ||
            chapterIndex != activeChapterIndex
        ) {
            return@synchronized false
        }
        val snapshot = _windowState.value
        if (snapshot.currentChapter?.isComplete == true &&
            snapshot.currentChapter.chapter.chapterIndex == chapterIndex &&
            snapshot.currentChapter.generation == generation
        ) {
            return@synchronized false
        }
        _windowState.value = snapshot.copy(
            bookId = bookId,
            generation = generation,
            isLoading = false,
            currentChapter = partial,
            error = null,
        )
        true
    }

    private fun commitCompleteChapter(
        bookId: String,
        chapterIndex: Int,
        generation: Long,
        layoutConfig: ChapterLayoutConfig,
        prepared: PreparedChapter<TPage>,
    ): Boolean = synchronized(stateLock) {
        if (generation != currentGeneration) return@synchronized false

        val layoutKey = LayoutCacheKey(bookId, chapterIndex, generation, layoutConfig)
        layoutLru[layoutKey] = prepared

        if (bookId != activeBookId) return@synchronized false
        val snapshot = _windowState.value
        when (chapterIndex) {
            activeChapterIndex -> {
                _windowState.value = snapshot.copy(
                    bookId = bookId,
                    generation = generation,
                    isLoading = false,
                    currentChapter = prepared,
                    error = null,
                )
            }

            activeChapterIndex + 1 -> {
                _windowState.value = snapshot.copy(
                    nextChapter = prepared,
                )
            }

            activeChapterIndex - 1 -> {
                _windowState.value = snapshot.copy(
                    previousChapter = prepared,
                )
            }

            else -> return@synchronized false
        }
        true
    }

    private fun publishErrorIfCurrent(
        bookId: String,
        chapterIndex: Int,
        generation: Long,
        tracked: TrackedJob,
        reason: String,
        cause: Throwable?,
    ) {
        if (!tracked.isCurrent.get()) return
        synchronized(stateLock) {
            if (generation != currentGeneration ||
                bookId != activeBookId ||
                chapterIndex != activeChapterIndex
            ) {
                return
            }
            _windowState.value = _windowState.value.copy(
                bookId = bookId,
                generation = generation,
                isLoading = false,
                error = ChapterLoadError(chapterIndex = chapterIndex, reason = reason, cause = cause),
            )
        }
    }

    private fun isGenerationStale(generation: Long): Boolean =
        synchronized(stateLock) { generation != currentGeneration }

    private fun drainAllInFlightLocked(): List<Job> {
        val jobs = ArrayList<Job>(inFlightJobs.size)
        for (tracked in inFlightJobs.values) {
            tracked.cancelled.set(true)
            tracked.job?.let(jobs::add)
        }
        inFlightJobs.clear()
        return jobs
    }

    private fun cancelJobs(jobs: List<Job>, reason: String) {
        if (jobs.isEmpty()) return
        val cancellation = CancellationException(reason)
        for (job in jobs) {
            job.cancel(cancellation)
        }
    }

    private fun buildWindowTargets(chapterIndex: Int): List<Pair<ChapterWindowSlot, Int>> {
        val list = ArrayList<Pair<ChapterWindowSlot, Int>>(3)
        list.add(ChapterWindowSlot.CURRENT to chapterIndex)
        list.add(ChapterWindowSlot.NEXT to (chapterIndex + 1))
        if (chapterIndex > 0) {
            list.add(ChapterWindowSlot.PREVIOUS to (chapterIndex - 1))
        }
        return list
    }

    companion object {
        const val DEFAULT_MAX_LAYOUT_CHAPTERS = 5
        const val DEFAULT_MAX_RAW_CHAPTERS = 5
    }
}
