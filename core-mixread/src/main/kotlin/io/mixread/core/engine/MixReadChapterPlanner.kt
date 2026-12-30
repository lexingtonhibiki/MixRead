package io.mixread.core.engine

import io.mixread.core.lexicon.MixReadLexicon
import io.mixread.core.model.MixReadRule
import io.mixread.core.model.MixReadRuleOrigin
import io.mixread.core.model.MixReadSettings
import io.mixread.core.model.NarrativeContext
import io.mixread.core.model.QuotePolicy
import io.mixread.core.model.VocabTier
import io.mixread.core.review.MixReadScaffoldingPolicy
import io.mixread.core.review.MixReadWordProgress
import io.mixread.core.review.ScaffoldingDecision

/** Lightweight immutable per-word progress snapshot consumed by [MixReadChapterPlanner]. */
data class WordMatchState(
    val exposures: Int = 0,
    val correct: Int = 0,
    val familiar: Boolean = false,
    val muted: Boolean = false,
    val dueMillis: Long = Long.MAX_VALUE,
    val streak: Int = 0,
    val firstSeenMillis: Long = 0L,
    val masteredAtMillis: Long = 0L,
    val lastReviewAttemptCorrect: Boolean? = null,
    val justTapped: Boolean = false,
) {
    /** Explicit permanent user mute: never auto-wakes for any timestamp. */
    fun isExplicitlySuppressed(): Boolean =
        muted && (dueMillis == Long.MAX_VALUE || dueMillis <= 0L)

    /** Finite FSRS-5 dormancy still active at [nowMillis] (`nowMillis < dueMillis`). */
    fun isDormantAt(nowMillis: Long): Boolean =
        muted && dueMillis in 1L until Long.MAX_VALUE && nowMillis < dueMillis

    /** Finite FSRS-5 dormancy expired at [nowMillis] (`nowMillis >= dueMillis`) — eligible to wake as Stage 2. */
    fun isDormancyExpiredAt(nowMillis: Long): Boolean =
        muted && dueMillis in 1L until Long.MAX_VALUE && nowMillis >= dueMillis

    companion object {
        fun from(progress: MixReadWordProgress): WordMatchState = WordMatchState(
            exposures = progress.exposures,
            correct = progress.correct,
            familiar = progress.familiar,
            muted = progress.muted,
            dueMillis = progress.dueMillis,
            streak = progress.streak,
            firstSeenMillis = progress.firstSeenMillis,
            masteredAtMillis = progress.masteredAtMillis,
            lastReviewAttemptCorrect = progress.lastReviewAttemptCorrect,
        )
    }
}

/**
 * Planned replacement span emitted by [MixReadChapterPlanner] in original UTF-16 coordinates.
 * Directly aligns with `:core-reader` `MixReadLayoutReplacement` and `#122` module contracts.
 */
data class PlannedReplacement(
    val originalStart: Int,
    val originalEnd: Int,
    val tokenId: String,
    val source: String,
    val target: String,
    val reading: String,
    val ipaUk: String? = null,
    val meaning: String,
    val pos: String,
    val level: Int,
    val tier: Int,
    val lang: String,
    val stage: Int,
    val hintOpacity: Float,
    val showHint: Boolean,
    val showUnderline: Boolean,
)

/**
 * High-performance chapter replacement planner (pure Kotlin JVM, zero Android dependency):
 * - Single-pass CSR flat Aho-Corasick matching (O(N + Z)) + bounded safe regex channel
 * - R16 calibrated 1–4 density ladder with density-tiered dialogue quote unlocking
 * - Krashen i+1 6-tier vocabulary floor/ceiling filtering (`vocabFloorTier..vocabCeilingTier`)
 * - Finite FSRS-5 dormancy wake-up & permanent mute filter (`mutedWordIds` / `WordMatchState`)
 * - 4-stage progressive scaffolding attenuation via [MixReadScaffoldingPolicy]
 * - Bounded LRU engine cache (`max = 2`) with revision-safe keys
 */
object MixReadChapterPlanner {
    private const val MAX_CACHED_ENGINES = 2
    private val castMarkerRegex = Regex("<<[^>]*>>")

