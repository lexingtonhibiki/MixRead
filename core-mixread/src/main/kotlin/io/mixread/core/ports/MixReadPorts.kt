package io.mixread.core.ports

import io.mixread.core.engine.PlannedReplacement
import io.mixread.core.fsrs.Fsrs5Scheduler
import io.mixread.core.fsrs.FsrsCardState
import io.mixread.core.fsrs.FsrsRating
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * Universal directed language pair (`source` -> `target`, BCP-47 tags such as `zh`, `en`, `ja`).
 * Zero Android dependencies so Android, Browser, and iOS cores share identical semantics.
 */
data class LanguagePair(
    val source: String,
    val target: String,
) {
    init {
        require(source.isNotBlank()) { "source language must not be blank" }
        require(target.isNotBlank()) { "target language must not be blank" }
        require(!source.trim().equals(target.trim(), ignoreCase = true)) {
            "source and target languages must differ ($source)"
        }
    }

    val code: String
        get() = "${source.trim()}-${target.trim()}"

    fun reversed(): LanguagePair = LanguagePair(source = target.trim(), target = source.trim())

    override fun toString(): String = code

    companion object {
        val ZH_EN = LanguagePair("zh", "en")
        val EN_ZH = LanguagePair("en", "zh")
        val ZH_JA = LanguagePair("zh", "ja")

        fun parse(raw: String): LanguagePair {
            val cleaned = raw.trim()
            val separator = if ("->" in cleaned) "->" else "-"
            require(separator in cleaned) { "Invalid language pair: $raw" }
            val src = cleaned.substringBefore(separator).trim().lowercase(Locale.ROOT)
            val tgt = cleaned.substringAfter(separator).trim()
            return LanguagePair(src, tgt)
        }
    }
}

/** Universal 6-band lexical difficulty ladder (`1..6`), language-pair independent. */
enum class LexicalTier(
    val level: Int,
    val labelEn: String,
    val labelZh: String,
) {
    TIER_1_FOUNDATION(1, "Foundation", "G1 基础"),
    TIER_2_JUNIOR(2, "Elementary", "G2 初中"),
    TIER_3_SENIOR(3, "Intermediate", "G3 高中"),
    TIER_4_COLLEGE(4, "Upper-Intermediate", "G4 四级"),
    TIER_5_ADVANCED(5, "Advanced", "G5 六级/考研"),
    TIER_6_SPECIALIST(6, "Specialist", "G6 进阶/专业");

    companion object {
        const val MIN: Int = 1
        const val MAX: Int = 6

        fun isValid(level: Int): Boolean = level in MIN..MAX

        fun fromLevel(level: Int): LexicalTier = when (level.coerceIn(MIN, MAX)) {
            1 -> TIER_1_FOUNDATION
            2 -> TIER_2_JUNIOR
            3 -> TIER_3_SENIOR
            4 -> TIER_4_COLLEGE
            5 -> TIER_5_ADVANCED
            else -> TIER_6_SPECIALIST
        }
    }
}

/** Result of masking sensitive personal/secret spans with reversible `[[MIXREAD_PII_i]]` placeholders. */
data class RedactedText(
    val masked: String,
    val tokens: Map<String, String>,
) {
    val hasRedactions: Boolean get() = tokens.isNotEmpty()
}

/**
 * Local-only PII and secret redactor enforced before any remote translation or LLM call.
 *
 * Masks (in precedence order):
 * 1. API keys & secret tokens (`sk-...`, `ghp_...`, `github_pat_...`, `AIza...`, `AKIA...`)
 * 2. Email addresses
 * 3. Payment / bank card numbers (13–19 digits, contiguous or space/hyphen grouped)
 * 4. Phone numbers (Mainland China mobile/landline and international E.164/formatted numbers)
 */
interface PiiRedactor {
    fun redact(text: String): RedactedText
    fun restore(text: String, tokens: Map<String, String>): String
    fun restore(redacted: RedactedText): String = restore(redacted.masked, redacted.tokens)

