package io.mixread.core.review

/**
 * Four-stage progressive scaffolding attenuation policy.
 *
 * Uses direct light/dark alpha tiers matching R16 Ch. 2.1 WCAG measurements so dark-mode
 * faded hints never suffer from double-alpha multiplication:
 * - Stage 0 (初见): clear hint (`0.62f` light / `0.76f` dark, CR 5.54 on OLED black) + subtle underline.
 * - Stage 1 (眼熟): softened hint (`0.42f` light / `0.55f` dark, CR 3.29 on OLED black) + faint underline.
 * - Stage 2 (裸读): pure foreign word in body (`showHint = false`, `showUnderline = false`, `cooldown × 2`).
 * - Stage 3 (隐退让位): yields replacement quota to newer words, eligible only for rare rechecks.
 */
object MixReadScaffoldingPolicy {
    const val STAGE_0_LIGHT_HINT_ALPHA = 0.62f
    const val STAGE_0_DARK_HINT_ALPHA = 0.76f
    const val STAGE_0_LIGHT_UNDERLINE_ALPHA = 0.30f
    const val STAGE_0_DARK_UNDERLINE_ALPHA = 0.42f

    const val STAGE_1_LIGHT_HINT_ALPHA = 0.42f
    const val STAGE_1_DARK_HINT_ALPHA = 0.55f
    const val STAGE_1_LIGHT_UNDERLINE_ALPHA = 0.18f
    const val STAGE_1_DARK_UNDERLINE_ALPHA = 0.26f

    const val STAGE_0_HINT_OPACITY_TOKEN = 1.0f
    const val STAGE_1_HINT_OPACITY_TOKEN = 0.55f

    const val STAGE_1_MIN_EXPOSURES = 2
    const val STAGE_2_MIN_STREAK = 2
    const val STAGE_3_MIN_STREAK = 4
    const val STAGE_3_MIN_SPAN_MILLIS = MixReadReviewConstants.SEVEN_DAYS_MILLIS

    const val STAGE_2_COOLDOWN_MULTIPLIER = 2.0
    const val STAGE_3_COOLDOWN_MULTIPLIER = 4.0

    private val Stage0Decision = ScaffoldingDecision(
        stage = ScaffoldingStage.STAGE_0_NEW,
        showHint = true,
        showUnderline = true,
        hintOpacity = STAGE_0_HINT_OPACITY_TOKEN,
        lightHintAlpha = STAGE_0_LIGHT_HINT_ALPHA,
        darkHintAlpha = STAGE_0_DARK_HINT_ALPHA,
        lightUnderlineAlpha = STAGE_0_LIGHT_UNDERLINE_ALPHA,
        darkUnderlineAlpha = STAGE_0_DARK_UNDERLINE_ALPHA,
        cooldownMultiplier = 1.0,
        priorityWeight = 1.0,
        suppressReplacement = false,
        allowRareRecheck = false,
        isMuted = false,
    )

    private val Stage1Decision = ScaffoldingDecision(
        stage = ScaffoldingStage.STAGE_1_FAMILIAR,
        showHint = true,
        showUnderline = true,
        hintOpacity = STAGE_1_HINT_OPACITY_TOKEN,
        lightHintAlpha = STAGE_1_LIGHT_HINT_ALPHA,
        darkHintAlpha = STAGE_1_DARK_HINT_ALPHA,
        lightUnderlineAlpha = STAGE_1_LIGHT_UNDERLINE_ALPHA,
        darkUnderlineAlpha = STAGE_1_DARK_UNDERLINE_ALPHA,
        cooldownMultiplier = 1.0,
        priorityWeight = 0.75,
        suppressReplacement = false,
        allowRareRecheck = false,
        isMuted = false,
    )

    private val Stage2Decision = ScaffoldingDecision(
        stage = ScaffoldingStage.STAGE_2_BARE,
        showHint = false,
        showUnderline = false,
        hintOpacity = 0f,
        lightHintAlpha = 0f,
        darkHintAlpha = 0f,
        lightUnderlineAlpha = 0f,
        darkUnderlineAlpha = 0f,
        cooldownMultiplier = STAGE_2_COOLDOWN_MULTIPLIER,
        priorityWeight = 0.50,
        suppressReplacement = false,
        allowRareRecheck = false,
        isMuted = false,
    )

    private val Stage3Decision = ScaffoldingDecision(
        stage = ScaffoldingStage.STAGE_3_RETIRED,
        showHint = false,
        showUnderline = false,
        hintOpacity = 0f,
        lightHintAlpha = 0f,
        darkHintAlpha = 0f,
        lightUnderlineAlpha = 0f,
        darkUnderlineAlpha = 0f,
        cooldownMultiplier = STAGE_3_COOLDOWN_MULTIPLIER,
        priorityWeight = 0.10,
        suppressReplacement = true,
        allowRareRecheck = true,
        isMuted = false,
    )

