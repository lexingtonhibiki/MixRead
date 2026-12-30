import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// MARK: - Formal AI Gateway Safety Model (AiGatewaySafety.lean)

/// Routing target chosen by the MixRead AI gateway.
/// Mirrors `formal/MixReadSpec/MixReadSpec/AiGatewaySafety.lean`'s `AiRoute`.
public enum AiRoute: String, Equatable, Hashable, Codable, Sendable, CaseIterable {
    case offlineFastPath
    case cacheHit
    case localLoopbackLlm
    case remoteByokLlm
}

/// Outcome of an AI enrichment dispatch step.
/// Mirrors `AiGatewaySafety.lean`'s `AiOutcome`.
public enum AiOutcome: String, Equatable, Hashable, Codable, Sendable, CaseIterable {
    case enriched
    case offlineFallback

    /// Every AI outcome keeps the reading surface unblocked (`outcomeUnblocksReading`).
    public var unblocksReading: Bool { true }
}

/// Abstract dispatch request mirroring `AiGatewaySafety.lean`'s `AiRequest`.
public struct AiDispatchRequest: Equatable, Hashable, Sendable {
    public let piiRedacted: Bool
    public let isLocalEndpoint: Bool
    public let hasCacheHit: Bool
    public let aiEnabled: Bool

    public init(
        piiRedacted: Bool,
        isLocalEndpoint: Bool,
        hasCacheHit: Bool,
        aiEnabled: Bool
    ) {
        self.piiRedacted = piiRedacted
        self.isLocalEndpoint = isLocalEndpoint
        self.hasCacheHit = hasCacheHit
        self.aiEnabled = aiEnabled
    }

    /// Mandatory local PII redaction pass (`redactPii`).
    public func redacted() -> AiDispatchRequest {
        AiDispatchRequest(
            piiRedacted: true,
            isLocalEndpoint: isLocalEndpoint,
            hasCacheHit: hasCacheHit,
            aiEnabled: aiEnabled
        )
    }
}

/// Deterministic output of `MixReadAiGateway.dispatchAi(_:networkOk:)`.
public struct AiDispatchResult: Equatable, Hashable, Sendable {
    public let route: AiRoute
    public let outcome: AiOutcome
    public let effectiveRequest: AiDispatchRequest

    public init(
        route: AiRoute,
        outcome: AiOutcome,
        effectiveRequest: AiDispatchRequest
    ) {
        self.route = route
        self.outcome = outcome
        self.effectiveRequest = effectiveRequest
    }

    /// Liveness predicate certifying that an AI dispatch result never blocks reading.
    public var readingUnblocked: Bool {
        outcome.unblocksReading
    }
}

// MARK: - Provider Config, Lookup State & Injectable HTTP Transport

/// Supported optional AI enrichment providers (strictly opt-in; offline by default).
public enum AiProviderKind: String, CaseIterable, Identifiable, Codable, Sendable {
    case openAI = "openai"
    case deepSeek = "deepseek"
    case gemini = "gemini"
    case ollama = "ollama"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .openAI: return "OpenAI"
        case .deepSeek: return "DeepSeek"
        case .gemini: return "Gemini"
        case .ollama: return "本地 Ollama"
        }
    }

    public var defaultBaseURL: String {
        switch self {
        case .openAI: return "https://api.openai.com/v1"
        case .deepSeek: return "https://api.deepseek.com/v1"
        case .gemini: return "https://generativelanguage.googleapis.com/v1beta"
        case .ollama: return "http://127.0.0.1:11434/v1"
        }
    }

    public var defaultModel: String {
        switch self {
        case .openAI: return "gpt-4o-mini"
        case .deepSeek: return "deepseek-chat"
        case .gemini: return "gemini-2.0-flash"
        case .ollama: return "qwen2.5:7b"
        }
    }

    public var requiresApiKey: Bool {
        self != .ollama
    }
}

