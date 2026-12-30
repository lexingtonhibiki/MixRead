import Foundation
#if canImport(FoundationXML)
import FoundationXML
#endif
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

// MARK: - URL Scheme Safety (FeedSubscriptionSafety.lean)

/// URL scheme classification matching `formal/MixReadSpec/MixReadSpec/FeedSubscriptionSafety.lean`.
public enum SubscriptionUrlScheme: String, Equatable, Hashable, Codable, Sendable {
    case http
    case https
    case unsafeScheme
}

/// Supported syndication feed formats parsed purely with `Foundation` (zero third-party XML/HTML parsers).
public enum FeedFormat: String, Equatable, Hashable, Codable, Sendable {
    case rss2 = "rss2"
    case atom1 = "atom1"
    case jsonFeed = "json_feed"

    public var displayName: String {
        switch self {
        case .rss2: return "RSS 2.0"
        case .atom1: return "Atom 1.0"
        case .jsonFeed: return "JSON Feed"
        }
    }
}

/// Upstream feed candidate discovered from HTML `<link rel="alternate">` tags.
public struct DiscoveredFeedLink: Identifiable, Equatable, Hashable, Codable, Sendable {
    public var id: String { url }
    public let url: String
    public let title: String
    public let mimeType: String
    public let format: FeedFormat

    public init(url: String, title: String, mimeType: String, format: FeedFormat) {
        self.url = url
        self.title = title
        self.mimeType = mimeType
        self.format = format
    }
}

/// Honest boundary guidance when a reader pastes a WeChat Official Account (`mp.weixin.qq.com`) URL.
public struct WeChatBridgeHint: Equatable, Hashable, Codable, Sendable {
    public let detectedUrl: String
    public let headline: String
    public let explanation: String
    public let alternatives: [String]

    public init(
        detectedUrl: String,
        headline: String,
        explanation: String,
        alternatives: [String]
    ) {
        self.detectedUrl = detectedUrl
        self.headline = headline
        self.explanation = explanation
        self.alternatives = alternatives
    }

    public static func hint(for url: String) -> WeChatBridgeHint? {
        guard FeedSubscriptionEngine.isWeChatOfficialUrl(url) else { return nil }
        return WeChatBridgeHint(
            detectedUrl: url.trimmingCharacters(in: .whitespacesAndNewlines),
            headline: "微信公众号暂未开放公开 RSS 源",
            explanation: "MixRead 坚持零隐藏 WebView、零抓包劫持的诚实边界，不会模拟登录抓取公众号历史列表。",
            alternatives: [
                "将单篇公众号文章直接加入「常读文档」或书架，纯本地离线提取正文阅读。",
                "若你已自建 WeWe-RSS 或 RSSHub 桥接服务，可直接粘贴其生成的 Atom/RSS 订阅链接到「上游订阅」。",
            ]
        )
    }
}

/// Subscribed upstream feed metadata stored locally.
public struct FeedSubscription: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let feedUrl: String
    public let siteUrl: String
    public let title: String
    public let format: FeedFormat
    public var lastFetchedAtMillis: Int64

    public init(
        id: String? = nil,
        feedUrl: String,
        siteUrl: String = "",
        title: String,
        format: FeedFormat,
        lastFetchedAtMillis: Int64 = 0
    ) {
        let canonical = FeedSubscriptionEngine.canonicalizeItemUrl(feedUrl)
        self.id = id ?? canonical
        self.feedUrl = feedUrl
        self.siteUrl = siteUrl
        self.title = title
        self.format = format
        self.lastFetchedAtMillis = lastFetchedAtMillis
    }
}

/// Individual syndication entry merged across feed refreshes.
public struct FeedArticleItem: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let feedId: String
    public let title: String
    public let url: String
    public let author: String
    public let summary: String
    public let contentText: String
    public let publishedAtMillis: Int64
    public var isRead: Bool

    public init(
        id: String,
        feedId: String,
        title: String,
        url: String,
        author: String = "",
        summary: String = "",
        contentText: String = "",
        publishedAtMillis: Int64 = 0,
        isRead: Bool = false
    ) {
        self.id = id
        self.feedId = feedId
        self.title = title
        self.url = url
        self.author = author
        self.summary = summary
        self.contentText = contentText
        self.publishedAtMillis = publishedAtMillis
        self.isRead = isRead
    }
}

/// Result of parsing a single RSS 2.0, Atom 1.0, or JSON Feed payload.
public struct ParsedFeed: Equatable, Hashable, Codable, Sendable {
    public let feedUrl: String
    public let siteUrl: String
    public let title: String
    public let format: FeedFormat
    public let items: [FeedArticleItem]

    public init(
        feedUrl: String,
        siteUrl: String,
        title: String,
        format: FeedFormat,
        items: [FeedArticleItem]
    ) {
        self.feedUrl = feedUrl
        self.siteUrl = siteUrl
        self.title = title
        self.format = format
        self.items = items
    }
}