    companion object : PiiRedactor {
        private val PLACEHOLDER_REGEX = Regex("""\[\[MIXREAD_PII_\d+]]""")

        private val SECRET_KEY_REGEX = Regex(
            """(?<![A-Za-z0-9_])(?:sk-[A-Za-z0-9_-]{8,}|gh[pousr]_[A-Za-z0-9]{8,}|github_pat_[A-Za-z0-9_]{10,}|AIza[0-9A-Za-z_-]{10,}|AKIA[0-9A-Z]{16})(?![A-Za-z0-9_-])""",
        )

        private val EMAIL_REGEX = Regex(
            """(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}(?![A-Za-z0-9.-])""",
        )

        private val CARD_REGEX = Regex(
            """(?<![\d+])(?:\d{13,19}|\d{4}(?:[ -]\d{4}){2,3}(?:[ -]\d{1,4})?|\d{4}[ -]\d{6}[ -]\d{5})(?!\d)""",
        )

        private val PHONE_INTL_REGEX = Regex(
            """(?<!\d)\+\d{1,3}(?:[ -]?\(?\d{1,4}\)?){2,5}(?!\d)""",
        )

        private val PHONE_CN_MOBILE_REGEX = Regex(
            """(?<!\d)(?:(?:\+?86|0086)[ -]?)?1[3-9]\d[ -]?\d{4}[ -]?\d{4}(?!\d)""",
        )

        private val PHONE_CN_LANDLINE_REGEX = Regex(
            """(?<!\d)(?:\(0\d{2,3}\)[ -]?|0\d{2,3}-)\d{7,8}(?!\d)""",
        )

        private val PHONE_US_LOCAL_REGEX = Regex(
            """(?<!\d)(?:\(\d{3}\)[ -]?|\d{3}-)\d{3}-\d{4}(?!\d)""",
        )

        private data class Span(val start: Int, val end: Int)

        override fun redact(text: String): RedactedText {
            if (text.isEmpty()) return RedactedText(masked = text, tokens = emptyMap())

            val accepted = ArrayList<Span>()

            fun tryAdd(start: Int, end: Int) {
                if (end <= start) return
                for (i in accepted.indices) {
                    val existing = accepted[i]
                    if (start < existing.end && existing.start < end) return
                }
                accepted.add(Span(start, end))
            }

            // 1. Secret / API keys first so embedded digits are never partially masked.
            for (m in SECRET_KEY_REGEX.findAll(text)) {
                tryAdd(m.range.first, m.range.last + 1)
            }

            // 2. Email addresses.
            for (m in EMAIL_REGEX.findAll(text)) {
                tryAdd(m.range.first, m.range.last + 1)
            }

            // 3. 13–19 digit payment/bank card numbers (before phone numbers).
            for (m in CARD_REGEX.findAll(text)) {
                val digitCount = m.value.count(Char::isDigit)
                if (digitCount in 13..19) {
                    tryAdd(m.range.first, m.range.last + 1)
                }
            }

            // 4. Phone numbers (international, CN mobile, CN landline, US formatted).
            for (m in PHONE_INTL_REGEX.findAll(text)) {
                val digitCount = m.value.count(Char::isDigit)
                if (digitCount in 8..15) {
                    tryAdd(m.range.first, m.range.last + 1)
                }
            }
            for (m in PHONE_CN_MOBILE_REGEX.findAll(text)) {
                tryAdd(m.range.first, m.range.last + 1)
            }
            for (m in PHONE_CN_LANDLINE_REGEX.findAll(text)) {
                tryAdd(m.range.first, m.range.last + 1)
            }
            for (m in PHONE_US_LOCAL_REGEX.findAll(text)) {
                tryAdd(m.range.first, m.range.last + 1)
            }

            if (accepted.isEmpty()) {
                return RedactedText(masked = text, tokens = emptyMap())
            }

            accepted.sortBy { it.start }

            val tokens = LinkedHashMap<String, String>(accepted.size * 2)
            val sb = StringBuilder(text.length + accepted.size * 16)
            var cursor = 0
            var tokenIndex = 0
            for (span in accepted) {
                if (span.start > cursor) {
                    sb.append(text, cursor, span.start)
                }
                var placeholder = "[[MIXREAD_PII_$tokenIndex]]"
                while (placeholder in text || placeholder in tokens) {
                    tokenIndex++
                    placeholder = "[[MIXREAD_PII_$tokenIndex]]"
                }
                tokenIndex++
                val original = text.substring(span.start, span.end)
                tokens[placeholder] = original
                sb.append(placeholder)
                cursor = span.end
            }
            if (cursor < text.length) {
                sb.append(text, cursor, text.length)
            }
            return RedactedText(masked = sb.toString(), tokens = tokens)
        }

        override fun restore(text: String, tokens: Map<String, String>): String {
            if (text.isEmpty() || tokens.isEmpty()) return text
            return PLACEHOLDER_REGEX.replace(text) { match ->
                tokens[match.value] ?: match.value
            }
        }
    }
}