/// Optional BYOK / local-Ollama AI configuration.
///
/// Defaults are strictly off/empty so MixRead makes ZERO network requests out of the box.
public struct MixReadAiConfig: Equatable, Hashable, Codable, Sendable {
    public var enabled: Bool
    public var provider: AiProviderKind
    public var baseURL: String
    public var apiKey: String
    public var model: String
    public var timeoutSeconds: TimeInterval

    public init(
        enabled: Bool = false,
        provider: AiProviderKind = .openAI,
        baseURL: String = "",
        apiKey: String = "",
        model: String = "",
        timeoutSeconds: TimeInterval = 18.0
    ) {
        self.enabled = enabled
        self.provider = provider
        self.baseURL = baseURL
        self.apiKey = apiKey
        self.model = model
        self.timeoutSeconds = max(3.0, min(60.0, timeoutSeconds))
    }

    /// Fully disabled default config (zero network calls).
    public static let disabled = MixReadAiConfig()

    public var effectiveBaseURL: String {
        let trimmed = baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? provider.defaultBaseURL : trimmed
    }

    public var effectiveModel: String {
        let trimmed = model.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? provider.defaultModel : trimmed
    }

    /// Returns `true` iff AI enrichment is enabled and ready to route safely.
    public var isConfigured: Bool {
        guard enabled else { return false }
        if provider == .ollama {
            return MixReadAiGateway.isLoopbackURL(effectiveBaseURL)
        }
        return !apiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

/// Contextual word explanation produced by `MixReadAiGateway`.
public struct AiWordExplain: Equatable, Hashable, Codable, Sendable {
    public let contextMeaning: String
    public let nuance: String
    public let etymology: String
    public let fromCache: Bool
    public let redactedCount: Int
    public let route: AiRoute

    public init(
        contextMeaning: String,
        nuance: String = "",
        etymology: String = "",
        fromCache: Bool = false,
        redactedCount: Int = 0,
        route: AiRoute = .offlineFastPath
    ) {
        self.contextMeaning = contextMeaning
        self.nuance = nuance
        self.etymology = etymology
        self.fromCache = fromCache
        self.redactedCount = max(0, redactedCount)
        self.route = route
    }
}

/// Inline lookup card AI state stored inside `ReaderOverlayState.wordLookup`.
public enum AiLookupState: Equatable, Hashable, Sendable {
    case idle
    case loading
    case ready(AiWordExplain)
    case offlineFallback(String)
}

/// Lightweight HTTP request passed to `AiHttpTransport`.
public struct AiHttpRequest: Equatable, Sendable {
    public let url: URL
    public let method: String
    public let headers: [String: String]
    public let body: Data?
    public let timeoutSeconds: TimeInterval

    public init(
        url: URL,
        method: String = "POST",
        headers: [String: String] = [:],
        body: Data? = nil,
        timeoutSeconds: TimeInterval = 18.0
    ) {
        self.url = url
        self.method = method
        self.headers = headers
        self.body = body
        self.timeoutSeconds = timeoutSeconds
    }

    public var bodyUTF8: String? {
        body.flatMap { String(data: $0, encoding: .utf8) }
    }
}

/// Lightweight HTTP response returned by `AiHttpTransport`.
public struct AiHttpResponse: Equatable, Sendable {
    public let statusCode: Int
    public let body: Data

    public init(statusCode: Int, body: Data) {
        self.statusCode = statusCode
        self.body = body
    }

    public init(statusCode: Int, bodyString: String) {
        self.statusCode = statusCode
        self.body = Data(bodyString.utf8)
    }

    public var bodyUTF8: String {
        String(decoding: body, as: UTF8.self)
    }
}

/// Injectable async HTTP transport protocol enabling deterministic offline unit tests.
public protocol AiHttpTransport: Sendable {
    func execute(_ request: AiHttpRequest) async throws -> AiHttpResponse
}

/// Default `URLSession`-backed `AiHttpTransport` (zero third-party dependencies).
public struct URLSessionAiHttpTransport: AiHttpTransport {
    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public func execute(_ request: AiHttpRequest) async throws -> AiHttpResponse {
        var urlRequest = URLRequest(
            url: request.url,
            cachePolicy: .reloadIgnoringLocalCacheData,
            timeoutInterval: request.timeoutSeconds
        )
        urlRequest.httpMethod = request.method
        for (header, value) in request.headers {
            urlRequest.setValue(value, forHTTPHeaderField: header)
        }
        urlRequest.httpBody = request.body

        let data: Data
        let response: URLResponse
        #if canImport(FoundationNetworking)
        (data, response) = try await withCheckedThrowingContinuation { continuation in
            let task = session.dataTask(with: urlRequest) { taskData, taskResponse, taskError in
                if let taskError {
                    continuation.resume(throwing: taskError)
                } else if let taskData, let taskResponse {
                    continuation.resume(returning: (taskData, taskResponse))
                } else {
                    continuation.resume(throwing: URLError(.badServerResponse))
                }
            }
            task.resume()
        }
        #else
        (data, response) = try await session.data(for: urlRequest)
        #endif
        let statusCode = (response as? HTTPURLResponse)?.statusCode ?? 0
        return AiHttpResponse(statusCode: statusCode, body: data)
    }
}

// MARK: - Bounded LRU Cache (AiGatewaySafety.lean: bounded_lru_cache_invariant)

/// Pure bounded LRU cache maintaining `count <= maxEntries` after every operation.
/// Mirrors `lruInsert` and `bounded_lru_cache_invariant` in `AiGatewaySafety.lean`.
public struct BoundedLruCache<Key: Hashable & Sendable, Value: Sendable>: Sendable {
    public let maxEntries: Int

    /// Keys ordered most-recently-used first (index `0` is MRU).
    private var order: [Key] = []
    private var storage: [Key: Value] = [:]

    public init(maxEntries: Int = MixReadAiGateway.maxCacheEntries) {
        self.maxEntries = max(0, maxEntries)
    }

    public var count: Int {
        order.count
    }

    public var isEmpty: Bool {
        order.isEmpty
    }

    public var keysMostRecentFirst: [Key] {
        order
    }

    /// Reads and promotes `key` to the most-recently-used head when present.
    public mutating func get(_ key: Key) -> Value? {
        guard let value = storage[key] else { return nil }
        promoteKey(key)
        return value
    }

    /// Inserts or updates `key` at the most-recently-used head, strictly enforcing `count <= maxEntries`.
    public mutating func insert(_ key: Key, value: Value) {
        guard maxEntries > 0 else {
            order.removeAll(keepingCapacity: false)
            storage.removeAll(keepingCapacity: false)
            return
        }

        storage[key] = value
        order.removeAll { $0 == key }
        order.insert(key, at: 0)

        if order.count > maxEntries {
            let evicted = order[maxEntries...]
            for oldKey in evicted {
                storage.removeValue(forKey: oldKey)
            }
            order = Array(order.prefix(maxEntries))
        }
    }

    public mutating func clear() {
        order.removeAll(keepingCapacity: false)
        storage.removeAll(keepingCapacity: false)
    }

    private mutating func promoteKey(_ key: Key) {
        if order.first == key { return }
        order.removeAll { $0 == key }
        order.insert(key, at: 0)
    }
}

// MARK: - MixReadAiGateway

/// Offline-first, privacy-hardened AI contextual explanation gateway.
///
/// Mirrors `formal/MixReadSpec/MixReadSpec/AiGatewaySafety.lean`:
/// 1. `remote_ai_dispatch_always_redacts_pii`: every non-loopback request passes through
///    local `PiiRedactor` before leaving the device, then restores placeholders locally.
/// 2. `ai_failure_never_blocks_reading`: disabled config, invalid URL, HTTP errors, and
///    transport failures degrade cleanly to `.offlineFallback(...)` without ever throwing.
/// 3. `bounded_lru_cache_invariant`: bounded in-memory LRU cache (`maxEntries = 128`).
public actor MixReadAiGateway {
    public static let maxCacheEntries: Int = 128
    public static let shared = MixReadAiGateway()

    private static let allowedLoopbackHosts: Set<String> = [
        "localhost",
        "127.0.0.1",
        "::1",
        "[::1]",
    ]

    private static let systemPrompt: String = """
    You are a concise bilingual reading assistant for MixRead.
    Explain the English word in the provided Chinese/bilingual sentence context.
    Return ONLY strict JSON with three short Simplified Chinese string fields:
    {"contextMeaning":"...","nuance":"...","etymology":"..."}
    Preserve any [[MIXREAD_PII_...]] placeholder tokens verbatim if they appear.
    """

    private let defaultTransport: any AiHttpTransport
    private let redactor: PiiRedactor
    private var cache: BoundedLruCache<String, AiWordExplain>

    public init(
        maxCacheEntries: Int = MixReadAiGateway.maxCacheEntries,
        transport: any AiHttpTransport = URLSessionAiHttpTransport(),
        redactor: PiiRedactor = .shared
    ) {
        self.defaultTransport = transport
        self.redactor = redactor
        self.cache = BoundedLruCache(maxEntries: maxCacheEntries)
    }

    // MARK: - Pure Formal Helpers (AiGatewaySafety.lean)

    /// Deterministic routing decision mirroring `AiGatewaySafety.lean`'s `dispatchAi` 1:1.
    public nonisolated static func dispatchAi(
        _ request: AiDispatchRequest,
        networkOk: Bool
    ) -> AiDispatchResult {
        if !request.aiEnabled {
            return AiDispatchResult(
                route: .offlineFastPath,
                outcome: .offlineFallback,
                effectiveRequest: request
            )
        }
        if request.hasCacheHit {
            return AiDispatchResult(
                route: .cacheHit,
                outcome: .enriched,
                effectiveRequest: request
            )
        }
        if request.isLocalEndpoint {
            return AiDispatchResult(
                route: .localLoopbackLlm,
                outcome: networkOk ? .enriched : .offlineFallback,
                effectiveRequest: request
            )
        }
        let safeRequest = request.redacted()
        return AiDispatchResult(
            route: .remoteByokLlm,
            outcome: networkOk ? .enriched : .offlineFallback,
            effectiveRequest: safeRequest
        )
    }

    /// Pure bounded LRU list insert mirroring `AiGatewaySafety.lean`'s `lruInsert` 1:1.
    public nonisolated static func lruInsert<T: Equatable>(
        maxEntries: Int,
        cache: [T],
        element: T
    ) -> [T] {
        guard maxEntries > 0 else { return [] }
        let deduped = [element] + cache.filter { $0 != element }
        return Array(deduped.prefix(maxEntries))
    }

    /// Strictly checks whether `urlString` targets an HTTP/HTTPS local loopback endpoint
    /// (`localhost`, `127.0.0.1`, `::1`, or `[::1]`).
    public nonisolated static func isLoopbackURL(_ urlString: String) -> Bool {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let components = URLComponents(string: trimmed),
              let scheme = components.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let rawHost = components.host?.lowercased(),
              !rawHost.isEmpty else {
            return false
        }
        return allowedLoopbackHosts.contains(rawHost)
    }

    /// Returns `true` iff `config` is enabled and has valid local loopback or remote credentials.
    public nonisolated static func isConfigured(_ config: MixReadAiConfig) -> Bool {
        config.isConfigured
    }

    // MARK: - Cache Introspection

    public func cacheCount() -> Int {
        cache.count
    }

    public func clearCache() {
        cache.clear()
    }

    // MARK: - Contextual Word Explanation (Total Offline Fallback)

    /// Fetches or returns a cached contextual explanation for `word` in `sentence`.
    ///
    /// Guarantees:
    /// - Never makes network requests when `config.enabled == false` or credentials/loopback are invalid.
    /// - Never leaks raw PII to any non-loopback endpoint (`PiiRedactor` runs before HTTP build).
    /// - Never throws: all failures degrade cleanly to `.offlineFallback(reason)`.
    public func explainWordInContext(
        word: String,
        source: String,
        sentence: String,
        config: MixReadAiConfig,
        transport overrideTransport: (any AiHttpTransport)? = nil
    ) async -> AiLookupState {
        let cleanWord = word.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanWord.isEmpty else {
            return .offlineFallback("当前词条为空，已使用本地释义。")
        }

        // 1. Offline fast path (AI disabled or misconfigured — zero network calls).
        guard config.enabled else {
            return .offlineFallback("AI 语境精讲默认关闭，当前保持完全离线。")
        }

        let baseURLString = config.effectiveBaseURL
        let isLocal = Self.isLoopbackURL(baseURLString)

        if config.provider == .ollama && !isLocal {
            return .offlineFallback("本地 Ollama 仅允许回环地址（127.0.0.1 / localhost / ::1）。")
        }

        let trimmedKey = config.apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        if config.provider.requiresApiKey && trimmedKey.isEmpty {
            return .offlineFallback("请先在 MixRead 设置中填写 API Key，或改用本地 Ollama。")
        }

        let clippedSentence = clipSentence(sentence, maxChars: 240)
        let model = config.effectiveModel
        let cacheKey = makeCacheKey(
            provider: config.provider,
            model: model,
            word: cleanWord,
            source: source,
            sentence: clippedSentence
        )

        // 2. Bounded LRU cache hit (works completely offline without network).
        if let cached = cache.get(cacheKey) {
            let hit = AiWordExplain(
                contextMeaning: cached.contextMeaning,
                nuance: cached.nuance,
                etymology: cached.etymology,
                fromCache: true,
                redactedCount: cached.redactedCount,
                route: .cacheHit
            )
            return .ready(hit)
        }

        // 3. Formal dispatch decision (`AiGatewaySafety.lean`: `dispatchAi`).
        let plan = Self.dispatchAi(
            AiDispatchRequest(
                piiRedacted: false,
                isLocalEndpoint: isLocal,
                hasCacheHit: false,
                aiEnabled: config.enabled
            ),
            networkOk: true
        )

        let rawUserPrompt = buildUserPrompt(
            word: cleanWord,
            source: source,
            sentence: clippedSentence
        )

        // Mandatory local PII redaction BEFORE any remote BYOK dispatch (`remote_ai_dispatch_always_redacts_pii`).
        let outboundPrompt: String
        let restoreTokens: [String: String]
        let redactedCount: Int
        if plan.route == .remoteByokLlm {
            precondition(plan.effectiveRequest.piiRedacted)
            let redacted = redactor.redact(rawUserPrompt)
            outboundPrompt = redacted.masked
            restoreTokens = redacted.tokens
            redactedCount = redacted.tokens.count
        } else {
            outboundPrompt = rawUserPrompt
            restoreTokens = [:]
            redactedCount = 0
        }

        // 4. Construct provider-specific HTTP request.
        guard let httpRequest = buildHttpRequest(
            config: config,
            baseURLString: baseURLString,
            model: model,
            apiKey: trimmedKey,
            userPrompt: outboundPrompt
        ) else {
            return .offlineFallback("AI 接口地址格式无效，已回退离线词典释义。")
        }

        // 5. Execute transport with total offline fallback (`ai_failure_never_blocks_reading`).
        let activeTransport = overrideTransport ?? defaultTransport
        let response: AiHttpResponse
        do {
            response = try await activeTransport.execute(httpRequest)
        } catch {
            return .offlineFallback("网络暂不可用，已回退本地离线释义。")
        }

        guard (200...299).contains(response.statusCode) else {
            return .offlineFallback("AI 服务返回 HTTP \(response.statusCode)，已回退本地释义。")
        }

        guard let assistantText = extractAssistantText(
            provider: config.provider,
            responseData: response.body
        ), !assistantText.isEmpty else {
            return .offlineFallback("AI 返回内容为空，已回退本地释义。")
        }

        let parsed = parseExplainPayload(
            assistantText: assistantText,
            restoreTokens: restoreTokens,
            redactedCount: redactedCount,
            route: plan.route
        )

        // 6. Store in bounded LRU cache (`count <= maxCacheEntries`).
        cache.insert(cacheKey, value: parsed)
        return .ready(parsed)
    }

    // MARK: - Private Helpers

    private func makeCacheKey(
        provider: AiProviderKind,
        model: String,
        word: String,
        source: String,
        sentence: String
    ) -> String {
        "\(provider.rawValue)|\(model)|\(word.lowercased())|\(source)|\(sentence)"
    }

    private func clipSentence(_ sentence: String, maxChars: Int) -> String {
        let collapsed = sentence
            .replacingOccurrences(of: "\r\n", with: " ")
            .replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard collapsed.count > maxChars else { return collapsed }
        return String(collapsed.prefix(maxChars))
    }

    private func buildUserPrompt(word: String, source: String, sentence: String) -> String {
        var lines: [String] = [
            "Word: \(word)",
        ]
        let trimmedSource = source.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedSource.isEmpty {
            lines.append("Original Chinese: \(trimmedSource)")
        }
        if !sentence.isEmpty {
            lines.append("Sentence: \(sentence)")
        }
        return lines.joined(separator: "\n")
    }

    private func buildHttpRequest(
        config: MixReadAiConfig,
        baseURLString: String,
        model: String,
        apiKey: String,
        userPrompt: String
    ) -> AiHttpRequest? {
        let normalizedBase = trimTrailingSlashes(baseURLString)
        guard let baseURL = URL(string: normalizedBase),
              let scheme = baseURL.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = baseURL.host, !host.isEmpty else {
            return nil
        }

        switch config.provider {
        case .openAI, .deepSeek, .ollama:
            let endpointString = normalizedBase.hasSuffix("/chat/completions")
                ? normalizedBase
                : "\(normalizedBase)/chat/completions"
            guard let endpointURL = URL(string: endpointString) else { return nil }

            let payload: [String: Any] = [
                "model": model,
                "temperature": 0.2,
                "messages": [
                    ["role": "system", "content": Self.systemPrompt],
                    ["role": "user", "content": userPrompt],
                ],
            ]
            guard let bodyData = try? JSONSerialization.data(withJSONObject: payload, options: []) else {
                return nil
            }
            var headers: [String: String] = [
                "Content-Type": "application/json",
            ]
            if !apiKey.isEmpty {
                headers["Authorization"] = "Bearer \(apiKey)"
            }
            return AiHttpRequest(
                url: endpointURL,
                method: "POST",
                headers: headers,
                body: bodyData,
                timeoutSeconds: config.timeoutSeconds
            )

        case .gemini:
            let encodedModel = model.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? model
            let endpointString = normalizedBase.hasSuffix(":generateContent")
                ? normalizedBase
                : "\(normalizedBase)/models/\(encodedModel):generateContent"
            guard let endpointURL = URL(string: endpointString) else { return nil }

            let systemInstruction: [String: Any] = [
                "parts": [
                    ["text": Self.systemPrompt],
                ],
            ]
            let userContent: [String: Any] = [
                "role": "user",
                "parts": [
                    ["text": userPrompt],
                ],
            ]
            let generationConfig: [String: Any] = [
                "temperature": 0.2,
            ]
            let payload: [String: Any] = [
                "system_instruction": systemInstruction,
                "contents": [userContent],
                "generationConfig": generationConfig,
            ]
            guard let bodyData = try? JSONSerialization.data(withJSONObject: payload, options: []) else {
                return nil
            }
            var headers: [String: String] = [
                "Content-Type": "application/json",
            ]
            if !apiKey.isEmpty {
                headers["x-goog-api-key"] = apiKey
            }
            return AiHttpRequest(
                url: endpointURL,
                method: "POST",
                headers: headers,
                body: bodyData,
                timeoutSeconds: config.timeoutSeconds
            )
        }
    }

    private func trimTrailingSlashes(_ value: String) -> String {
        var result = value.trimmingCharacters(in: .whitespacesAndNewlines)
        while result.hasSuffix("/") {
            result.removeLast()
        }
        return result
    }

    private func extractAssistantText(provider: AiProviderKind, responseData: Data) -> String? {
        guard let root = (try? JSONSerialization.jsonObject(with: responseData, options: [])) as? [String: Any] else {
            return nil
        }

        switch provider {
        case .openAI, .deepSeek, .ollama:
            guard let choices = root["choices"] as? [[String: Any]],
                  let first = choices.first,
                  let message = first["message"] as? [String: Any] else {
                return nil
            }
            if let text = message["content"] as? String {
                return text.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            if let parts = message["content"] as? [[String: Any]] {
                let joined = parts.compactMap { $0["text"] as? String }.joined(separator: "\n")
                return joined.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            return nil

        case .gemini:
            guard let candidates = root["candidates"] as? [[String: Any]],
                  let first = candidates.first,
                  let content = first["content"] as? [String: Any],
                  let parts = content["parts"] as? [[String: Any]] else {
                return nil
            }
            let joined = parts.compactMap { $0["text"] as? String }.joined(separator: "\n")
            return joined.trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    private func parseExplainPayload(
        assistantText: String,
        restoreTokens: [String: String],
        redactedCount: Int,
        route: AiRoute
    ) -> AiWordExplain {
        let unwrapped = unwrapJsonObject(from: assistantText)
        if let jsonData = unwrapped.data(using: .utf8),
           let dict = (try? JSONSerialization.jsonObject(with: jsonData, options: [])) as? [String: Any] {
            let rawMeaning = (dict["contextMeaning"] as? String)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let rawNuance = (dict["nuance"] as? String)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let rawEtymology = (dict["etymology"] as? String)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""

            if !rawMeaning.isEmpty {
                return AiWordExplain(
                    contextMeaning: redactor.restore(rawMeaning, tokens: restoreTokens),
                    nuance: redactor.restore(rawNuance, tokens: restoreTokens),
                    etymology: redactor.restore(rawEtymology, tokens: restoreTokens),
                    fromCache: false,
                    redactedCount: redactedCount,
                    route: route
                )
            }
        }

        // Graceful plain-text fallback when model ignores JSON formatting.
        let fallbackMeaning = redactor.restore(
            assistantText.trimmingCharacters(in: .whitespacesAndNewlines),
            tokens: restoreTokens
        )
        return AiWordExplain(
            contextMeaning: fallbackMeaning,
            nuance: "",
            etymology: "",
            fromCache: false,
            redactedCount: redactedCount,
            route: route
        )
    }

    private func unwrapJsonObject(from raw: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("```") {
            if let newlineIdx = text.firstIndex(of: "\n") {
                text = String(text[text.index(after: newlineIdx)...])
            }
            if let closingRange = text.range(of: "```", options: .backwards) {
                text = String(text[..<closingRange.lowerBound])
            }
            text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if let openBrace = text.firstIndex(of: "{"),
           let closeBrace = text.lastIndex(of: "}"),
           openBrace < closeBrace {
            return String(text[openBrace...closeBrace])
        }
        return text
    }
}