/// Metadata-only pinned article/document for the「常读文档」pinboard tab.
public struct PinnedDocument: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let title: String
    public let url: String
    public let originName: String
    public let isWeChatOfficial: Bool
    public let pinnedAtMillis: Int64

    public init(
        id: String? = nil,
        title: String,
        url: String,
        originName: String = "",
        isWeChatOfficial: Bool = false,
        pinnedAtMillis: Int64 = 0
    ) {
        let canonical = FeedSubscriptionEngine.canonicalizeItemUrl(url)
        self.id = id ?? canonical
        self.title = title
        self.url = url
        self.originName = originName
        self.isWeChatOfficial = isWeChatOfficial
        self.pinnedAtMillis = pinnedAtMillis
    }
}

/// Errors thrown while validating or parsing feed payloads.
public enum FeedParseError: Error, Equatable, LocalizedError, Sendable {
    case unsafeFeedUrl(String)
    case emptyPayload
    case unsupportedFormat
    case malformedXml(String)
    case malformedJson(String)

    public var errorDescription: String? {
        switch self {
        case .unsafeFeedUrl(let url):
            return "仅允许订阅 http/https 安全链接（已拦截：\(url)）。"
        case .emptyPayload:
            return "订阅源返回内容为空。"
        case .unsupportedFormat:
            return "未识别为 RSS 2.0、Atom 1.0 或 JSON Feed 格式。"
        case .malformedXml(let detail):
            return "XML 订阅源解析失败：\(detail)"
        case .malformedJson(let detail):
            return "JSON Feed 解析失败：\(detail)"
        }
    }
}

// MARK: - Bounded LRU Article Body Cache (FeedSubscriptionSafety.lean: maxCap = 15)

/// Bounded LRU article-body cache enforcing `FeedSubscriptionSafety.lean` 1:1:
/// - `bounded_body_cache_invariant`: `count <= maxCap` after every insertion.
/// - `bounded_body_cache_contains_latest`: when `maxCap > 0`, the most recently inserted key
///   is guaranteed to remain at `keys.first`.
public struct BoundedBodyCacheOrder: Equatable, Hashable, Codable, Sendable {
    public static let defaultMaxCap: Int = 15

    public let maxCap: Int
    /// Keys ordered most-recently-used first (index `0` is MRU).
    public private(set) var keys: [String]
    public private(set) var bodies: [String: String]

    public init(maxCap: Int = BoundedBodyCacheOrder.defaultMaxCap) {
        self.maxCap = max(0, maxCap)
        self.keys = []
        self.bodies = [:]
    }

    public var count: Int { keys.count }
    public var isEmpty: Bool { keys.isEmpty }

    /// Pure functional `cachePut` mirroring `FeedSubscriptionSafety.lean`'s `cachePut` 1:1.
    public static func cachePut(maxCap: Int, cache: [String], key: String) -> [String] {
        guard maxCap > 0 else { return [] }
        let promoted = [key] + cache.filter { $0 != key }
        return Array(promoted.prefix(maxCap))
    }

    /// Inserts or refreshes `key` at the MRU head and strictly evicts oldest entries past `maxCap`.
    public mutating func put(key: String, body: String) {
        guard maxCap > 0 else {
            keys.removeAll(keepingCapacity: false)
            bodies.removeAll(keepingCapacity: false)
            return
        }
        let nextKeys = Self.cachePut(maxCap: maxCap, cache: keys, key: key)
        let retainedSet = Set(nextKeys)
        for existingKey in keys where !retainedSet.contains(existingKey) {
            bodies.removeValue(forKey: existingKey)
        }
        keys = nextKeys
        bodies[key] = body
    }

    /// Reads cached body for `key` and promotes `key` to MRU head when present.
    public mutating func get(key: String) -> String? {
        guard let body = bodies[key] else { return nil }
        keys = Self.cachePut(maxCap: maxCap, cache: keys, key: key)
        return body
    }

    /// Non-mutating lookup of cached body for `key`.
    public func peek(key: String) -> String? {
        bodies[key]
    }

    public func contains(key: String) -> Bool {
        bodies[key] != nil
    }

    public mutating func remove(key: String) {
        keys.removeAll { $0 == key }
        bodies.removeValue(forKey: key)
    }

    public mutating func clear() {
        keys.removeAll(keepingCapacity: false)
        bodies.removeAll(keepingCapacity: false)
    }
}

// MARK: - FeedSubscriptionEngine

