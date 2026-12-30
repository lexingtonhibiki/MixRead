import Foundation

// MARK: - Local TTS 50ms Latency-Budget Router (PortContracts.lean Part 1)

/// Available speech synthesis providers behind the latency-budget `TtsRouter`.
/// Mirrors `formal/MixReadSpec/MixReadSpec/PortContracts.lean`'s `TtsProviderKind`.
public enum TtsProviderKind: String, Equatable, Hashable, Codable, Sendable, CaseIterable {
    case systemOs = "system_os"
    case localNeuralPlugin = "local_neural_plugin"
    case byokCloud = "byok_cloud"
}

/// Optional on-device neural TTS plugin (e.g., Sherpa-ONNX Piper / Kokoro adapter)
/// gated by `TtsRouter`'s strict 50ms cold-start latency ceiling.
public protocol LocalTtsPlugin: Sendable {
    var pluginId: String { get }
    var coldStartBudgetMs: Int { get }
    var estimatedColdStartMs: Int { get }
    var isReady: Bool { get }
    var supportedLocales: [String] { get }

    func speak(text: String, locale: String, rate: Float) async -> Bool
    func stop() async
}

public extension LocalTtsPlugin {
    var coldStartBudgetMs: Int { TtsRouter.maxColdStartMs }
    func stop() async {}
}

/// Deterministic provider selection outcome returned by `TtsRouter.decide`.
/// Mirrors `PortContracts.lean`'s `TtsRouteResult` (`spoke == true` always).
public struct TtsRouteDecision: Equatable, Hashable, Sendable {
    public let provider: TtsProviderKind
    public let spoke: Bool
    public let fellBackToSystem: Bool
    public let reason: String

    public init(
        provider: TtsProviderKind,
        spoke: Bool = true,
        fellBackToSystem: Bool,
        reason: String
    ) {
        self.provider = provider
        self.spoke = spoke
        self.fellBackToSystem = fellBackToSystem
        self.reason = reason
    }
}

/// Latency-budget TTS provider router mirroring `PortContracts.lean`'s `routeTts` 1:1.
///
/// Machine-checked invariants:
/// 1. `tts_never_blocks_on_slow_plugin`: any plugin with `estimatedColdStartMs > maxColdStartMs`
///    immediately routes to `.systemOs`.
/// 2. `tts_routing_is_total`: every routing call always produces `spoke == true`.
/// 3. `tts_fast_plugin_selected_within_budget`: a preferred, ready plugin within budget
///    (`estimatedColdStartMs <= maxColdStartMs`) is selected directly.
public enum TtsRouter {
    public static let maxColdStartMs: Int = 50

    public static func decide(
        preferred: TtsProviderKind,
        plugin: (any LocalTtsPlugin)?,
        requestedLocale: String? = nil,
        maxColdStartMs: Int = TtsRouter.maxColdStartMs
    ) -> TtsRouteDecision {
        if preferred == .systemOs {
            return TtsRouteDecision(
                provider: .systemOs,
                spoke: true,
                fellBackToSystem: false,
                reason: "system_os_preferred"
            )
        }
        guard preferred == .localNeuralPlugin else {
            return TtsRouteDecision(
                provider: .systemOs,
                spoke: true,
                fellBackToSystem: true,
                reason: "provider_\(preferred.rawValue)_fallback_to_system"
            )
        }
        guard let plugin else {
            return TtsRouteDecision(
                provider: .systemOs,
                spoke: true,
                fellBackToSystem: true,
                reason: "local_neural_plugin_missing"
            )
        }
        guard plugin.isReady else {
            return TtsRouteDecision(
                provider: .systemOs,
                spoke: true,
                fellBackToSystem: true,
                reason: "local_neural_plugin_not_ready:\(plugin.pluginId)"
            )
        }
        guard plugin.estimatedColdStartMs <= maxColdStartMs else {
            return TtsRouteDecision(
                provider: .systemOs,
                spoke: true,
                fellBackToSystem: true,
                reason: "local_neural_cold_start_exceeds_budget:\(plugin.pluginId):\(plugin.estimatedColdStartMs)ms>\(maxColdStartMs)ms"
            )
        }
        if let requestedLocale, !requestedLocale.isEmpty, !plugin.supportedLocales.isEmpty {
            let supportsAccent = plugin.supportedLocales.contains { candidate in
                SpeechLocaleIsolation.matchesStrictAccent(
                    candidateLocale: candidate,
                    requestedLocale: requestedLocale
                )
            }
            if !supportsAccent {
                return TtsRouteDecision(
                    provider: .systemOs,
                    spoke: true,
                    fellBackToSystem: true,
                    reason: "local_neural_locale_unsupported:\(plugin.pluginId):\(requestedLocale)"
                )
            }
        }

        return TtsRouteDecision(
            provider: .localNeuralPlugin,
            spoke: true,
            fellBackToSystem: false,
            reason: "local_neural_within_budget:\(plugin.pluginId):\(plugin.estimatedColdStartMs)ms<=\(maxColdStartMs)ms"
        )
    }

