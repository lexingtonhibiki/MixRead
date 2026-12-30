import Foundation

// MARK: - Hexagonal Architecture Metadata (HexagonalDag.lean)

/// Architectural modules mirroring `formal/MixReadSpec/MixReadSpec/HexagonalDag.lean`.
public enum HexagonalModule: String, CaseIterable, Sendable {
    case coreDomain
    case coreLexicon
    case coreFsrs
    case coreMatcher
    case coreExtractor
    case corePorts
    case platformAndroid
    case platformIos
    case platformBrowser

    /// Strictly ordered layer rank (`coreDomain = 0`, core engines `= 1`, `corePorts = 2`, platforms `= 3`).
    public var rank: Int {
        switch self {
        case .coreDomain: return 0
        case .coreLexicon, .coreFsrs, .coreMatcher, .coreExtractor: return 1
        case .corePorts: return 2
        case .platformAndroid, .platformIos, .platformBrowser: return 3
        }
    }

    public var isCore: Bool {
        rank <= 2
    }

    /// Strict acyclic dependency rule: `src` may depend on `dst` iff `dst.rank < src.rank`.
    public static func allowedDependency(from src: HexagonalModule, to dst: HexagonalModule) -> Bool {
        dst.rank < src.rank
    }
}

// MARK: - Universal Domain Value Types

/// Directed language pair (`source -> target`), structurally ready for any pair (currently polishing `zh -> en`).
public struct LanguagePair: Equatable, Hashable, Codable, Sendable {
    public let source: String
    public let target: String

    public init(source: String, target: String) {
        self.source = source.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        self.target = target.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    public var identifier: String { "\(source)->\(target)" }

    public static let zhToEn = LanguagePair(source: "zh", target: "en")
    public static let enToZh = LanguagePair(source: "en", target: "zh")
    public static let zhToJa = LanguagePair(source: "zh", target: "ja")
    public static let enToJa = LanguagePair(source: "en", target: "ja")
}

/// Universal 6-band lexical proficiency tier (`G1...G6`).
public enum LexicalTier: Int, Codable, Sendable, CaseIterable, Comparable {
    case tier1 = 1
    case tier2 = 2
    case tier3 = 3
    case tier4 = 4
    case tier5 = 5
    case tier6 = 6

    public static func < (lhs: LexicalTier, rhs: LexicalTier) -> Bool {
        lhs.rawValue < rhs.rawValue
    }

    public var shortCode: String {
        "G\(rawValue)"
    }

    public var displayName: String {
        switch self {
        case .tier1: return "G1 · 基础高频"
        case .tier2: return "G2 · 日常核心"
        case .tier3: return "G3 · 进阶表达"
        case .tier4: return "G4 · 文学/六级"
        case .tier5: return "G5 · 考研/雅思"
        case .tier6: return "G6 · 学术/GRE"
        }
    }

    public static func clamped(_ raw: Int) -> LexicalTier {
        LexicalTier(rawValue: min(6, max(1, raw))) ?? .tier2
    }
}

// MARK: - PII Redaction & Safe Remote Translation Gateway

/// Result of local PII masking prior to any remote LLM or translation call.
public struct RedactedText: Equatable, Sendable {
    public let masked: String
    public let tokens: [String: String]

    public init(masked: String, tokens: [String: String]) {
        self.masked = masked
        self.tokens = tokens
    }

    public var containsRedactions: Bool {
        !tokens.isEmpty
    }
}

/// Mandatory local PII redactor that replaces emails, phone numbers, payment cards,
/// and API/secret tokens with reversible `[[MIXREAD_PII_i]]` placeholders.
public struct PiiRedactor: Sendable {
    public init() {}

    public static let shared = PiiRedactor()