/// Pure `Foundation` RSS 2.0, Atom 1.0, and JSON Feed 1.0/1.1 subscription engine
/// aligned 1:1 with `formal/MixReadSpec/MixReadSpec/FeedSubscriptionSafety.lean`.
public enum FeedSubscriptionEngine {
    private static let trackingQueryParams: Set<String> = [
        "fbclid", "gclid", "yclid", "mc_cid", "mc_eid", "igshid",
        "spm", "from", "isappinstalled", "chksm", "scene", "mpshare",
        "srcid", "sharer_shareinfo", "sharer_shareinfo_first",
        "ref", "ref_src", "source", "ved", "ei", "si", "feature",
    ]

    private static let feedMimeMap: [String: FeedFormat] = [
        "application/rss+xml": .rss2,
        "text/rss+xml": .rss2,
        "application/rdf+xml": .rss2,
        "application/atom+xml": .atom1,
        "text/atom+xml": .atom1,
        "application/feed+json": .jsonFeed,
        "application/json": .jsonFeed,
    ]

    // MARK: - URL Safety, Canonicalization & WeChat Boundary

    /// Classifies a URL string into `.http`, `.https`, or `.unsafeScheme`
    /// (`safe_feed_url_requires_http`).
    public static func classifyUrlScheme(_ rawUrl: String) -> SubscriptionUrlScheme {
        let trimmed = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              !trimmed.contains(where: { $0.isWhitespace || $0.isNewline }),
              let components = URLComponents(string: trimmed),
              let scheme = components.scheme?.lowercased(),
              let host = components.host?.trimmingCharacters(in: .whitespacesAndNewlines),
              !host.isEmpty else {
            return .unsafeScheme
        }
        switch scheme {
        case "http": return .http
        case "https": return .https
        default: return .unsafeScheme
        }
    }

    /// Strict allowlist accepting ONLY `http` and `https` URLs with a non-blank host.
    public static func isSafeFeedUrl(_ rawUrl: String) -> Bool {
        classifyUrlScheme(rawUrl) != .unsafeScheme
    }

    /// Honest boundary detector for WeChat Official Account (`mp.weixin.qq.com`) URLs.
    public static func isWeChatOfficialUrl(_ rawUrl: String) -> Bool {
        guard isSafeFeedUrl(rawUrl),
              let host = URLComponents(string: rawUrl.trimmingCharacters(in: .whitespacesAndNewlines))?
                  .host?
                  .lowercased() else {
            return false
        }
        return host == "mp.weixin.qq.com" || host.hasSuffix(".mp.weixin.qq.com")
    }

    /// Canonicalizes an item/feed URL by stripping fragments, default ports, trailing non-root
    /// slashes, and tracking query parameters (`utm_*`, `fbclid`, `spm`, etc.), then sorting
    /// remaining query parameters deterministically.
    public static func canonicalizeItemUrl(_ rawUrl: String) -> String {
        let trimmed = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              var components = URLComponents(string: trimmed),
              let rawScheme = components.scheme?.lowercased(),
              rawScheme == "http" || rawScheme == "https",
              let rawHost = components.host?.lowercased(),
              !rawHost.isEmpty else {
            return trimmed
        }

        components.scheme = rawScheme
        components.host = rawHost
        components.fragment = nil

        if (rawScheme == "http" && components.port == 80)
            || (rawScheme == "https" && components.port == 443) {
            components.port = nil
        }

        if components.path.count > 1 && components.path.hasSuffix("/") {
            var path = components.path
            while path.count > 1 && path.hasSuffix("/") {
                path.removeLast()
            }
            components.path = path
        }

        if let queryItems = components.queryItems {
            let filtered = queryItems.filter { item in
                let lower = item.name.lowercased()
                if lower.hasPrefix("utm_") { return false }
                return !trackingQueryParams.contains(lower)
            }
            if filtered.isEmpty {
                components.queryItems = nil
            } else {
                components.queryItems = filtered.sorted { lhs, rhs in
                    if lhs.name != rhs.name { return lhs.name < rhs.name }
                    return (lhs.value ?? "") < (rhs.value ?? "")
                }
            }
        }

        return components.string ?? trimmed
    }

    // MARK: - Upstream <link rel="alternate"> Auto-Discovery