/** Input payload for [TranslationPort]. */
data class TranslationRequest(
    val text: String,
    val languagePair: LanguagePair,
    val context: String? = null,
    val preservedTerms: Set<String> = emptySet(),
)

/** Result returned by [TranslationPort]. */
data class TranslationResult(
    val translatedText: String,
    val providerId: String,
    val wasRedacted: Boolean = false,
    val redactedTokenCount: Int = 0,
)

/** Hexagonal port for local or remote translation engines. */
interface TranslationPort {
    val providerId: String
    val isLocal: Boolean
    suspend fun translate(request: TranslationRequest): TranslationResult
}

/**
 * Mandatory privacy boundary around any remote [TranslationPort].
 *
 * When [port.isLocal] is `false`, EVERY outbound text field (`text`, `context`, and
 * `preservedTerms`) is redacted locally via [redactor] before invoking [port.translate],
 * and placeholders are restored locally afterward — guaranteeing zero raw PII leaves the device.
 */
class SafeRemoteTranslationGateway(
    private val port: TranslationPort,
    private val redactor: PiiRedactor = PiiRedactor,
) : TranslationPort {
    override val providerId: String get() = port.providerId
    override val isLocal: Boolean get() = port.isLocal

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        if (port.isLocal) {
            return port.translate(request)
        }

        val redactedMain = redactor.redact(request.text)
        val redactedContext = request.context?.let { redactor.redact(it) }
        var extraRedactedCount = 0
        val safePreservedTerms = if (request.preservedTerms.isEmpty()) {
            emptySet()
        } else {
            request.preservedTerms.mapTo(LinkedHashSet(request.preservedTerms.size)) { term ->
                val r = redactor.redact(term)
                extraRedactedCount += r.tokens.size
                r.masked
            }
        }

        val safeRequest = request.copy(
            text = redactedMain.masked,
            context = redactedContext?.masked,
            preservedTerms = safePreservedTerms,
        )

        val remoteResult = port.translate(safeRequest)
        val restoredText = redactor.restore(remoteResult.translatedText, redactedMain.tokens)
        val totalTokens = redactedMain.tokens.size +
            (redactedContext?.tokens?.size ?: 0) +
            extraRedactedCount

        return remoteResult.copy(
            translatedText = restoredText,
            wasRedacted = totalTokens > 0,
            redactedTokenCount = totalTokens,
        )
    }
}

/** Hexagonal port for local-first or optional cloud speech synthesis. */
interface TtsPort {
    val providerId: String
    val isLocal: Boolean
    val supportedLocales: Set<String>
    suspend fun speak(text: String, locale: String, rate: Float = 1.0f): Boolean
}

/** Normalized readable document emitted by a [ContentExtractorPort] adapter. */
data class ExtractedDocument(
    val sourceUri: String,
    val title: String,
    val author: String = "",
    val siteName: String = "",
    val language: String = "zh",
    val paragraphs: List<String>,
    val metadata: Map<String, String> = emptyMap(),
) {
    val fullText: String
        get() = paragraphs.joinToString("\n\n")
}

/** Hexagonal port for extracting clean readable prose from URLs, files, or web articles. */
interface ContentExtractorPort {
    val extractorId: String
    fun supports(sourceUri: String): Boolean
    suspend fun extract(sourceUri: String): ExtractedDocument
}

