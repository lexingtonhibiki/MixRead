package io.mixread.core.review

/**
 * Tracks real foreground reading dwell time, maintains the bounded 64-entry prioritized
 * `sessionEncounters` buffer, and drives the bookmark-ribbon gentle review state machine.
 *
 * Design guarantees:
 * - Ignores quick flips (`< 4s` by default), non-finite/negative durations, and background time.
 * - Defaults to `reviewMinutes = 30` (adjustable `10..60`, or disabled completely).
 * - Skipping via「继续读」, turning 2 pages, or waiting 12s incurs ZERO penalty (no skip counter,
 *   no score deduction, no escalating cooldown) and archives a warm reading receipt.
 * - Night eye-care mode (`<= 3500K` or explicit night quiet flag) stays silent inside the reader
 *   and defers a「今夜阅读小结」receipt until the user exits back to the bookshelf.
 */
class MixReadSessionTracker(
    initialConfig: MixReadSessionConfig = MixReadSessionConfig(),
) {
    private var config: MixReadSessionConfig = initialConfig.normalized()
    private var inBackground: Boolean = false

    private var effectiveSeconds: Double = 0.0
    private var hanziCount: Int = 0
    private var totalEncounterCount: Int = 0
    private var lookupCount: Int = 0
    private var newFamiliarCount: Int = 0
    private var currentBookTitle: String = ""
    private var currentChapterTitle: String = ""

    private var state: InvitationState = InvitationState.Reading
    private val encountersByWordId = LinkedHashMap<String, SessionEncounter>()
    private val pendingPageDwell = HashMap<String, PendingPageDwell>()
    private val archivedReceipts = ArrayList<MixReadReadingReceipt>()
    private val recentSessionSummaries = ArrayList<SessionSummarySnapshot>()
    private var receiptSequence: Long = 0L

    private data class PendingPageDwell(
        val pageKey: String,
        var hanziCount: Int,
        var seconds: Double,
        var bookTitle: String,
        var chapterTitle: String,
        val encounters: ArrayList<EncounterInput> = ArrayList(),
    )

    val currentConfig: MixReadSessionConfig get() = config
    val currentState: InvitationState get() = state
    val currentEffectiveSeconds: Double get() = effectiveSeconds
    val currentHanziCount: Int get() = hanziCount
    val currentTotalEncounterCount: Int get() = totalEncounterCount
    val currentLookupCount: Int get() = lookupCount
    val currentNewFamiliarCount: Int get() = newFamiliarCount
    val isInBackground: Boolean get() = inBackground

    fun recordNewFamiliarWords(count: Int = 1) {
        if (count > 0) {
            newFamiliarCount = (newFamiliarCount.toLong() + count.toLong())
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }

    /** Returns up to [MixReadSessionConfig.maxSessionEncounters] unique words sorted by review priority. */
    fun sessionEncounters(): List<SessionEncounter> =
        encountersByWordId.values.sortedWith(MixReadReviewPolicy.encounterPriorityComparator)

    fun archivedReceipts(): List<MixReadReadingReceipt> = archivedReceipts.toList()

    fun recentSessionSummaries(): List<SessionSummarySnapshot> = recentSessionSummaries.toList()

    fun updateConfig(transform: (MixReadSessionConfig) -> MixReadSessionConfig): MixReadSessionConfig {
        config = transform(config).normalized()
        trimEncountersToLimit()
        return config
    }

    fun onBackground() {
        inBackground = true
    }

    fun onForeground() {
        inBackground = false
    }

    /**
     * Records one incremental dwell observation on [pageKey] while the reader stays on that page.
     * Dwell time is buffered until [commitPendingPage] or [recordPageRead] finishes the page, so
     * flipping away in `< minDwellSeconds` discards the quick flip cleanly.
     */
    fun observeForegroundDwell(
        pageKey: String,
        hanziCount: Int,
        deltaSeconds: Double,
        encounters: List<EncounterInput> = emptyList(),
        bookTitle: String = "",
        chapterTitle: String = "",
    ) {
        if (inBackground || !deltaSeconds.isFinite() || deltaSeconds <= 0.0 || pageKey.isBlank()) return
        val bucket = pendingPageDwell.getOrPut(pageKey) {
            PendingPageDwell(
                pageKey = pageKey,
                hanziCount = hanziCount.coerceAtLeast(0),
                seconds = 0.0,
                bookTitle = bookTitle,
                chapterTitle = chapterTitle,
            )
        }
        bucket.hanziCount = maxOf(bucket.hanziCount, hanziCount.coerceAtLeast(0))
        bucket.seconds += deltaSeconds
        if (bookTitle.isNotBlank()) bucket.bookTitle = bookTitle
        if (chapterTitle.isNotBlank()) bucket.chapterTitle = chapterTitle
        if (encounters.isNotEmpty()) bucket.encounters.addAll(encounters)
    }

    /** Flushes a buffered page observation through [recordPageRead] and clears its pending slot. */
    fun commitPendingPage(
        pageKey: String,
        atChapterEnd: Boolean = false,
        isPageBoundary: Boolean = true,
        uiQuiet: Boolean = true,
        eyeCareKelvin: Int = 6500,
        nightQuietOverride: Boolean = false,
        nowMillis: Long = 0L,
        mutedWordIds: Set<String> = emptySet(),
    ): InvitationState {
        val bucket = pendingPageDwell.remove(pageKey) ?: return state
        return recordPageRead(
            pageKey = bucket.pageKey,
            hanziCount = bucket.hanziCount,
            foregroundSeconds = bucket.seconds,
            encounters = bucket.encounters,
            atChapterEnd = atChapterEnd,
            isPageBoundary = isPageBoundary,
            uiQuiet = uiQuiet,
            eyeCareKelvin = eyeCareKelvin,
            nightQuietOverride = nightQuietOverride,
            nowMillis = nowMillis,
            bookTitle = bucket.bookTitle,
            chapterTitle = bucket.chapterTitle,
            mutedWordIds = mutedWordIds,
        )
    }

    /**
     * Records a completed foreground page read.
     * - Quick flips (`< config.minDwellSeconds`) and backgrounded calls never accumulate reading time.
     * - Turning a page while in [InvitationState.Invited] still advances the 2-page auto-fade counter.
     */
    fun recordPageRead(
        pageKey: String = "",
        hanziCount: Int,
        foregroundSeconds: Double,
        encounters: List<EncounterInput> = emptyList(),
        atChapterEnd: Boolean = false,
        isPageBoundary: Boolean = true,
        uiQuiet: Boolean = true,
        eyeCareKelvin: Int = 6500,
        nightQuietOverride: Boolean = false,
        nowMillis: Long = 0L,
        bookTitle: String = "",
        chapterTitle: String = "",
        mutedWordIds: Set<String> = emptySet(),
    ): InvitationState {
        if (pageKey.isNotBlank()) pendingPageDwell.remove(pageKey)
        if (inBackground) return state

        if (bookTitle.isNotBlank()) currentBookTitle = bookTitle
        if (chapterTitle.isNotBlank()) currentChapterTitle = chapterTitle

        // Turning pages while the ribbon is shown dismisses it after ignorePageTurns (default 2).
        if (state is InvitationState.Invited && isPageBoundary) {
            advanceInvitedPageTurn(nowMillis)
        }

        val validDuration = foregroundSeconds.isFinite() && foregroundSeconds >= config.minDwellSeconds
        if (!validDuration) {
            return state
        }

        effectiveSeconds = (effectiveSeconds + foregroundSeconds)
            .coerceIn(0.0, MixReadReviewConstants.MAX_EFFECTIVE_SECONDS)
        this.hanziCount += hanziCount.coerceAtLeast(0)
        for (input in encounters) {
            recordEncounterInternal(input)
        }

        return evaluateTransition(
            atChapterEnd = atChapterEnd,
            isPageBoundary = isPageBoundary,
            uiQuiet = uiQuiet,
            eyeCareKelvin = eyeCareKelvin,
            nightQuietOverride = nightQuietOverride,
            nowMillis = nowMillis,
            mutedWordIds = mutedWordIds,
        )
    }

    /** Records an active word lookup (`OpenWord`), elevating that word to highest review priority. */
    fun recordActiveLookup(
        wordId: String,
        bookKey: String,
        bookTitle: String = "",
        chapterTitle: String = "",
        snippet: String = "",
        nowMillis: Long = 0L,
        isDue: Boolean = false,
        isNew: Boolean = false,
        contextOffset: Int? = null,
    ) {
        if (bookTitle.isNotBlank()) currentBookTitle = bookTitle
        if (chapterTitle.isNotBlank()) currentChapterTitle = chapterTitle
        lookupCount += 1
        recordEncounterInternal(
            EncounterInput(
                wordId = wordId,
                bookKey = bookKey,
                bookTitle = bookTitle,
                chapterTitle = chapterTitle,
                snippet = snippet,
                seenAtMillis = nowMillis,
                tapped = true,
                encounterCount = 1,
                isDue = isDue,
                isNew = isNew,
                contextOffset = contextOffset,
            ),
        )
    }

    /** Advances time-based transitions (12s bookmark-ribbon auto-fade with zero penalty). */
    fun tick(nowMillis: Long): InvitationState {
        val invited = state as? InvitationState.Invited ?: return state
        if (nowMillis >= invited.shownAtMillis &&
            (nowMillis - invited.shownAtMillis) >= config.autoHideMillis
        ) {
            archiveSkippedAndResetCycle(nowMillis = nowMillis, nightQuiet = false)
        }
        return state
    }

    /** Accepts the bookmark-ribbon invitation and enters [InvitationState.Reviewing]. */
    fun acceptInvitation(nowMillis: Long, reviewCount: Int? = null): InvitationState {
        val invited = state as? InvitationState.Invited ?: return state
        val total = (reviewCount ?: invited.suggestedReviewCount).coerceAtLeast(1)
        state = InvitationState.Reviewing(
            totalCount = total,
            completedCount = 0,
            startedAtMillis = nowMillis,
        )
        return state
    }

    /**
     * Explicit user-initiated review start from Reading or QuietSummaryPending.
     * Overrides night silence because the reader actively requested it.
     */
    fun startReviewNow(nowMillis: Long, mutedWordIds: Set<String> = emptySet()): InvitationState {
        val selected = MixReadReviewPolicy.selectSessionReviewItems(
            encounters = sessionEncounters(),
            targetSize = config.effectiveTargetReviewSize,
            mutedWordIds = mutedWordIds,
            nowMillis = nowMillis,
        )
        if (selected.isEmpty()) return state
        state = InvitationState.Reviewing(
            totalCount = selected.size,
            completedCount = 0,
            startedAtMillis = nowMillis,
        )
        return state
    }

    /** Updates progress counters while inside [InvitationState.Reviewing]. */
    fun updateReviewProgress(completedCount: Int, totalCount: Int? = null): InvitationState {
        val reviewing = state as? InvitationState.Reviewing ?: return state
        val newTotal = (totalCount ?: reviewing.totalCount).coerceAtLeast(1)
        state = reviewing.copy(
            totalCount = newTotal,
            completedCount = completedCount.coerceIn(0, newTotal),
        )
        return state
    }

    /**
     * Skips the invitation via「继续读」with ZERO penalty:
     * no skip counter increment, no score deduction, no escalating cooldown.
     * Silently archives a warm reading receipt and resets the next cycle timer.
     */
    fun continueReadingSkip(nowMillis: Long): MixReadReadingReceipt? {
        if (state !is InvitationState.Invited) return null
        return archiveSkippedAndResetCycle(nowMillis = nowMillis, nightQuiet = false)
    }

    /** Explicitly tracks a page turn while [InvitationState.Invited] is visible. */
    fun onPageTurnWhileInvited(nowMillis: Long): InvitationState {
        if (state is InvitationState.Invited) {
            advanceInvitedPageTurn(nowMillis)
        }
        return state
    }

    /** Exits review early via「回原行」with zero penalty. */
    fun returnToText(nowMillis: Long, newFamiliarCount: Int = 0): MixReadReadingReceipt? {
        val reviewing = state as? InvitationState.Reviewing ?: return null
        val skipped = reviewing.completedCount <= 0
        val receipt = createAndArchiveReceipt(
            nowMillis = nowMillis,
            reviewedCount = reviewing.completedCount,
            newFamiliarCount = newFamiliarCount,
            recognizedCount = reviewing.completedCount,
            skippedQuiz = skipped,
            nightQuiet = false,
            recordSummary = !skipped,
        )
        resetCycleCounters()
        state = InvitationState.Reading
        return receipt
    }

    /** Completes a review session and transitions to [InvitationState.Receipt]. */
    fun completeReview(
        reviewedCount: Int,
        newFamiliarCount: Int,
        recognizedCount: Int = reviewedCount,
        nowMillis: Long,
    ): MixReadReadingReceipt {
        val receipt = createAndArchiveReceipt(
            nowMillis = nowMillis,
            reviewedCount = reviewedCount.coerceAtLeast(0),
            newFamiliarCount = newFamiliarCount.coerceAtLeast(0),
            recognizedCount = recognizedCount.coerceAtLeast(0),
            skippedQuiz = false,
            nightQuiet = false,
            recordSummary = true,
        )
        resetCycleCounters()
        state = InvitationState.Receipt(receipt)
        return receipt
    }

    /**
     * Called when leaving the reader back to the bookshelf.
     * If night quiet summary is pending, emits and enters [InvitationState.NightReceipt].
     */
    fun exitToBookshelf(nowMillis: Long): MixReadReadingReceipt? {
        val pending = state as? InvitationState.QuietSummaryPending ?: return null
        val receipt = createAndArchiveReceipt(
            nowMillis = nowMillis,
            reviewedCount = 0,
            newFamiliarCount = newFamiliarCount,
            recognizedCount = 0,
            skippedQuiz = true,
            nightQuiet = true,
            recordSummary = false,
            overrideEffectiveSeconds = maxOf(pending.effectiveSeconds, effectiveSeconds),
            overrideEncounterCount = maxOf(pending.encounterCount, totalEncounterCount),
        )
        resetCycleCounters()
        state = InvitationState.NightReceipt(receipt)
        return receipt
    }

    /** Dismisses [InvitationState.Receipt] or [InvitationState.NightReceipt] back to [InvitationState.Reading]. */
    fun dismissReceipt(): InvitationState {
        if (state is InvitationState.Receipt || state is InvitationState.NightReceipt) {
            state = InvitationState.Reading
        }
        return state
    }

    /** Exports a serializable snapshot suitable for `session_journal.json`. */
    fun exportSnapshot(): SessionTrackerSnapshot = SessionTrackerSnapshot(
        config = config,
        effectiveSeconds = effectiveSeconds,
        hanziCount = hanziCount,
        totalEncounterCount = totalEncounterCount,
        lookupCount = lookupCount,
        newFamiliarCount = newFamiliarCount,
        currentBookTitle = currentBookTitle,
        currentChapterTitle = currentChapterTitle,
        state = state,
        sessionEncounters = sessionEncounters(),
        archivedReceipts = archivedReceipts.toList(),
        recentSessionSummaries = recentSessionSummaries.toList(),
        receiptSequence = receiptSequence,
    )

    /** Restores tracker state from a previously persisted [SessionTrackerSnapshot]. */
    fun restoreSnapshot(snapshot: SessionTrackerSnapshot) {
        config = snapshot.config.normalized()
        effectiveSeconds = snapshot.effectiveSeconds
            .takeIf { it.isFinite() && it >= 0.0 }
            ?.coerceAtMost(MixReadReviewConstants.MAX_EFFECTIVE_SECONDS)
            ?: 0.0
        hanziCount = snapshot.hanziCount.coerceAtLeast(0)
        totalEncounterCount = snapshot.totalEncounterCount.coerceAtLeast(0)
        lookupCount = snapshot.lookupCount.coerceAtLeast(0)
        newFamiliarCount = snapshot.newFamiliarCount.coerceAtLeast(0)
        currentBookTitle = snapshot.currentBookTitle
        currentChapterTitle = snapshot.currentChapterTitle
        state = snapshot.state
        encountersByWordId.clear()
        for (encounter in snapshot.sessionEncounters) {
            encountersByWordId[encounter.wordId] = encounter
        }
        trimEncountersToLimit()
        archivedReceipts.clear()
        archivedReceipts.addAll(snapshot.archivedReceipts.takeLast(MixReadReviewConstants.MAX_ARCHIVED_RECEIPTS))
        recentSessionSummaries.clear()
        recentSessionSummaries.addAll(
            snapshot.recentSessionSummaries.takeLast(MixReadReviewConstants.MAX_RECENT_SESSION_SUMMARIES),
        )
        receiptSequence = snapshot.receiptSequence.coerceAtLeast(0L)
        pendingPageDwell.clear()
    }

    private fun evaluateTransition(
        atChapterEnd: Boolean,
        isPageBoundary: Boolean,
        uiQuiet: Boolean,
        eyeCareKelvin: Int,
        nightQuietOverride: Boolean,
        nowMillis: Long,
        mutedWordIds: Set<String> = emptySet(),
    ): InvitationState {
        if (state !is InvitationState.Reading) return state
        if (!config.reviewEnabled) return state
        if (effectiveSeconds < config.targetSeconds) return state

        val isNightQuiet = nightQuietOverride || eyeCareKelvin <= config.nightQuietKelvinThreshold
        if (isNightQuiet) {
            state = InvitationState.QuietSummaryPending(
                effectiveSeconds = effectiveSeconds,
                encounterCount = totalEncounterCount,
                uniqueWordCount = encountersByWordId.size,
                eyeCareKelvin = eyeCareKelvin,
                bookTitle = currentBookTitle,
                chapterTitle = currentChapterTitle,
                triggeredAtMillis = nowMillis,
            )
            return state
        }

        if ((atChapterEnd || isPageBoundary) && uiQuiet) {
            val selected = MixReadReviewPolicy.selectSessionReviewItems(
                encounters = sessionEncounters(),
                targetSize = config.effectiveTargetReviewSize,
                mutedWordIds = mutedWordIds,
                nowMillis = nowMillis,
            )
            if (selected.isNotEmpty()) {
                state = InvitationState.Invited(
                    effectiveSeconds = effectiveSeconds,
                    encounterCount = totalEncounterCount,
                    suggestedReviewCount = selected.size,
                    shownAtMillis = nowMillis,
                    pageTurnsSinceShown = 0,
                    bookTitle = currentBookTitle,
                    chapterTitle = currentChapterTitle,
                )
            }
        }
        return state
    }

    private fun advanceInvitedPageTurn(nowMillis: Long) {
        val invited = state as? InvitationState.Invited ?: return
        val nextTurns = invited.pageTurnsSinceShown + 1
        if (nextTurns >= config.ignorePageTurns) {
            archiveSkippedAndResetCycle(nowMillis = nowMillis, nightQuiet = false)
        } else {
            state = invited.copy(pageTurnsSinceShown = nextTurns)
        }
    }

    private fun archiveSkippedAndResetCycle(
        nowMillis: Long,
        nightQuiet: Boolean,
    ): MixReadReadingReceipt {
        val receipt = createAndArchiveReceipt(
            nowMillis = nowMillis,
            reviewedCount = 0,
            newFamiliarCount = newFamiliarCount,
            recognizedCount = 0,
            skippedQuiz = true,
            nightQuiet = nightQuiet,
            recordSummary = false,
        )
        resetCycleCounters()
        state = InvitationState.Reading
        return receipt
    }

    private fun createAndArchiveReceipt(
        nowMillis: Long,
        reviewedCount: Int,
        newFamiliarCount: Int,
        recognizedCount: Int,
        skippedQuiz: Boolean,
        nightQuiet: Boolean,
        recordSummary: Boolean,
        overrideEffectiveSeconds: Double? = null,
        overrideEncounterCount: Int? = null,
    ): MixReadReadingReceipt {
        receiptSequence += 1L
        val finalSeconds = overrideEffectiveSeconds ?: effectiveSeconds
        val finalEncounters = overrideEncounterCount ?: totalEncounterCount
        if (recordSummary && finalEncounters > 0 && reviewedCount > 0) {
            recentSessionSummaries += SessionSummarySnapshot(
                endedAtMillis = nowMillis,
                effectiveSeconds = finalSeconds,
                encounterCount = finalEncounters,
                lookupCount = lookupCount,
                reviewedCount = reviewedCount,
                recognizedCount = recognizedCount.coerceIn(0, reviewedCount),
            )
            while (recentSessionSummaries.size > MixReadReviewConstants.MAX_RECENT_SESSION_SUMMARIES) {
                recentSessionSummaries.removeAt(0)
            }
        }
        val receipt = MixReadReceiptGenerator.generate(
            receiptId = "receipt-$receiptSequence-$nowMillis",
            endedAtMillis = nowMillis,
            bookTitle = currentBookTitle,
            chapterTitle = currentChapterTitle,
            effectiveSeconds = finalSeconds,
            hanziCount = hanziCount,
            encounterCount = finalEncounters,
            newFamiliarCount = newFamiliarCount,
            reviewedCount = reviewedCount,
            skippedQuiz = skippedQuiz,
            nightQuiet = nightQuiet,
            recentSessions = recentSessionSummaries,
            encounteredWordIds = sessionEncounters().map { it.wordId },
        )
        archivedReceipts += receipt
        while (archivedReceipts.size > MixReadReviewConstants.MAX_ARCHIVED_RECEIPTS) {
            archivedReceipts.removeAt(0)
        }
        return receipt
    }

    private fun recordEncounterInternal(input: EncounterInput) {
        totalEncounterCount += input.encounterCount
        val existing = encountersByWordId[input.wordId]
        val merged = if (existing == null) {
            SessionEncounter(
                wordId = input.wordId,
                bookKey = input.bookKey,
                bookTitle = input.bookTitle.ifBlank { currentBookTitle },
                chapterTitle = input.chapterTitle.ifBlank { currentChapterTitle },
                snippet = input.snippet,
                seenAtMillis = input.seenAtMillis,
                tapped = input.tapped,
                encounterCount = input.encounterCount,
                isDue = input.isDue,
                isNew = input.isNew,
                contextOffset = input.contextOffset,
            )
        } else {
            val useNewerContext = input.snippet.isNotBlank() && when {
                input.tapped -> true
                existing.tapped -> false
                else -> input.seenAtMillis >= existing.seenAtMillis
            }
            existing.copy(
                bookKey = input.bookKey.ifBlank { existing.bookKey },
                bookTitle = input.bookTitle.ifBlank { existing.bookTitle },
                chapterTitle = input.chapterTitle.ifBlank { existing.chapterTitle },
                snippet = if (useNewerContext) input.snippet else existing.snippet,
                seenAtMillis = maxOf(existing.seenAtMillis, input.seenAtMillis),
                tapped = existing.tapped || input.tapped,
                encounterCount = (existing.encounterCount.toLong() + input.encounterCount.toLong())
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                isDue = existing.isDue || input.isDue,
                isNew = existing.isNew || input.isNew,
                contextOffset = if (useNewerContext) input.contextOffset else existing.contextOffset,
            )
        }
        encountersByWordId[input.wordId] = merged
        trimEncountersToLimit()
    }

    private fun trimEncountersToLimit() {
        val limit = config.maxSessionEncounters
        if (encountersByWordId.size <= limit) return
        val kept = encountersByWordId.values
            .sortedWith(MixReadReviewPolicy.encounterPriorityComparator)
            .take(limit)
        encountersByWordId.clear()
        for (item in kept) {
            encountersByWordId[item.wordId] = item
        }
    }

    private fun resetCycleCounters() {
        effectiveSeconds = 0.0
        hanziCount = 0
        totalEncounterCount = 0
        lookupCount = 0
        newFamiliarCount = 0
        encountersByWordId.clear()
        pendingPageDwell.clear()
    }
}