    /// Discovers safe (`http`/`https`) upstream RSS/Atom/JSON Feed links from HTML
    /// `<link rel="alternate">` tags, resolving relative `href`s against `pageUrl`.
    ///
    /// Guarantees `FeedSubscriptionSafety.lean`'s `discover_returns_safe_feed_only`:
    /// every returned `DiscoveredFeedLink.url` satisfies `isSafeFeedUrl(link.url) == true`.
    public static func discoverUpstreamFeeds(pageUrl: String, html: String) -> [DiscoveredFeedLink] {
        guard !html.isEmpty else { return [] }
        let trimmedPageUrl = pageUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let baseURL = URL(string: trimmedPageUrl)

        guard let linkRegex = try? NSRegularExpression(
            pattern: #"<link\b([^>]*)>"#,
            options: [.caseInsensitive]
        ),
        let attrRegex = try? NSRegularExpression(
            pattern: #"([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))"#,
            options: []
        ) else {
            return []
        }

        let nsHTML = html as NSString
        let matches = linkRegex.matches(
            in: html,
            options: [],
            range: NSRange(location: 0, length: nsHTML.length)
        )

        var discovered: [DiscoveredFeedLink] = []
        var seenCanonical: Set<String> = []

        for match in matches where match.numberOfRanges >= 2 {
            let attrSegment = nsHTML.substring(with: match.range(at: 1))
            let nsAttrs = attrSegment as NSString
            let attrMatches = attrRegex.matches(
                in: attrSegment,
                options: [],
                range: NSRange(location: 0, length: nsAttrs.length)
            )

            var attrs: [String: String] = [:]
            for attrMatch in attrMatches where attrMatch.numberOfRanges >= 5 {
                let key = nsAttrs.substring(with: attrMatch.range(at: 1)).lowercased()
                let value: String
                if attrMatch.range(at: 2).location != NSNotFound {
                    value = nsAttrs.substring(with: attrMatch.range(at: 2))
                } else if attrMatch.range(at: 3).location != NSNotFound {
                    value = nsAttrs.substring(with: attrMatch.range(at: 3))
                } else if attrMatch.range(at: 4).location != NSNotFound {
                    value = nsAttrs.substring(with: attrMatch.range(at: 4))
                } else {
                    continue
                }
                attrs[key] = decodeEntities(value).trimmingCharacters(in: .whitespacesAndNewlines)
            }

            guard let rel = attrs["rel"] else { continue }
            let relTokens = rel.lowercased().split(whereSeparator: { $0.isWhitespace })
            guard relTokens.contains("alternate") else { continue }

            guard let rawType = attrs["type"] else { continue }
            let normalizedMime = rawType
                .lowercased()
                .split(separator: ";", maxSplits: 1)
                .first
                .map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) } ?? ""
            guard let format = feedMimeMap[normalizedMime] else { continue }

            guard let rawHref = attrs["href"], !rawHref.isEmpty else { continue }
            guard let resolved = resolveRelativeUrl(rawHref, baseURL: baseURL),
                  isSafeFeedUrl(resolved) else {
                continue
            }

            let canonical = canonicalizeItemUrl(resolved)
            guard seenCanonical.insert(canonical).inserted else { continue }