/** Hexagonal port decoupling spaced-repetition scheduling from platform persistence. */
interface MemorySchedulerPort {
    fun retrievability(state: FsrsCardState, nowMillis: Long): Double
    fun review(
        current: FsrsCardState,
        rating: FsrsRating,
        nowMillis: Long,
        isReinforcement: Boolean = false,
    ): FsrsCardState
    fun deferAsTooEasy(current: FsrsCardState, nowMillis: Long): FsrsCardState
    fun dormancyDaysRemaining(state: FsrsCardState, nowMillis: Long): Int
}

/** Default pure-Kotlin FSRS-5 adapter implementing [MemorySchedulerPort]. */
object Fsrs5MemorySchedulerAdapter : MemorySchedulerPort {
    override fun retrievability(state: FsrsCardState, nowMillis: Long): Double {
        val elapsedDays = if (state.lastReviewMillis > 0L && nowMillis > state.lastReviewMillis) {
            (nowMillis - state.lastReviewMillis).toDouble() / Fsrs5Scheduler.DAY_MILLIS.toDouble()
        } else {
            0.0
        }
        return Fsrs5Scheduler.retrievability(state.stabilityDays, elapsedDays)
    }

    override fun review(
        current: FsrsCardState,
        rating: FsrsRating,
        nowMillis: Long,
        isReinforcement: Boolean,
    ): FsrsCardState = Fsrs5Scheduler.review(current, rating, nowMillis, isReinforcement)

    override fun deferAsTooEasy(current: FsrsCardState, nowMillis: Long): FsrsCardState =
        Fsrs5Scheduler.deferAsTooEasy(current, nowMillis)

    override fun dormancyDaysRemaining(state: FsrsCardState, nowMillis: Long): Int =
        Fsrs5Scheduler.dormancyDaysRemaining(state, nowMillis)
}

/** Available speech synthesis providers behind the latency-budget [TtsRouter]. */
enum class TtsProviderKind {
    SYSTEM_OS,
    LOCAL_NEURAL_PLUGIN,
    BYOK_CLOUD,
}

/**
 * Optional on-device neural TTS plugin (e.g., Sherpa-ONNX Piper / Kokoro adapter)
 * gated by [TtsRouter]'s cold-start latency ceiling.
 */
interface LocalTtsPlugin {
    val pluginId: String
    val isReady: Boolean
    val estimatedColdStartMs: Long
    fun speak(
        text: String,
        locale: String,
        onComplete: () -> Unit = {},
        onError: () -> Unit = {},
    ): Boolean
    fun stop()
    fun release()
}

/** Deterministic provider selection outcome returned by [TtsRouter.decide]. */
data class TtsRouteDecision(
    val provider: TtsProviderKind,
    val fellBackToSystem: Boolean,
    val reason: String,
)

/**
 * Latency-budget TTS provider router mirroring `MixReadSpec.PortContracts.routeTts`.
 *
 * Selects [TtsProviderKind.LOCAL_NEURAL_PLUGIN] strictly when:
 * `preferred == TtsProviderKind.LOCAL_NEURAL_PLUGIN && plugin != null && plugin.isReady && plugin.estimatedColdStartMs <= maxColdStartMs`.
 * In all other cases it routes immediately to [TtsProviderKind.SYSTEM_OS] so pronunciation
 * never stalls behind slow neural cold starts.
 */
object TtsRouter {
    const val MAX_LOCAL_NEURAL_COLD_START_MS: Long = 50L