    /// Executes speech through the routed provider with guaranteed non-blocking fallback to `systemFallback`.
    public static func speakWithFallback(
        text: String,
        locale: String,
        rate: Float = 1.0,
        preferred: TtsProviderKind,
        plugin: (any LocalTtsPlugin)?,
        maxColdStartMs: Int = TtsRouter.maxColdStartMs,
        systemFallback: @Sendable (_ text: String, _ locale: String, _ rate: Float) async -> Void
    ) async -> TtsRouteDecision {
        let decision = decide(
            preferred: preferred,
            plugin: plugin,
            requestedLocale: locale,
            maxColdStartMs: maxColdStartMs
        )
        if decision.provider == .localNeuralPlugin, let plugin {
            let played = await plugin.speak(text: text, locale: locale, rate: rate)
            if played {
                return decision
            }
            await systemFallback(text, locale, rate)
            return TtsRouteDecision(
                provider: .systemOs,
                spoke: true,
                fellBackToSystem: true,
                reason: "local_neural_runtime_fallback:\(plugin.pluginId)"
            )
        }
        await systemFallback(text, locale, rate)
        return decision
    }
}

// MARK: - Whole-Paragraph Contextual Vetter Port (PortContracts.lean Part 2)

/// Per-candidate verdict returned by a whole-paragraph `ContextualReplacementVetter`.
/// Mirrors `PortContracts.lean`'s `CandidateVerdict`.
public enum CandidateVerdict: Equatable, Hashable, Sendable {
    case keep
    case drop
    case refineGloss(contextualMeaning: String)
}

/// Hexagonal port for whole-paragraph contextual disambiguation of sparse replacements.
///
/// Always receives the complete paragraph together with ALL candidate `SparseMatch` entries,
/// preventing pre-detect ambiguity causality inversion.
public protocol ContextualReplacementVetter: Sendable {
    var vetterId: String { get }
    var isAvailable: Bool { get }

    func vetParagraph(
        _ paragraph: String,
        candidates: [SparseMatch]
    ) async throws -> [String: CandidateVerdict]
}

/// Safe vetting gateway mirroring `PortContracts.lean`'s `vetWithFallback` 1:1.
///
/// Machine-checked invariants guaranteed regardless of vetter output or failure:
/// 1. `vetter_preserves_cap`: output count never exceeds `candidates.count` (or `maxPerPage`).
/// 2. `vetter_preserves_protected_invariance`: never invents new spans and never mutates
///    `span`, `rule.id`, `rule.source`, or `rule.target`; every protected-span guarantee holds.
/// 3. `vetter_offline_fallback_exact`: when `vetter == nil`, `!vetter.isAvailable`, or the
///    vetter throws an error, returns `candidates` unchanged (respecting `maxPerPage`/shields if passed).
public enum ContextualVettingGateway {
    /// Composite key uniquely identifying a candidate span occurrence even when the same rule repeats.
    public static func candidateKey(_ match: SparseMatch) -> String {
        "\(match.span.start):\(match.span.stop):\(match.rule.id)"
    }