            let title = (attrs["title"]?.isEmpty == false) ? (attrs["title"] ?? "") : format.displayName
            discovered.append(
                DiscoveredFeedLink(
                    url: resolved,
                    title: title,
                    mimeType: normalizedMime,
                    format: format
                )
            )
        }

        return discovered
    }

    /// Convenience helper returning the first safe discovered upstream feed link.
    public static func discoverFirstSafeFeed(pageUrl: String, html: String) -> DiscoveredFeedLink? {
        discoverUpstreamFeeds(pageUrl: pageUrl, html: html).first
    }

    // MARK: - Feed Parsing (RSS 2.0 + Atom 1.0 + JSON Feed 1.0/1.1)

    /// Parses raw RSS 2.0, Atom 1.0, or JSON Feed 1.0/1.1 string payload using pure `Foundation`.
    public static func parseFeed(text: String, feedUrl: String) throws -> ParsedFeed {
        try parseFeed(data: Data(text.utf8), feedUrl: feedUrl)
    }

    /// Parses raw RSS 2.0, Atom 1.0, or JSON Feed 1.0/1.1 `Data` payload using pure `Foundation`.
    public static func parseFeed(data: Data, feedUrl: String) throws -> ParsedFeed {
        let trimmedUrl = feedUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard isSafeFeedUrl(trimmedUrl) else {
            throw FeedParseError.unsafeFeedUrl(trimmedUrl)
        }
        guard !data.isEmpty else {
            throw FeedParseError.emptyPayload
        }

        var decodedText = String(decoding: data, as: UTF8.self)
        if decodedText.hasPrefix("\u{FEFF}") {
            decodedText.removeFirst()
        }
        let trimmedStart = decodedText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedStart.isEmpty else {
            throw FeedParseError.emptyPayload
        }

        if trimmedStart.hasPrefix("{") {
            return try parseJsonFeed(data: Data(trimmedStart.utf8), feedUrl: trimmedUrl)
        }
        if trimmedStart.hasPrefix("<") {
            return try parseXmlFeed(data: Data(trimmedStart.utf8), feedUrl: trimmedUrl)
        }
        throw FeedParseError.unsupportedFormat
    }

    /// Fetches a URL over HTTP/HTTPS; parses it directly if it is a feed, or auto-discovers
    /// `<link rel="alternate">` upstream feeds if the URL points to an HTML page.
    public static func fetchOrDiscoverFeed(
        urlString: String,
        transport: any AiHttpTransport = URLSessionAiHttpTransport()
    ) async throws -> ParsedFeed {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard isSafeFeedUrl(trimmed), let url = URL(string: trimmed) else {
            throw FeedParseError.unsafeFeedUrl(trimmed)
        }
        let request = AiHttpRequest(
            url: url,
            method: "GET",
            headers: [
                "Accept": "application/feed+json, application/atom+xml, application/rss+xml, application/xml, text/html;q=0.8, */*;q=0.5",
                "User-Agent": "MixRead/3.3 (iOS FeedReader)",
            ],
            timeoutSeconds: 20.0
        )
        let response = try await transport.execute(request)
        guard (200...299).contains(response.statusCode) else {
            throw FeedParseError.unsupportedFormat
        }
        if let direct = try? parseFeed(data: response.body, feedUrl: trimmed) {
            return direct
        }
        let html = response.bodyUTF8
        guard let discovered = discoverFirstSafeFeed(pageUrl: trimmed, html: html),
              let feedURL = URL(string: discovered.url) else {
            throw FeedParseError.unsupportedFormat
        }
        let feedRequest = AiHttpRequest(
            url: feedURL,
            method: "GET",
            headers: [
                "Accept": "application/feed+json, application/atom+xml, application/rss+xml, application/xml, */*;q=0.5",
                "User-Agent": "MixRead/3.3 (iOS FeedReader)",
            ],
            timeoutSeconds: 20.0
        )
        let feedResponse = try await transport.execute(feedRequest)
        guard (200...299).contains(feedResponse.statusCode) else {
            throw FeedParseError.unsupportedFormat
        }
        return try parseFeed(data: feedResponse.body, feedUrl: discovered.url)
    }

    // MARK: - Canonical Dedup Merge Preserving `isRead` (FeedSubscriptionSafety.lean)

    /// Merges `incoming` feed items ahead of `existing` items while guaranteeing:
    /// 1. Strict uniqueness (`Nodup`) by canonical item URL (or item `id` when URL is blank).
    /// 2. Preserves `isRead == true` on every already-seen item across refreshes.
    /// 3. Preserves first-occurrence order of new items ahead of existing items.
    public static func mergeFeedItems(
        existing: [FeedArticleItem],
        incoming: [FeedArticleItem]
    ) -> [FeedArticleItem] {
        var existingDeduped: [FeedArticleItem] = []
        existingDeduped.reserveCapacity(existing.count)
        var existingIndexByKey: [String: Int] = [:]

        for item in existing {
            let key = itemDedupKey(item)
            if let existingIdx = existingIndexByKey[key] {
                if item.isRead && !existingDeduped[existingIdx].isRead {
                    existingDeduped[existingIdx].isRead = true
                }
            } else {
                existingIndexByKey[key] = existingDeduped.count
                existingDeduped.append(item)
            }
        }

        var seenKeys = Set(existingIndexByKey.keys)
        var freshItems: [FeedArticleItem] = []
        freshItems.reserveCapacity(incoming.count)

        for item in incoming {
            let key = itemDedupKey(item)
            if let existingIdx = existingIndexByKey[key] {
                // Preserve existing read flag (and propagate true if incoming already marked read).
                if item.isRead && !existingDeduped[existingIdx].isRead {
                    existingDeduped[existingIdx].isRead = true
                }
                continue
            }
            guard seenKeys.insert(key).inserted else { continue }
            freshItems.append(item)
        }

        return freshItems + existingDeduped
    }

    public static func itemDedupKey(_ item: FeedArticleItem) -> String {
        let trimmedUrl = item.url.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedUrl.isEmpty {
            return canonicalizeItemUrl(trimmedUrl)
        }
        return item.id.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - Private JSON Feed 1.0 / 1.1 Parser

    private static func parseJsonFeed(data: Data, feedUrl: String) throws -> ParsedFeed {
        let jsonObject: Any
        do {
            jsonObject = try JSONSerialization.jsonObject(with: data, options: [])
        } catch {
            throw FeedParseError.malformedJson(error.localizedDescription)
        }
        guard let root = jsonObject as? [String: Any] else {
            throw FeedParseError.malformedJson("根节点不是 JSON 对象")
        }

        let version = (root["version"] as? String) ?? ""
        let rawItems = root["items"] as? [[String: Any]]
        guard version.lowercased().contains("jsonfeed.org/version") || rawItems != nil else {
            throw FeedParseError.unsupportedFormat
        }

        let feedId = canonicalizeItemUrl(feedUrl)
        let baseURL = URL(string: feedUrl)
        let feedTitle = ((root["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines))
            .flatMap { $0.isEmpty ? nil : $0 }
            ?? (baseURL?.host ?? "JSON Feed")
        let rawSiteUrl = (root["home_page_url"] as? String) ?? ""
        let safeSiteUrl = resolveSafeUrl(rawSiteUrl, baseURL: baseURL) ?? ""

        var parsedItems: [FeedArticleItem] = []
        for (idx, dict) in (rawItems ?? []).enumerated() {
            let rawLink = (dict["url"] as? String)
                ?? (dict["external_url"] as? String)
                ?? ""
            let safeUrl = resolveSafeUrl(rawLink, baseURL: baseURL)
                .map { canonicalizeItemUrl($0) } ?? ""
            let rawId = (dict["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let itemId = !safeUrl.isEmpty
                ? safeUrl
                : (!rawId.isEmpty ? rawId : "\(feedId)#item-\(idx)")

            let title = ((dict["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines))
                .flatMap { $0.isEmpty ? nil : $0 }
                ?? (!safeUrl.isEmpty ? safeUrl : "无标题文章")

            let author = extractJsonAuthor(from: dict)
            let rawSummary = (dict["summary"] as? String) ?? ""
            let rawContentText = (dict["content_text"] as? String) ?? ""
            let rawContentHtml = (dict["content_html"] as? String) ?? ""
            let cleanContent = !rawContentText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? rawContentText.trimmingCharacters(in: .whitespacesAndNewlines)
                : stripHtmlToPlainText(rawContentHtml)
            let cleanSummary = !rawSummary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? stripHtmlToPlainText(rawSummary)
                : String(cleanContent.prefix(160))

            let dateStr = (dict["date_published"] as? String)
                ?? (dict["date_modified"] as? String)
                ?? ""
            let publishedMillis = parseDateToMillis(dateStr)

            parsedItems.append(
                FeedArticleItem(
                    id: itemId,
                    feedId: feedId,
                    title: title,
                    url: safeUrl,
                    author: author,
                    summary: cleanSummary,
                    contentText: cleanContent,
                    publishedAtMillis: publishedMillis,
                    isRead: false
                )
            )
        }

        let deduped = mergeFeedItems(existing: [], incoming: parsedItems)
        return ParsedFeed(
            feedUrl: feedUrl,
            siteUrl: safeSiteUrl,
            title: feedTitle,
            format: .jsonFeed,
            items: deduped
        )
    }

    private static func extractJsonAuthor(from dict: [String: Any]) -> String {
        if let authors = dict["authors"] as? [[String: Any]] {
            let names = authors
                .compactMap { ($0["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
            if !names.isEmpty {
                return names.joined(separator: ", ")
            }
        }
        if let author = dict["author"] as? [String: Any],
           let name = (author["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
           !name.isEmpty {
            return name
        }
        return ""
    }

    // MARK: - Private XML (RSS 2.0 + Atom 1.0) Parser via Foundation XMLParser

    private static func parseXmlFeed(data: Data, feedUrl: String) throws -> ParsedFeed {
        let delegate = XmlFeedParserDelegate(feedUrl: feedUrl)
        let parser = XMLParser(data: data)
        parser.shouldProcessNamespaces = false
        parser.shouldReportNamespacePrefixes = false
        parser.shouldResolveExternalEntities = false
        parser.delegate = delegate

        let ok = parser.parse()
        if !ok && delegate.detectedFormat == nil {
            let message = delegate.parseErrorMessage
                ?? parser.parserError?.localizedDescription
                ?? "无效的 XML 结构"
            throw FeedParseError.malformedXml(message)
        }
        guard let format = delegate.detectedFormat else {
            throw FeedParseError.unsupportedFormat
        }

        let baseURL = URL(string: feedUrl)
        let finalTitle = delegate.feedTitle.isEmpty
            ? (baseURL?.host ?? format.displayName)
            : delegate.feedTitle
        let deduped = mergeFeedItems(existing: [], incoming: delegate.items)

        return ParsedFeed(
            feedUrl: feedUrl,
            siteUrl: delegate.siteUrl,
            title: finalTitle,
            format: format,
            items: deduped
        )
    }

    private final class XmlFeedParserDelegate: NSObject, XMLParserDelegate {
        let feedUrl: String
        let feedId: String
        let baseURL: URL?

        var detectedFormat: FeedFormat?
        var feedTitle: String = ""
        var siteUrl: String = ""
        var items: [FeedArticleItem] = []
        var parseErrorMessage: String?

        private var elementStack: [String] = []
        private var textBuffer: String = ""

        private var inItem: Bool = false
        private var inAuthor: Bool = false
        private var itemTitle: String = ""
        private var itemLink: String = ""
        private var itemLinkPriority: Int = 0
        private var itemGuid: String = ""
        private var itemAuthor: String = ""
        private var itemSummary: String = ""
        private var itemContent: String = ""
        private var itemDateRaw: String = ""

        init(feedUrl: String) {
            self.feedUrl = feedUrl
            self.feedId = FeedSubscriptionEngine.canonicalizeItemUrl(feedUrl)
            self.baseURL = URL(string: feedUrl)
        }

        func parser(
            _ parser: XMLParser,
            didStartElement elementName: String,
            namespaceURI: String?,
            qualifiedName qName: String?,
            attributes attributeDict: [String: String]
        ) {
            let lower = elementName.lowercased()
            elementStack.append(lower)
            textBuffer = ""

            if detectedFormat == nil {
                if lower == "rss" || lower == "rdf:rdf" || lower == "channel" {
                    detectedFormat = .rss2
                } else if lower == "feed" {
                    detectedFormat = .atom1
                }
            }

            if lower == "item" || lower == "entry" {
                inItem = true
                inAuthor = false
                itemTitle = ""
                itemLink = ""
                itemLinkPriority = 0
                itemGuid = ""
                itemAuthor = ""
                itemSummary = ""
                itemContent = ""
                itemDateRaw = ""
                return
            }

            if lower == "author" {
                inAuthor = true
            }

            // Handle Atom `<link rel="..." href="..."/>`
            if lower == "link", let href = attributeDict["href"], !href.isEmpty {
                let rel = (attributeDict["rel"] ?? "alternate").lowercased()
                if let resolved = FeedSubscriptionEngine.resolveSafeUrl(href, baseURL: baseURL) {
                    if inItem {
                        let priority: Int
                        if rel == "alternate" || rel.isEmpty {
                            priority = 3
                        } else if rel != "self" && rel != "enclosure" {
                            priority = 2
                        } else {
                            priority = 1
                        }
                        if priority > itemLinkPriority {
                            itemLink = resolved
                            itemLinkPriority = priority
                        }
                    } else if rel == "alternate" || rel.isEmpty {
                        if siteUrl.isEmpty {
                            siteUrl = resolved
                        }
                    }
                }
            }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) {
            textBuffer += string
        }

        func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
            textBuffer += String(decoding: CDATABlock, as: UTF8.self)
        }

        func parser(
            _ parser: XMLParser,
            didEndElement elementName: String,
            namespaceURI: String?,
            qualifiedName qName: String?
        ) {
            let lower = elementName.lowercased()
            let parent = elementStack.count >= 2 ? elementStack[elementStack.count - 2] : ""
            let trimmed = textBuffer.trimmingCharacters(in: .whitespacesAndNewlines)

            if inItem {
                switch lower {
                case "item", "entry":
                    finalizeCurrentItem()
                    inItem = false
                    inAuthor = false
                case "title":
                    if !trimmed.isEmpty {
                        itemTitle = FeedSubscriptionEngine.stripHtmlToPlainText(trimmed)
                    }
                case "link":
                    if !trimmed.isEmpty,
                       let resolved = FeedSubscriptionEngine.resolveSafeUrl(trimmed, baseURL: baseURL) {
                        itemLink = resolved
                        itemLinkPriority = 3
                    }
                case "guid", "id":
                    if !trimmed.isEmpty {
                        itemGuid = trimmed
                    }
                case "author":
                    if !trimmed.isEmpty && itemAuthor.isEmpty {
                        itemAuthor = trimmed
                    }
                    inAuthor = false
                case "name":
                    if inAuthor && !trimmed.isEmpty && itemAuthor.isEmpty {
                        itemAuthor = trimmed
                    }
                case "dc:creator", "creator":
                    if !trimmed.isEmpty && itemAuthor.isEmpty {
                        itemAuthor = trimmed
                    }
                case "description", "summary":
                    if !trimmed.isEmpty {
                        itemSummary = FeedSubscriptionEngine.stripHtmlToPlainText(trimmed)
                    }
                case "content:encoded", "content", "encoded":
                    if !trimmed.isEmpty {
                        itemContent = FeedSubscriptionEngine.stripHtmlToPlainText(trimmed)
                    }
                case "pubdate", "published", "dc:date":
                    if !trimmed.isEmpty {
                        itemDateRaw = trimmed
                    }
                case "updated":
                    if !trimmed.isEmpty && itemDateRaw.isEmpty {
                        itemDateRaw = trimmed
                    }
                default:
                    break
                }
            } else {
                if lower == "author" {
                    inAuthor = false
                } else if lower == "title" && (parent == "channel" || parent == "feed") {
                    if !trimmed.isEmpty && feedTitle.isEmpty {
                        feedTitle = FeedSubscriptionEngine.stripHtmlToPlainText(trimmed)
                    }
                } else if lower == "link" && (parent == "channel" || parent == "feed") {
                    if !trimmed.isEmpty && siteUrl.isEmpty,
                       let resolved = FeedSubscriptionEngine.resolveSafeUrl(trimmed, baseURL: baseURL) {
                        siteUrl = resolved
                    }
                }
            }

            if !elementStack.isEmpty {
                elementStack.removeLast()
            }
            textBuffer = ""
        }

        func parser(_ parser: XMLParser, parseErrorOccurred parseError: Error) {
            if parseErrorMessage == nil {
                parseErrorMessage = parseError.localizedDescription
            }
        }

        private func finalizeCurrentItem() {
            let safeUrl = itemLink.isEmpty
                ? ""
                : FeedSubscriptionEngine.canonicalizeItemUrl(itemLink)
            let itemId: String
            if !safeUrl.isEmpty {
                itemId = safeUrl
            } else if !itemGuid.isEmpty {
                itemId = itemGuid
            } else {
                itemId = "\(feedId)#item-\(items.count)"
            }

            let resolvedTitle = !itemTitle.isEmpty
                ? itemTitle
                : (!safeUrl.isEmpty ? safeUrl : "无标题文章")
            let resolvedContent = !itemContent.isEmpty ? itemContent : itemSummary
            let resolvedSummary = !itemSummary.isEmpty
                ? itemSummary
                : String(resolvedContent.prefix(160))
            let publishedMillis = FeedSubscriptionEngine.parseDateToMillis(itemDateRaw)

            items.append(
                FeedArticleItem(
                    id: itemId,
                    feedId: feedId,
                    title: resolvedTitle,
                    url: safeUrl,
                    author: itemAuthor,
                    summary: resolvedSummary,
                    contentText: resolvedContent,
                    publishedAtMillis: publishedMillis,
                    isRead: false
                )
            )
        }
    }

    // MARK: - Private URL, HTML & Date Helpers

    private static func resolveRelativeUrl(_ rawHref: String, baseURL: URL?) -> String? {
        let trimmed = rawHref.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if let baseURL, let resolved = URL(string: trimmed, relativeTo: baseURL)?.absoluteURL {
            return resolved.absoluteString
        }
        return URL(string: trimmed)?.absoluteString
    }

    private static func resolveSafeUrl(_ rawHref: String, baseURL: URL?) -> String? {
        guard let resolved = resolveRelativeUrl(rawHref, baseURL: baseURL),
              isSafeFeedUrl(resolved) else {
            return nil
        }
        return resolved
    }

    private static func stripHtmlToPlainText(_ raw: String) -> String {
        guard !raw.isEmpty else { return "" }
        var text = raw
        if let brRegex = try? NSRegularExpression(pattern: #"<br\s*/?>"#, options: [.caseInsensitive]) {
            text = brRegex.stringByReplacingMatches(
                in: text,
                options: [],
                range: NSRange(location: 0, length: (text as NSString).length),
                withTemplate: "\n"
            )
        }
        if let blockEndRegex = try? NSRegularExpression(
            pattern: #"</(?:p|div|li|h[1-6]|blockquote)>"#,
            options: [.caseInsensitive]
        ) {
            text = blockEndRegex.stringByReplacingMatches(
                in: text,
                options: [],
                range: NSRange(location: 0, length: (text as NSString).length),
                withTemplate: "\n\n"
            )
        }
        if let tagRegex = try? NSRegularExpression(pattern: #"<[^>]+>"#, options: []) {
            text = tagRegex.stringByReplacingMatches(
                in: text,
                options: [],
                range: NSRange(location: 0, length: (text as NSString).length),
                withTemplate: ""
            )
        }
        text = decodeEntities(text)
        let lines = text
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .components(separatedBy: "\n")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return lines.joined(separator: "\n\n")
    }

    private static func decodeEntities(_ text: String) -> String {
        guard text.contains("&") else { return text }
        var result = text
        let replacements: [(String, String)] = [
            ("&nbsp;", " "),
            ("&amp;", "&"),
            ("&lt;", "<"),
            ("&gt;", ">"),
            ("&quot;", "\""),
            ("&#39;", "'"),
            ("&apos;", "'"),
        ]
        for (entity, replacement) in replacements {
            result = result.replacingOccurrences(of: entity, with: replacement)
        }
        return result
    }

    internal static func parseDateToMillis(_ raw: String) -> Int64 {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return 0 }

        let isoFrac = ISO8601DateFormatter()
        isoFrac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = isoFrac.date(from: trimmed) {
            return Int64(date.timeIntervalSince1970 * 1000.0)
        }

        let isoPlain = ISO8601DateFormatter()
        isoPlain.formatOptions = [.withInternetDateTime]
        if let date = isoPlain.date(from: trimmed) {
            return Int64(date.timeIntervalSince1970 * 1000.0)
        }

        let rfcFormats = [
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, d MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd",
        ]
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        for fmt in rfcFormats {
            formatter.dateFormat = fmt
            if let date = formatter.date(from: trimmed) {
                return Int64(date.timeIntervalSince1970 * 1000.0)
            }
        }
        return 0
    }
}