    fun decide(
        preferred: TtsProviderKind,
        plugin: LocalTtsPlugin?,
        maxColdStartMs: Long = MAX_LOCAL_NEURAL_COLD_START_MS,
    ): TtsRouteDecision {
        if (preferred == TtsProviderKind.SYSTEM_OS) {
            return TtsRouteDecision(
                provider = TtsProviderKind.SYSTEM_OS,
                fellBackToSystem = false,
                reason = "system_os_preferred",
            )
        }
        if (preferred != TtsProviderKind.LOCAL_NEURAL_PLUGIN) {
            return TtsRouteDecision(
                provider = TtsProviderKind.SYSTEM_OS,
                fellBackToSystem = true,
                reason = "provider_${preferred.name.lowercase(Locale.ROOT)}_fallback_to_system",
            )
        }
        if (plugin == null) {
            return TtsRouteDecision(
                provider = TtsProviderKind.SYSTEM_OS,
                fellBackToSystem = true,
                reason = "local_neural_plugin_missing",
            )
        }
        if (!plugin.isReady) {
            return TtsRouteDecision(
                provider = TtsProviderKind.SYSTEM_OS,
                fellBackToSystem = true,
                reason = "local_neural_plugin_not_ready:${plugin.pluginId}",
            )
        }
        if (plugin.estimatedColdStartMs > maxColdStartMs) {
            return TtsRouteDecision(
                provider = TtsProviderKind.SYSTEM_OS,
                fellBackToSystem = true,
                reason = "local_neural_cold_start_exceeds_budget:${plugin.pluginId}:${plugin.estimatedColdStartMs}ms>${maxColdStartMs}ms",
            )
        }
        return TtsRouteDecision(
            provider = TtsProviderKind.LOCAL_NEURAL_PLUGIN,
            fellBackToSystem = false,
            reason = "local_neural_within_budget:${plugin.pluginId}:${plugin.estimatedColdStartMs}ms<=${maxColdStartMs}ms",
        )
    }
}

/** Per-candidate verdict returned by a whole-paragraph [ContextualReplacementVetter]. */
sealed interface CandidateVerdict {
    data object Keep : CandidateVerdict
    data object Drop : CandidateVerdict
    data class RefineGloss(val contextualMeaning: String) : CandidateVerdict
}

/**
 * Hexagonal port for whole-paragraph contextual disambiguation of planned replacements.
 *
 * Always receives the complete paragraph together with ALL candidate [PlannedReplacement]s,
 * eliminating pre-detect ambiguity causality inversion.
 */
interface ContextualReplacementVetter {
    val vetterId: String
    val isAvailable: Boolean
    suspend fun vetParagraph(
        paragraph: String,
        candidates: List<PlannedReplacement>,
    ): Map<String, CandidateVerdict>
}

/**
 * Safe vetting gateway mirroring `MixReadSpec.PortContracts.vetWithFallback`.
 *
 * Verdict map key convention:
 * - Primary key: `"${rep.originalStart}:${rep.originalEnd}:${rep.tokenId}"` (see [candidateKey]),
 *   uniquely identifying each span occurrence even when the same `tokenId` repeats in a paragraph.
 * - Fallback key: `rep.tokenId` when the composite key is absent from the returned map.
 * - Missing verdict: defaults to [CandidateVerdict.Keep].
 *
 * Invariants guaranteed regardless of vetter output or failure:
 * 1. Offline/unavailable/null/error fallback returns `candidates` verbatim (rethrowing [CancellationException]).
 * 2. Output size never exceeds `candidates.size` (`result.size <= candidates.size`).
 * 3. Never invents new spans and never mutates `originalStart`, `originalEnd`, `tokenId`, or `target`;
 *    only `meaning` may be refined when [CandidateVerdict.RefineGloss.contextualMeaning] is non-blank.
 */
object ContextualVettingGateway {
    fun candidateKey(replacement: PlannedReplacement): String =
        "${replacement.originalStart}:${replacement.originalEnd}:${replacement.tokenId}"

    suspend fun vetWithFallback(
        paragraph: String,
        candidates: List<PlannedReplacement>,
        vetter: ContextualReplacementVetter?,
    ): List<PlannedReplacement> {
        if (candidates.isEmpty() || vetter == null || !vetter.isAvailable) {
            return candidates
        }

        val verdicts = runCatching {
            vetter.vetParagraph(paragraph, candidates)
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            return candidates
        }

        val vetted = ArrayList<PlannedReplacement>(candidates.size)
        for (rep in candidates) {
            val verdict = verdicts[candidateKey(rep)] ?: verdicts[rep.tokenId] ?: CandidateVerdict.Keep
            when (verdict) {
                CandidateVerdict.Keep -> vetted.add(rep)
                CandidateVerdict.Drop -> Unit
                is CandidateVerdict.RefineGloss -> {
                    val refined = verdict.contextualMeaning.trim()
                    if (refined.isNotBlank()) {
                        vetted.add(rep.copy(meaning = refined))
                    } else {
                        vetted.add(rep)
                    }
                }
            }
        }
        return vetted
    }
}