    internal enum class BuiltInGuard {
        STANDALONE_SENTENCE,
        PATIENCE_NOUN,
        HESITATION_NOUN,
        SILENCE_NOUN,
        OBSERVE_VERB,
        BITTER_COLD,
        BLEAK,
        ENVELOPE,
        COUNTER,
        FOOTSTEPS,
        HANDWRITING,
        FADED,
        STAYED_SILENT,
    }

    internal class CompiledBundle(
        val matcher: MixReadCompiledMatcher,
        val contexts: Array<NarrativeContext?>,
        val builtInGuards: Array<BuiltInGuard?>,
    )

    private val cacheLock = Any()
    private val engineCache = object : LinkedHashMap<String, CompiledBundle>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompiledBundle>?): Boolean =
            size > MAX_CACHED_ENGINES
    }

    private fun getOrBuild(cacheKey: String, build: () -> CompiledBundle): CompiledBundle {
        synchronized(cacheLock) {
            engineCache[cacheKey]?.let { return it }
        }
        val built = build()
        synchronized(cacheLock) {
            engineCache[cacheKey]?.let { return it }
            engineCache[cacheKey] = built
        }
        return built
    }

    fun clearCache() {
        synchronized(cacheLock) {
            engineCache.clear()
        }
    }

    /** Convenience overload reading defaults from legacy-compatible [MixReadSettings]. */
    fun plan(
        content: String,
        settings: MixReadSettings,
        states: Map<String, WordMatchState> = emptyMap(),
        vocabFloorTier: Int = VocabTier.MIN,
        vocabCeilingTier: Int = VocabTier.MAX,
        mutedWordIds: Set<String> = emptySet(),
        quotePolicy: QuotePolicy? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<PlannedReplacement> {
        if (!settings.enabled || content.isEmpty()) return emptyList()
        val normalized = settings.normalized()
        return plan(
            content = content,
            enabled = normalized.enabled,
            densityLevel = normalized.effectiveDensityLevel,
            difficultyMax = normalized.effectiveDifficultyMax,
            packIds = normalized.effectivePackIds,
            languagePair = normalized.effectiveLanguagePair,
            hintsEnabled = normalized.hints,
            protectedWords = normalized.protectedWords,
            states = states,
            vocabFloorTier = vocabFloorTier,
            vocabCeilingTier = vocabCeilingTier,
            mutedWordIds = mutedWordIds,
            quotePolicy = quotePolicy,
            nowMillis = nowMillis,
        )
    }

    /** Primary v2 planning entry point accepting explicit host prefs without mutating legacy settings. */
    fun plan(
        content: String,
        enabled: Boolean = true,
        densityLevel: Int = MixReadDensityPolicy.DEFAULT_DENSITY_LEVEL,
        difficultyMax: Int = 4,
        packIds: Collection<String>,
        languagePair: String = "zh-en",
        hintsEnabled: Boolean = true,
        protectedWords: Collection<String> = emptySet(),
        states: Map<String, WordMatchState> = emptyMap(),
        vocabFloorTier: Int = VocabTier.MIN,
        vocabCeilingTier: Int = VocabTier.MAX,
        mutedWordIds: Set<String> = emptySet(),
        quotePolicy: QuotePolicy? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<PlannedReplacement> {
        if (!enabled || content.isEmpty()) return emptyList()
        val floor = VocabTier.coerce(vocabFloorTier)
        val ceiling = VocabTier.coerce(vocabCeilingTier).coerceAtLeast(floor)
        val sortedPacks = packIds.map(String::trim).filter(String::isNotEmpty).sorted()
        val cacheKey = buildString {
            append(MixReadLexicon.externalRevision.value)
            append('|').append(languagePair)
            append('|').append(sortedPacks.joinToString(","))
            append("|t").append(floor).append('-').append(ceiling)
        }
        val bundle = getOrBuild(cacheKey) {
            val rules = MixReadLexicon.rulesForPacks(sortedPacks, languagePair, floor, ceiling)
            compileBundle(rules) { rule ->
                if (rule.origin == MixReadRuleOrigin.USER_RULE || rule.unconstrained || rule.isRegex) null
                else MixReadLexicon.contextForId(rule.id)
            }
        }
        return planWithBundle(
            content = content,
            bundle = bundle,
            densityLevel = densityLevel,
            difficultyMax = difficultyMax,
            hintsEnabled = hintsEnabled,
            protectedWords = protectedWords,
            states = states,
            vocabFloorTier = floor,
            vocabCeilingTier = ceiling,
            mutedWordIds = mutedWordIds,
            quotePolicy = quotePolicy,
            nowMillis = nowMillis,
        )
    }

    /** Direct rule-list planning entry point for deterministic JVM unit tests and custom engines. */
    fun planWithRules(
        content: String,
        rules: List<MixReadRule>,
        densityLevel: Int = MixReadDensityPolicy.DEFAULT_DENSITY_LEVEL,
        difficultyMax: Int = 4,
        hintsEnabled: Boolean = true,
        protectedWords: Collection<String> = emptySet(),
        states: Map<String, WordMatchState> = emptyMap(),
        vocabFloorTier: Int = VocabTier.MIN,
        vocabCeilingTier: Int = VocabTier.MAX,
        mutedWordIds: Set<String> = emptySet(),
        quotePolicy: QuotePolicy? = null,
        nowMillis: Long = System.currentTimeMillis(),
        contextResolver: (MixReadRule) -> NarrativeContext? = { null },
    ): List<PlannedReplacement> {
        if (content.isEmpty() || rules.isEmpty()) return emptyList()
        val bundle = compileBundle(rules, contextResolver)
        return planWithBundle(
            content = content,
            bundle = bundle,
            densityLevel = densityLevel,
            difficultyMax = difficultyMax,
            hintsEnabled = hintsEnabled,
            protectedWords = protectedWords,
            states = states,
            vocabFloorTier = vocabFloorTier,
            vocabCeilingTier = vocabCeilingTier,
            mutedWordIds = mutedWordIds,
            quotePolicy = quotePolicy,
            nowMillis = nowMillis,
        )
    }

    internal fun compileBundle(
        rules: List<MixReadRule>,
        contextResolver: (MixReadRule) -> NarrativeContext?,
    ): CompiledBundle {
        val ruleArray = rules.toTypedArray()
        val contexts = Array<NarrativeContext?>(ruleArray.size) { i ->
            val r = ruleArray[i]
            if (r.unconstrained || r.isRegex) null else contextResolver(r)
        }
        val guards = Array<BuiltInGuard?>(ruleArray.size) { i ->
            val r = ruleArray[i]
            if (r.origin != MixReadRuleOrigin.BUILTIN || r.unconstrained || r.isRegex) null
            else resolveBuiltInGuard(r, contexts[i])
        }
        return CompiledBundle(
            matcher = MixReadCompiledMatcher(ruleArray),
            contexts = contexts,
            builtInGuards = guards,
        )
    }

    private class Candidate(val start: Int, val end: Int, val ruleIdx: Int, val decision: ScaffoldingDecision)

    private fun planWithBundle(
        content: String,
        bundle: CompiledBundle,
        densityLevel: Int,
        difficultyMax: Int,
        hintsEnabled: Boolean,
        protectedWords: Collection<String>,
        states: Map<String, WordMatchState>,
        vocabFloorTier: Int,
        vocabCeilingTier: Int,
        mutedWordIds: Set<String>,
        quotePolicy: QuotePolicy?,
        nowMillis: Long,
    ): List<PlannedReplacement> {
        val rules = bundle.matcher.rules
        if (rules.isEmpty()) return emptyList()

        val clampedDensity = densityLevel.coerceIn(1, 4)
        val clampedDifficulty = difficultyMax.coerceIn(1, 4)
        val floor = VocabTier.coerce(vocabFloorTier)
        val ceiling = VocabTier.coerce(vocabCeilingTier).coerceAtLeast(floor)
        val resolvedQuotePolicy = quotePolicy ?: MixReadDensityPolicy.defaultQuotePolicyFor(clampedDensity)

        val extraProtected = if (content.contains("<<")) {
            protectedWords + castMarkerRegex.findAll(content).map { it.value }.toList()
        } else {
            protectedWords
        }

        val quotePairs = MixReadQuoteScanner.quotedRanges(content, resolvedQuotePolicy)
        val protectedSpans = ArrayList<IntRange>(quotePairs.size + extraProtected.size)
        val chapterBlocked = BooleanArray(content.length)
        for ((qStart, qEnd) in quotePairs) {
            val safeEnd = qEnd.coerceAtMost(chapterBlocked.size)
            protectedSpans += qStart until safeEnd
            for (i in qStart until safeEnd) chapterBlocked[i] = true
        }
        for (term in extraProtected.filter { it.isNotBlank() }.distinct()) {
            var at = content.indexOf(term)
            while (at >= 0) {
                val end = (at + term.length).coerceAtMost(chapterBlocked.size)
                protectedSpans += at until end
                for (i in at until end) chapterBlocked[i] = true
                at = content.indexOf(term, at + 1)
            }
        }

        val normalizedContent = MixReadTradSimp.normalize(content)
        val compoundShields = MixReadCompoundShield.findShieldSpans(normalizedContent)
        val units = sliceUnits(content, protectedSpans)
        val cap = MixReadDensityPolicy.capFor(clampedDensity)
        val minSpacing = MixReadDensityPolicy.minSpacingFor(clampedDensity)
        val baseCooldown = MixReadDensityPolicy.cooldownCharsFor(clampedDensity)
        val allowRepeatInUnit = MixReadDensityPolicy.allowRepeatInUnit(clampedDensity)

        val lastSeenByRule = HashMap<String, Int>()
        val results = ArrayList<PlannedReplacement>()

        for (range in units) {
            val uStart = range.first
            val uEnd = range.last + 1
            val candidates = ArrayList<Candidate>()

            bundle.matcher.scan(content, normalizedContent, uStart, uEnd, chapterBlocked) { start, end, ruleIdx ->
                val rule = rules[ruleIdx]
                if (!rule.enabled || rule.level > clampedDifficulty) return@scan
                if (rule.origin == MixReadRuleOrigin.BUILTIN && rule.tier !in floor..ceiling) return@scan
                if (rule.id in mutedWordIds) return@scan
                val st = states[rule.id]
                if (st != null && (st.isExplicitlySuppressed() || st.isDormantAt(nowMillis))) return@scan
                if (!rule.unconstrained && rule.origin != MixReadRuleOrigin.USER_RULE &&
                    MixReadCompoundShield.isStrictlyInsideShield(compoundShields, start, end)
                ) {
                    return@scan
                }

                val guardText = if (rule.isRegex) content else normalizedContent
                if (!fitsRuleContext(guardText, start, end, rule, bundle.contexts[ruleIdx], bundle.builtInGuards[ruleIdx])) {
                    return@scan
                }

                val decision = if (st == null) {
                    MixReadScaffoldingPolicy.evaluate(null, nowMillis)
                } else {
                    MixReadScaffoldingPolicy.evaluate(
                        exposures = st.exposures,
                        streak = st.streak,
                        familiar = st.familiar,
                        masteredAtMillis = st.masteredAtMillis,
                        firstSeenMillis = st.firstSeenMillis,
                        nowMillis = nowMillis,
                        lastReviewAttemptCorrect = st.lastReviewAttemptCorrect,
                        justTapped = st.justTapped,
                        muted = st.muted,
                        dueMillis = st.dueMillis,
                    )
                }
                if (decision.isMuted) return@scan
                candidates.add(Candidate(start, end, ruleIdx, decision))
            }

            if (candidates.isEmpty()) continue

            // Deterministic precedence: priority DESC > length DESC > origin DESC > stagePriority ASC > start ASC > id ASC.
            candidates.sortWith { a, b ->
                val ra = rules[a.ruleIdx]
                val rb = rules[b.ruleIdx]
                var cmp = rb.priority.compareTo(ra.priority)
                if (cmp != 0) return@sortWith cmp
                cmp = (b.end - b.start).compareTo(a.end - a.start)
                if (cmp != 0) return@sortWith cmp
                cmp = rb.origin.rank.compareTo(ra.origin.rank)
                if (cmp != 0) return@sortWith cmp
                cmp = selectionBucket(states[ra.id], a.decision, nowMillis)
                    .compareTo(selectionBucket(states[rb.id], b.decision, nowMillis))
                if (cmp != 0) return@sortWith cmp
                cmp = a.start.compareTo(b.start)
                if (cmp != 0) return@sortWith cmp
                ra.id.compareTo(rb.id)
            }

            val occupied = BooleanArray(uEnd - uStart)
            val selected = ArrayList<Candidate>(cap)
            val uniqueIds = if (allowRepeatInUnit) null else HashSet<String>(cap * 2)

            for (c in candidates) {
                val rule = rules[c.ruleIdx]
                if (uniqueIds != null && rule.id in uniqueIds) continue

                val st = states[rule.id]
                val isDue = st != null && (
                    st.isDormancyExpiredAt(nowMillis) ||
                        (st.exposures > 0 && st.dueMillis <= nowMillis)
                    )
                val effectiveCooldown = MixReadScaffoldingPolicy.adjustedCooldownChars(baseCooldown, c.decision)
                if (!isDue && effectiveCooldown > 0) {
                    val prev = lastSeenByRule[rule.id]
                    if (prev != null && c.start - prev < effectiveCooldown) continue
                }

                if (!isFree(occupied, c.start - uStart, c.end - uStart)) continue
                if (hasSpacingConflict(selected, c.start, minSpacing)) continue
                if (selected.size >= cap) break

                selected.add(c)
                uniqueIds?.add(rule.id)
                block(occupied, c.start - uStart, c.end - uStart)
                lastSeenByRule[rule.id] = c.start
            }

            if (selected.isEmpty()) continue
            selected.sortBy { it.start }
            for (c in selected) {
                val rule = rules[c.ruleIdx]
                val showHint = hintsEnabled && c.decision.showHint
                results.add(
                    PlannedReplacement(
                        originalStart = c.start,
                        originalEnd = c.end,
                        tokenId = rule.id,
                        source = rule.source,
                        target = rule.target,
                        reading = rule.reading.orEmpty(),
                        ipaUk = rule.ipaUk,
                        meaning = rule.gloss?.takeIf { it.isNotBlank() } ?: rule.source,
                        pos = rule.pos.ifBlank { if (rule.isRegex) "规则" else "n." },
                        level = rule.level,
                        tier = rule.tier,
                        lang = rule.lang,
                        stage = c.decision.stage.stage,
                        hintOpacity = if (showHint) c.decision.hintOpacity else 0f,
                        showHint = showHint,
                        showUnderline = c.decision.showUnderline,
                    ),
                )
            }
        }
        return results
    }

    /** Lower bucket wins: due / woken dormant(0) < Stage 0/1 new/learning(1) < Stage 2 bare(2) < Stage 3 retired(3) < muted(4). */
    private fun selectionBucket(state: WordMatchState?, decision: ScaffoldingDecision, nowMillis: Long): Int = when {
        decision.isMuted -> 4
        state != null &&
            (state.isDormancyExpiredAt(nowMillis) || (state.exposures > 0 && state.dueMillis <= nowMillis)) &&
            decision.stage.stage < 3 -> 0
        decision.stage.stage <= 1 -> 1
        decision.stage.stage == 2 -> 2
        else -> 3
    }

    internal fun sliceUnits(content: String, protectedRanges: List<IntRange>): List<IntRange> {
        if (content.isEmpty()) return emptyList()
        return buildList {
            var start = 0
            while (start < content.length) {
                var end = (start + MixReadDensityPolicy.UNIT_TARGET_CHARS).coerceAtMost(content.length)
                if (end < content.length) {
                    val preferred = (end - 1 downTo (start + MixReadDensityPolicy.UNIT_PREFERRED_MIN_CHARS).coerceAtMost(end - 1))
                        .firstOrNull { content[it] in "\n。！？!?；;" }
                    if (preferred != null) end = preferred + 1
                    val extendLimit = (start + MixReadDensityPolicy.MAX_PROTECTED_EXTEND_CHARS).coerceAtMost(content.length)
                    var moved: Boolean
                    do {
                        moved = false
                        protectedRanges.firstOrNull { end > it.first && end <= it.last }?.let { span ->
                            val candidateEnd = (span.last + 1).coerceAtMost(extendLimit)
                            if (candidateEnd > end) {
                                end = candidateEnd
                                moved = true
                            }
                        }
                    } while (moved && end < extendLimit)
                    if (end < content.length && content[end].isLowSurrogate() && content[end - 1].isHighSurrogate()) end++
                }
                add(start until end)
                start = end
            }
        }
    }

    private fun fitsRuleContext(
        text: String,
        start: Int,
        end: Int,
        rule: MixReadRule,
        context: NarrativeContext?,
        builtInGuard: BuiltInGuard?,
    ): Boolean {
        if (rule.unconstrained) return true
        if (rule.blockBefore.isNotEmpty() && rule.blockBefore.any { start >= it.length && text.startsWith(it, start - it.length) }) {
            return false
        }
        if (rule.blockAfter.isNotEmpty() && rule.blockAfter.any { text.startsWith(it, end) }) {
            return false
        }
        if (rule.isRegex) return true
        return fitsKnownContext(text, start, end, rule, context, builtInGuard)
    }

    private fun fitsKnownContext(
        text: String,
        start: Int,
        end: Int,
        rule: MixReadRule,
        context: NarrativeContext?,
        builtInGuard: BuiltInGuard?,
    ): Boolean {
        fun beforeAny(phrases: Iterable<String>) = phrases.any { start >= it.length && text.startsWith(it, start - it.length) }
        fun afterAny(phrases: Iterable<String>) = phrases.any { text.startsWith(it, end) }
        fun before(vararg phrases: String) = phrases.any { start >= it.length && text.startsWith(it, start - it.length) }
        fun after(vararg phrases: String) = phrases.any { text.startsWith(it, end) }
        fun boundary(index: Int) = text.getOrNull(index)?.let {
            it.isWhitespace() || it in BOUNDARY_CHARS
        } ?: true
        fun nounEnd() = boundary(end) || after("的", "和", "与", "也", "都", "却", "又", "才", "让", "使", "被")
        fun followedByHead(heads: Iterable<String>) = heads.any { head ->
            val afterHead = end + head.length
            text.startsWith(head, end) && (boundary(afterHead) || text[afterHead] in HEAD_FOLLOWERS)
        }
        fun followedByLocation(vararg locations: String) = locations.any { location ->
            val afterLocation = end + location.length
            text.startsWith(location, end) && (boundary(afterLocation) || text[afterLocation] in LOCATION_FOLLOWERS)
        }

        if (rule.context == "anchored" && context == null && rule.before.isNotEmpty() && rule.after.isNotEmpty()) {
            return beforeAny(rule.before) && afterAny(rule.after)
        }

        when (context) {
            is NarrativeContext.Noun -> {
                val location = followedByLocation(
                    "里面", "里头", "上面", "下面", "前面", "后面", "边上", "旁边",
                    "里", "内", "中", "上", "下", "前", "后", "外", "旁", "边",
                )
                val anchored = beforeAny(context.classifiers) || beforeAny(context.anchors) ||
                    (context.afterModifier && before("的"))
                return (anchored && (nounEnd() || location)) || (context.location && location)
            }
            NarrativeContext.OneItem -> {
                val numeralPrefix = text.getOrNull(start - 1)?.let { it.isDigit() || it in NUMERAL_PREFIXES } ?: false
                return !numeralPrefix && (nounEnd() || after("给了", "给她", "给他", "给我", "递给", "放在", "放进", "塞进", "夹进"))
            }
            is NarrativeContext.Modifier -> return followedByHead(context.heads)
            NarrativeContext.Quality -> return before(
                "很", "太", "十分", "非常", "格外", "颇为", "相当", "异常", "有些",
                "显得", "看起来", "感觉", "感到", "觉得", "变得", "更", "不太", "并不",
            ) && (boundary(end) || after("的", "得", "起来"))
            is NarrativeContext.Manner -> return afterAny(context.actions) && !before("太", "很", "过于", "有些", "非常")
            is NarrativeContext.Anchored -> return beforeAny(context.before) && afterAny(context.after)
            is NarrativeContext.WordBoundary -> {
                val blockedBefore = context.blockBefore.isNotEmpty() && beforeAny(context.blockBefore)
                val blockedAfter = context.blockAfter.isNotEmpty() && afterAny(context.blockAfter)
                return !blockedBefore && !blockedAfter
            }
            NarrativeContext.PastAction -> {
                val sentenceStart = text.lastIndexOfAny(SENTENCE_DELIMITERS, start - 1) + 1
                val prefix = text.substring(sentenceStart, start)
                return prefix.any(Char::isLetter) &&
                    pastActionBlockers.none { it in prefix } &&
                    !before("请", "请先", "先", "得", "想", "要", "能", "等", "向", "往", "朝") &&
                    (boundary(end) || after("才", "便", "就", "又", "再"))
            }
            null -> Unit
        }

        return when (builtInGuard) {
            BuiltInGuard.STANDALONE_SENTENCE ->
                text.take(start).trimEnd(' ', '\t', '\u3000').lastOrNull() in STANDALONE_PREVIOUS
            BuiltInGuard.PATIENCE_NOUN ->
                (before("保持", "失去", "失去了", "需要", "考验", "缺乏", "耗尽", "有", "一点", "一点儿", "足够的") &&
                    nounEnd()) || (boundary(start - 1) && after("是", "能", "可以"))
            BuiltInGuard.HESITATION_NOUN ->
                before("一丝", "一点", "她的", "他的", "我的", "自己的", "短暂的", "片刻的", "看出", "察觉", "消除", "没有") &&
                    nounEnd()
            BuiltInGuard.SILENCE_NOUN ->
                (before("打破", "打破了", "恢复", "恢复了", "保持", "陷入", "陷入了", "一片", "一阵", "短暂的", "片刻的", "长久的") &&
                    nounEnd() && !after("的")) || (boundary(start - 1) && after("被"))
            BuiltInGuard.OBSERVE_VERB -> followedByHead(OBSERVE_HEADS)
            BuiltInGuard.BITTER_COLD ->
                before("冒着", "冒了", "顶着", "忍受", "抵御") && (nounEnd() || after("赶路", "走", "回", "前行", "跋涉"))
            BuiltInGuard.BLEAK -> followedByHead(BLEAK_HEADS)
            BuiltInGuard.ENVELOPE ->
                (before("拆开", "打开", "拿出", "取出", "撕开", "放进", "收起", "一个", "这个", "那只", "那封") && nounEnd()) ||
                    followedByLocation("里面", "里", "内") || (before("把", "将") && after("翻", "拆", "打开", "夹", "撕"))
            BuiltInGuard.COUNTER ->
                (before("一张", "一个", "有个", "大", "小", "木制的", "在", "靠着", "走到", "挪到", "站到", "搬来") && nounEnd()) ||
                    followedByLocation("上面", "下面", "前面", "后面", "里面", "外面", "上", "下", "前", "后", "里", "外", "旁", "边")
            BuiltInGuard.FOOTSTEPS ->
                before("听见", "听到", "传来", "响起", "没有", "一阵", "只有") &&
                    (nounEnd() || after("越来越", "慢慢", "忽然", "突然", "从", "传来", "消失"))
            BuiltInGuard.HANDWRITING ->
                (before("认出", "认得", "辨认", "辨出", "上的", "里的", "她的", "他的", "父亲的") && nounEnd()) ||
                    after("大多模糊", "有些模糊", "已经模糊", "渐渐清楚", "已经渐渐清楚", "不太清楚", "是", "清楚", "模糊", "潦草")
            BuiltInGuard.FADED -> followedByHead(FADED_HEADS)
            BuiltInGuard.STAYED_SILENT -> {
                val clausePrefix = text.substring((start - 12).coerceAtLeast(0), start)
                    .takeLastWhile { it !in "，。！？、；：\n\r" }
                STAYED_SILENT_BLOCKERS.none { it in clausePrefix } &&
                    (boundary(end) || after("才", "又", "就"))
            }
            null -> true
        }
    }

    private fun resolveBuiltInGuard(rule: MixReadRule, context: NarrativeContext?): BuiltInGuard? {
        if (context != null) return null
        return when {
            rule.pos == "句子" && (rule.source == "别着急。" || rule.source == "一切都准备好了。") -> BuiltInGuard.STANDALONE_SENTENCE
            rule.source == "耐心" && rule.target == "patience" && rule.pos == "n." -> BuiltInGuard.PATIENCE_NOUN
            rule.source == "迟疑" && rule.target == "hesitation" && rule.pos == "n." -> BuiltInGuard.HESITATION_NOUN
            rule.source == "寂静" && rule.target == "silence" && rule.pos == "n." -> BuiltInGuard.SILENCE_NOUN
            rule.source == "观察" && rule.target == "observe" && rule.pos == "v." -> BuiltInGuard.OBSERVE_VERB
            rule.source == "严寒" && rule.target == "bitter cold" -> BuiltInGuard.BITTER_COLD
            rule.source == "萧索的" && rule.target == "bleak" -> BuiltInGuard.BLEAK
            rule.source == "信封" && rule.target == "envelope" -> BuiltInGuard.ENVELOPE
            rule.source == "柜台" && rule.target == "counter" -> BuiltInGuard.COUNTER
            rule.source == "脚步声" && rule.target == "footsteps" -> BuiltInGuard.FOOTSTEPS
            rule.source == "字迹" && rule.target == "handwriting" -> BuiltInGuard.HANDWRITING
            rule.source == "褪色的" && rule.target == "faded" -> BuiltInGuard.FADED
            rule.source == "沉默了一会儿" && rule.target == "stayed silent for a moment" -> BuiltInGuard.STAYED_SILENT
            else -> null
        }
    }

    private fun isFree(occupied: BooleanArray, start: Int, end: Int): Boolean {
        for (i in start until end) {
            if (occupied[i]) return false
        }
        return true
    }

    private fun block(occupied: BooleanArray, start: Int, end: Int) {
        val safeEnd = end.coerceAtMost(occupied.size)
        for (i in start until safeEnd) occupied[i] = true
    }

    private fun hasSpacingConflict(selected: List<Candidate>, start: Int, minSpacing: Int): Boolean {
        if (minSpacing <= 0) return false
        for (i in selected.indices) {
            if (kotlin.math.abs(selected[i].start - start) < minSpacing) return true
        }
        return false
    }

    private const val BOUNDARY_CHARS = "，。！？、；：…—,.!?;:（）()【】《》〈〉“”‘’「」『』\""
    private const val HEAD_FOLLOWERS = "的和与里内上下面边旁前后时在有给让"
    private const val LOCATION_FOLLOWERS = "有无放摆堆站坐贴挂压夹装传写是的只也都还又才正没留拿取往走伸抽翻"
    private const val NUMERAL_PREFIXES = "第每这這那另同任上下逐零〇一二三四五六七八九十百千万两兩幺亿億壹贰叁"
    private val SENTENCE_DELIMITERS = charArrayOf('。', '！', '？', '；', '.', '!', '?', '\n', '\r')
    private val STANDALONE_PREVIOUS = setOf<Char?>(null, '\n', '\r', '。', '！', '？', '.', '!', '?')
    private val OBSERVE_HEADS = listOf("四周", "周围", "扶手", "窗台", "窗外", "每扇窗", "树枝", "水面", "灯光", "天空", "云层", "环境", "反应", "动作", "变化", "样本", "情况")
    private val BLEAK_HEADS = listOf("荒村", "村庄", "街景", "街道", "田野", "冬日景象")
    private val FADED_HEADS = listOf("渡船时刻表", "时刻表", "照片", "票根", "信纸", "布条", "墨迹", "海报")
    private val STAYED_SILENT_BLOCKERS = listOf("如果", "要是", "假如", "没有", "并未", "不曾", "不是")
    private val pastActionBlockers = listOf(
        "如果", "假如", "要是", "倘若", "一旦", "即使", "无论", "假设", "除非", "是否", "或许", "也许",
        "没能", "没有", "并未", "不曾", "可能", "好像", "仿佛", "未必", "请先", "应该", "必须", "需要", "试着", "可以", "不能",
        "不会", "不妨", "记得", "等他", "等她", "等我", "等你", "等到",
    )
}