    /// Pure span-level vetting helper matching `PortContracts.lean`'s `vetWithFallback` directly.
    public static func vetSpansWithFallback(
        slmAvailable: Bool,
        candidates: [TextSpan],
        verdict: (TextSpan) -> CandidateVerdict
    ) -> [TextSpan] {
        guard slmAvailable else { return candidates }
        return candidates.filter { verdict($0) != .drop }
    }

    /// Applies a verdict dictionary to `candidates` while enforcing cap and protected-span invariants.
    public static func applyVerdicts(
        candidates: [SparseMatch],
        verdicts: [String: CandidateVerdict],
        maxPerPage: Int? = nil,
        protectedSpans: [ProtectedSpan] = []
    ) -> [SparseMatch] {
        let capLimit = maxPerPage.map { max(0, $0) } ?? candidates.count
        guard capLimit > 0, !candidates.isEmpty else { return [] }

        var vetted: [SparseMatch] = []
        vetted.reserveCapacity(min(capLimit, candidates.count))

        for candidate in candidates {
            if vetted.count >= capLimit { break }
            if !protectedSpans.isEmpty,
               protectedSpans.contains(where: { $0.blocks(candidate.span) }) {
                continue
            }

            let resolvedVerdict = verdicts[candidateKey(candidate)]
                ?? verdicts[candidate.id]
                ?? verdicts[candidate.rule.id]
                ?? .keep

            switch resolvedVerdict {
            case .keep:
                vetted.append(candidate)
            case .drop:
                continue
            case .refineGloss(let contextualMeaning):
                let refined = contextualMeaning.trimmingCharacters(in: .whitespacesAndNewlines)
                if refined.isEmpty {
                    vetted.append(candidate)
                } else {
                    let updatedRule = LexiconRule(
                        id: candidate.rule.id,
                        source: candidate.rule.source,
                        target: candidate.rule.target,
                        ipaUs: candidate.rule.ipaUs,
                        ipaUk: candidate.rule.ipaUk,
                        meaning: refined,
                        pos: candidate.rule.pos,
                        tier: candidate.rule.tier,
                        packId: candidate.rule.packId,
                        sampleSentence: candidate.rule.sampleSentence
                    )
                    vetted.append(SparseMatch(span: candidate.span, rule: updatedRule))
                }
            }
        }
        return vetted
    }

    /// Runs `vetter` over the whole paragraph with guaranteed exact offline fallback.
    public static func vetWithFallback(
        paragraph: String,
        candidates: [SparseMatch],
        vetter: (any ContextualReplacementVetter)?,
        maxPerPage: Int? = nil,
        protectedSpans: [ProtectedSpan] = []
    ) async -> [SparseMatch] {
        func fallbackCandidates() -> [SparseMatch] {
            var base = candidates
            if !protectedSpans.isEmpty {
                base = base.filter { match in
                    !protectedSpans.contains(where: { $0.blocks(match.span) })
                }
            }
            if let maxPerPage {
                let safeCap = max(0, maxPerPage)
                if base.count > safeCap {
                    base = Array(base.prefix(safeCap))
                }
            }
            return base
        }

        guard !candidates.isEmpty, let vetter, vetter.isAvailable else {
            return fallbackCandidates()
        }

        do {
            let verdicts = try await vetter.vetParagraph(paragraph, candidates: candidates)
            return applyVerdicts(
                candidates: candidates,
                verdicts: verdicts,
                maxPerPage: maxPerPage,
                protectedSpans: protectedSpans
            )
        } catch {
            return fallbackCandidates()
        }
    }
}