    private val MutedDecision = Stage3Decision.copy(
        priorityWeight = 0.0,
        suppressReplacement = true,
        allowRareRecheck = false,
        isMuted = true,
    )

    /** Returns the canonical decision for a known [ScaffoldingStage]. */
    fun decisionFor(stage: ScaffoldingStage): ScaffoldingDecision = when (stage) {
        ScaffoldingStage.STAGE_0_NEW -> Stage0Decision
        ScaffoldingStage.STAGE_1_FAMILIAR -> Stage1Decision
        ScaffoldingStage.STAGE_2_BARE -> Stage2Decision
        ScaffoldingStage.STAGE_3_RETIRED -> Stage3Decision
    }

    /**
     * Evaluates the current scaffolding stage from a pure [MixReadWordProgress] snapshot.
     *
     * When `progress.muted` is true, [dueMillis] distinguishes finite FSRS-5 dormancy
     * (`1L until Long.MAX_VALUE`, which auto-wakes to Stage 2 bare-read once `nowMillis >= dueMillis`)
     * from explicit permanent suppression (`Long.MAX_VALUE` or `<= 0L`, which never auto-wakes).
     */
    fun evaluate(
        progress: MixReadWordProgress?,
        nowMillis: Long,
        justTapped: Boolean = false,
        dueMillis: Long = progress?.dueMillis ?: Long.MAX_VALUE,
    ): ScaffoldingDecision {
        if (progress == null) return Stage0Decision
        return evaluate(
            exposures = progress.exposures,
            streak = progress.streak,
            familiar = progress.familiar,
            masteredAtMillis = progress.masteredAtMillis,
            firstSeenMillis = progress.firstSeenMillis,
            nowMillis = nowMillis,
            lastReviewAttemptCorrect = progress.lastReviewAttemptCorrect,
            justTapped = justTapped,
            muted = progress.muted,
            dueMillis = dueMillis,
        )
    }

    /** Primitive overload allowing planners/engines to evaluate without allocating a progress object. */
    fun evaluate(
        exposures: Int,
        streak: Int,
        familiar: Boolean,
        masteredAtMillis: Long,
        firstSeenMillis: Long,
        nowMillis: Long,
        lastReviewAttemptCorrect: Boolean? = null,
        justTapped: Boolean = false,
        muted: Boolean = false,
        dueMillis: Long = Long.MAX_VALUE,
    ): ScaffoldingDecision {
        if (muted) {
            val dormancyExpired = dueMillis in 1L until Long.MAX_VALUE && nowMillis >= dueMillis
            if (!dormancyExpired) return MutedDecision
            if (justTapped || (streak == 0 && lastReviewAttemptCorrect == false)) {
                return Stage0Decision
            }
            return Stage2Decision
        }
        if (justTapped || (streak == 0 && lastReviewAttemptCorrect == false)) {
            return Stage0Decision
        }
        val anchorMillis = if (masteredAtMillis > 0L) masteredAtMillis else firstSeenMillis
        val spanSatisfied = anchorMillis > 0L && nowMillis > anchorMillis &&
            (nowMillis - anchorMillis) >= STAGE_3_MIN_SPAN_MILLIS
        return when {
            streak >= STAGE_3_MIN_STREAK && spanSatisfied -> Stage3Decision
            streak >= STAGE_2_MIN_STREAK || familiar -> Stage2Decision
            exposures >= STAGE_1_MIN_EXPOSURES || streak == 1 -> Stage1Decision
            else -> Stage0Decision
        }
    }

    /**
     * Checks whether a Stage 3 retired word is eligible for a rare, low-frequency recheck.
     * Never schedules muted words.
     */
    fun isEligibleForRareRecheck(
        progress: MixReadWordProgress,
        nowMillis: Long,
        recheckIntervalMillis: Long = MixReadReviewConstants.RECHECK_INTERVAL_MILLIS,
    ): Boolean {
        if (progress.muted) return false
        val decision = evaluate(progress, nowMillis)
        if (!decision.allowRareRecheck || recheckIntervalMillis <= 0L) return false
        val lastTouch = maxOf(progress.lastReviewedMillis, progress.masteredAtMillis, progress.firstSeenMillis)
        if (lastTouch <= 0L) return false
        return nowMillis >= lastTouch && (nowMillis - lastTouch) >= recheckIntervalMillis
    }

    /** Applies the stage cooldown multiplier to a base chapter cooldown in characters. */
    fun adjustedCooldownChars(baseCooldownChars: Int, decision: ScaffoldingDecision): Int {
        if (baseCooldownChars <= 0) return 0
        return (baseCooldownChars * decision.cooldownMultiplier).toInt().coerceAtLeast(baseCooldownChars)
    }
}