    /// Ordered patterns: secrets & emails first so embedded digits are never partially masked.
    private static let compiledPatterns: [(name: String, regex: NSRegularExpression, requiresCardDigitCheck: Bool)] = {
        let specs: [(String, String, Bool)] = [
            // API keys & cloud secrets
            ("secret", #"\b(?:sk-[A-Za-z0-9_-]{16,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AIza[0-9A-Za-z_-]{20,}|AKIA[0-9A-Z]{16})\b"#, false),
            // Email addresses
            ("email", #"[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}"#, false),
            // Payment card numbers (13-19 digits, optionally grouped with spaces or hyphens)
            ("card", #"(?<![A-Za-z0-9])\d(?:[ \-]?\d){12,18}(?![A-Za-z0-9])"#, true),
            // Mainland China mobile numbers (with optional +86 / 86 prefix)
            ("cn_phone", #"(?<!\d)(?:\+?86[\- ]?)?1[3-9]\d{9}(?!\d)"#, false),
            // International phone numbers (E.164 or formatted +CC ...)
            ("intl_phone", #"(?<!\d)\+[1-9]\d{0,2}[\-.\s]?\(?\d{1,4}\)?[\-.\s]?\d{3,4}[\-.\s]?\d{3,4}(?!\d)"#, false),
        ]
        return specs.compactMap { name, pattern, cardCheck in
            guard let regex = try? NSRegularExpression(pattern: pattern, options: []) else {
                return nil
            }
            return (name, regex, cardCheck)
        }
    }()

    public func redact(_ text: String) -> RedactedText {
        guard !text.isEmpty else {
            return RedactedText(masked: text, tokens: [:])
        }

        var working = text
        var tokens: [String: String] = [:]
        var nextIndex = 0

        for entry in Self.compiledPatterns {
            let nsWorking = working as NSString
            let fullRange = NSRange(location: 0, length: nsWorking.length)
            let matches = entry.regex.matches(in: working, options: [], range: fullRange)
            guard !matches.isEmpty else { continue }

            // Collect valid non-placeholder matches in left-to-right order to assign deterministic indices.
            var accepted: [(range: NSRange, value: String, placeholder: String)] = []
            for match in matches {
                let rawValue = nsWorking.substring(with: match.range)
                if rawValue.contains("[[MIXREAD_PII_") { continue }
                if entry.requiresCardDigitCheck {
                    let digitCount = rawValue.unicodeScalars.filter { $0.value >= 48 && $0.value <= 57 }.count
                    guard digitCount >= 13 && digitCount <= 19 else { continue }
                }
                let placeholder = "[[MIXREAD_PII_\(nextIndex)]]"
                nextIndex += 1
                tokens[placeholder] = rawValue
                accepted.append((match.range, rawValue, placeholder))
            }

            // Replace back-to-front so UTF-16 NSRanges remain exact.
            let mutable = NSMutableString(string: working)
            for item in accepted.reversed() {
                mutable.replaceCharacters(in: item.range, with: item.placeholder)
            }
            working = mutable as String
        }

        return RedactedText(masked: working, tokens: tokens)
    }

    public func restore(_ text: String, tokens: [String: String]) -> String {
        guard !tokens.isEmpty, !text.isEmpty else { return text }
        var restored = text
        // Restore longest placeholders first so `[[MIXREAD_PII_10]]` is never shadowed by `[[MIXREAD_PII_1]]`.
        for key in tokens.keys.sorted(by: { $0.count > $1.count }) {
            if let original = tokens[key] {
                restored = restored.replacingOccurrences(of: key, with: original)
            }
        }
        return restored
    }
}

/// Formal transition states matching `HexagonalDag.lean`'s `TranslationState`.
public enum TranslationPipelineState: Equatable, Sendable {
    case raw
    case redacted
    case dispatchedRemote(piiRedacted: Bool)
    case restored
}

/// Formal transition events matching `HexagonalDag.lean`'s `TranslationEvent`.
public enum TranslationPipelineEvent: Equatable, Sendable {
    case redactPii
    case sendRemote
    case restorePii
}

/// Pure transition function enforcing `remote_translation_requires_pii_redaction`.
public enum TranslationPipelineFsm {
    public static func step(
        _ state: TranslationPipelineState,
        event: TranslationPipelineEvent
    ) -> TranslationPipelineState? {
        switch (state, event) {
        case (.raw, .redactPii):
            return .redacted
        case (.redacted, .sendRemote):
            return .dispatchedRemote(piiRedacted: true)
        case (.dispatchedRemote(piiRedacted: true), .restorePii):
            return .restored
        default:
            return nil
        }
    }
}

public struct TranslationRequest: Equatable, Sendable {
    public let text: String
    public let pair: LanguagePair
    public let contextHint: String?

    public init(text: String, pair: LanguagePair = .zhToEn, contextHint: String? = nil) {
        self.text = text
        self.pair = pair
        self.contextHint = contextHint
    }
}

public struct TranslationResult: Equatable, Sendable {
    public let translatedText: String
    public let providerId: String
    public let piiRedacted: Bool

    public init(translatedText: String, providerId: String, piiRedacted: Bool) {
        self.translatedText = translatedText
        self.providerId = providerId
        self.piiRedacted = piiRedacted
    }
}

/// Hexagonal port for local or remote translation providers.
public protocol TranslationPort: Sendable {
    var providerId: String { get }
    var isLocal: Bool { get }
    func translate(_ request: TranslationRequest) async throws -> TranslationResult
}

/// Mandatory security gateway enforcing `HexagonalDag.lean` theorem
/// `remote_translation_requires_pii_redaction`:
/// raw unredacted PII can NEVER cross the boundary to any non-local `TranslationPort`.
public struct SafeRemoteTranslationGateway: Sendable {
    private let port: any TranslationPort
    private let redactor: PiiRedactor

    public init(port: any TranslationPort, redactor: PiiRedactor = .shared) {
        self.port = port
        self.redactor = redactor
    }

    public func translate(_ request: TranslationRequest) async throws -> TranslationResult {
        if port.isLocal {
            return try await port.translate(request)
        }

        // Transition: .raw -> .redacted
        let redactedText = redactor.redact(request.text)
        let redactedHint = request.contextHint.map { redactor.redact($0) }

        let outboundRequest = TranslationRequest(
            text: redactedText.masked,
            pair: request.pair,
            contextHint: redactedHint?.masked
        )

        // Transition: .redacted -> .dispatchedRemote(piiRedacted: true)
        let remoteResult = try await port.translate(outboundRequest)

        // Transition: .dispatchedRemote -> .restored
        let restoredText = redactor.restore(remoteResult.translatedText, tokens: redactedText.tokens)
        return TranslationResult(
            translatedText: restoredText,
            providerId: remoteResult.providerId,
            piiRedacted: true
        )
    }
}

// MARK: - TTS Port & Strict Accent Isolation

/// Pure locale-isolation rules mirroring Android `MixReadSpeechPolicy.kt`.
public enum SpeechLocaleIsolation {
    public static let defaultLocaleTag = "en-US"
    public static let supportedEnglishAccents: [String] = ["en-US", "en-GB"]

    /// Normalizes a BCP-47 tag (e.g. `en_GB` -> `en-gb`).
    public static func normalizeLocaleKey(_ locale: String) -> String {
        let cleaned = locale
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "_", with: "-")
            .lowercased()
        return cleaned.isEmpty ? "en-us" : cleaned
    }

    /// Strict isolation check: `en-GB` matches ONLY `en-gb` voices and NEVER silently falls back to `en-US`.
    public static func matchesStrictAccent(candidateLocale: String, requestedLocale: String) -> Bool {
        normalizeLocaleKey(candidateLocale) == normalizeLocaleKey(requestedLocale)
    }

    /// Night quiet-mode gate: automatic speech is muted when `quietMode` is active,
    /// while explicit user taps (`userInitiated == true`) always play.
    public static func shouldSuppressSpeech(quietMode: Bool, userInitiated: Bool) -> Bool {
        quietMode && !userInitiated
    }
}

/// Hexagonal port for local offline TTS (e.g. `AVSpeechSynthesizer`) or optional cloud TTS.
public protocol TtsPort: Sendable {
    var providerId: String { get }
    var isLocal: Bool { get }
    var supportedLocales: [String] { get }

    func speak(text: String, locale: String, rate: Float, userInitiated: Bool) async
    func stop() async
}

// MARK: - Content Extractor Port

/// Clean article document extracted from WeChat Official Account or generic web HTML.
public struct ExtractedDocument: Equatable, Hashable, Codable, Sendable {
    public let url: String
    public let title: String
    public let author: String
    public let siteName: String
    public let content: String
    public let isWeChatOfficial: Bool

    public init(
        url: String,
        title: String,
        author: String,
        siteName: String,
        content: String,
        isWeChatOfficial: Bool
    ) {
        self.url = url
        self.title = title
        self.author = author
        self.siteName = siteName
        self.content = content
        self.isWeChatOfficial = isWeChatOfficial
    }
}

/// Hexagonal port for extracting clean reading content from HTML pages.
public protocol ContentExtractorPort: Sendable {
    func canHandle(url: URL) -> Bool
    func extract(from html: String, url: URL) throws -> ExtractedDocument
}

// MARK: - Memory Scheduler Port

/// Hexagonal port for spaced-repetition scheduling (implemented by `Fsrs5MemorySchedulerAdapter`).
public protocol MemorySchedulerPort: Sendable {
    func retrievability(stabilityDays: Double, elapsedDays: Double) -> Double
    func review(
        current: FsrsCardState,
        rating: FsrsRating,
        nowMillis: Int64,
        isReinforcement: Bool
    ) -> FsrsCardState
    func deferAsTooEasy(current: FsrsCardState, nowMillis: Int64) -> FsrsCardState
    func dormancyDaysRemaining(state: FsrsCardState, nowMillis: Int64) -> Int
    func shouldWakeDormant(state: FsrsCardState, nowMillis: Int64) -> Bool
    func wakeIfDormancyExpired(state: FsrsCardState, nowMillis: Int64) -> FsrsCardState
}
