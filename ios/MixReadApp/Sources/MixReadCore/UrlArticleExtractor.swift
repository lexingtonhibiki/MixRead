import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Errors raised during URL validation, HTTP fetch, or HTML article extraction.
public enum UrlExtractionError: Error, Equatable, LocalizedError, Sendable {
    case invalidURL
    case unsupportedScheme(String)
    case emptyContent
    case networkFailed(String)

    public var errorDescription: String? {
        switch self {
        case .invalidURL:
            return "网址格式无效，请检查后重试。"
        case .unsupportedScheme(let scheme):
            return "仅支持 http / https 网页链接（当前：\(scheme)）。"
        case .emptyContent:
            return "未能从网页提取到有效正文内容。"
        case .networkFailed(let detail):
            return "网页拉取失败：\(detail)"
        }
    }
}

/// Pure Foundation HTML article extractor with zero third-party dependencies.
///
/// Supports:
/// - **WeChat Official Account (`mp.weixin.qq.com`)**: balanced-tag parsing of `#activity-name`,
///   `#js_name` / `.rich_media_meta_nickname`, and `#js_content`, stripping promo/QR footers.
/// - **Generic Web Articles**: Readability-style scoring over `<article>`, `<main>`, `<section>`,
///   and `<div>` blocks using clean text length, CJK/English punctuation density, and link-density penalty.
public struct UrlArticleExtractor: ContentExtractorPort, Sendable {
    public init() {}

    public static let shared = UrlArticleExtractor()

    private static let promoLineMarkers: [String] = [
        "长按识别二维码",
        "长按二维码关注",
        "扫码关注我们",
        "点击下方名片关注",
        "微信扫一扫关注该公众号",
        "预览时标签不可点",
        "收录于合集",
        "轻触阅读原文",
        "喜欢此内容的人还喜欢",
    ]

    // MARK: - ContentExtractorPort

    public func canHandle(url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }

    public func extract(from html: String, url: URL) throws -> ExtractedDocument {
        try Self.extractFromHTML(url: url, html: html)
    }

    // MARK: - Public Static API

    /// Returns `true` iff `url` points to a WeChat Official Account (`mp.weixin.qq.com` or subdomain).
    public static func isWeChatOfficialURL(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let host = url.host?.lowercased() else {
            return false
        }
        return host == "mp.weixin.qq.com" || host.hasSuffix(".mp.weixin.qq.com")
    }

    public static func isWeChatOfficialURL(_ urlString: String) -> Bool {
        guard let url = parseValidHTTPURL(urlString) else { return false }
        return isWeChatOfficialURL(url)
    }

    /// Validates an HTTP/HTTPS URL string and returns a normalized `URL`.
    public static func parseValidHTTPURL(_ raw: String) -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let url = URL(string: trimmed),
              let scheme = url.scheme?.lowercased(),
              let host = url.host, !host.isEmpty else {
            return nil
        }
        guard scheme == "http" || scheme == "https" else { return nil }
        return url
    }

    /// Extracts a clean `ExtractedDocument` from raw HTML using zero external libraries.
    public static func extractFromHTML(urlString: String, html: String) throws -> ExtractedDocument {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased() else {
            throw UrlExtractionError.invalidURL
        }
        guard scheme == "http" || scheme == "https" else {
            throw UrlExtractionError.unsupportedScheme(scheme)
        }
        guard let host = url.host, !host.isEmpty else {
            throw UrlExtractionError.invalidURL
        }
        return try extractFromHTML(url: url, html: html)
    }

    public static func extractFromHTML(url: URL, html: String) throws -> ExtractedDocument {
        guard let scheme = url.scheme?.lowercased() else {
            throw UrlExtractionError.invalidURL
        }
        guard scheme == "http" || scheme == "https" else {
            throw UrlExtractionError.unsupportedScheme(scheme)
        }

        let looksLikeWeChat = isWeChatOfficialURL(url)
            || html.range(of: #"id\s*=\s*["']?js_content["']?"#, options: [.regularExpression, .caseInsensitive]) != nil

        if looksLikeWeChat {
            if let doc = extractWeChatArticle(url: url, html: html) {
                return doc
            }
        }
        return try extractGenericArticle(url: url, html: html)
    }

    /// Fetches an HTTP/HTTPS page with clean headers and extracts its main article text.
    public static func fetchAndExtract(
        urlString: String,
        session: URLSession = .shared
    ) async throws -> ExtractedDocument {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased() else {
            throw UrlExtractionError.invalidURL
        }
        guard scheme == "http" || scheme == "https" else {
            throw UrlExtractionError.unsupportedScheme(scheme)
        }
        guard let host = url.host, !host.isEmpty else {
            throw UrlExtractionError.invalidURL
        }

        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        request.setValue(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1",
            forHTTPHeaderField: "User-Agent"
        )
        request.setValue("zh-CN,zh;q=0.9,en;q=0.8", forHTTPHeaderField: "Accept-Language")
        request.setValue("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", forHTTPHeaderField: "Accept")

        let data: Data
        let response: URLResponse
        do {
            #if canImport(FoundationNetworking)
            (data, response) = try await withCheckedThrowingContinuation { continuation in
                let task = session.dataTask(with: request) { taskData, taskResponse, taskError in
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
            (data, response) = try await session.data(for: request)
            #endif
        } catch {
            throw UrlExtractionError.networkFailed(error.localizedDescription)
        }

        if let httpResponse = response as? HTTPURLResponse,
           !(200...299).contains(httpResponse.statusCode) {
            throw UrlExtractionError.networkFailed("HTTP \(httpResponse.statusCode)")
        }

        let html = decodeHTMLData(data)
        return try extractFromHTML(url: url, html: html)
    }

    // MARK: - WeChat Official Account Extractor

    private static func extractWeChatArticle(url: URL, html: String) -> ExtractedDocument? {
        guard let rawBody = extractElementInnerHTML(byId: "js_content", in: html) else {
            return nil
        }

        let cleanedBodyHTML = stripNoiseTags(rawBody, removeLayoutChrome: false)
        let bodyText = htmlToCleanParagraphs(cleanedBodyHTML, stripWeChatPromos: true)
        guard !bodyText.isEmpty else { return nil }

        let rawTitle = extractElementInnerHTML(byId: "activity-name", in: html)
            .map { inlineText(from: $0) }
            .flatMap { $0.isEmpty ? nil : $0 }
            ?? extractMetaContent(propertyOrName: "og:title", in: html)
            ?? extractTitleTag(in: html)
            ?? "微信公众号文章"

        let rawAuthor = extractElementInnerHTML(byId: "js_name", in: html)
            .map { inlineText(from: $0) }
            .flatMap { $0.isEmpty ? nil : $0 }
            ?? extractElementInnerHTML(byClassContaining: "rich_media_meta_nickname", in: html)
            .map { inlineText(from: $0) }
            .flatMap { $0.isEmpty ? nil : $0 }
            ?? extractMetaContent(propertyOrName: "author", in: html)
            ?? ""

        return ExtractedDocument(
            url: url.absoluteString,
            title: rawTitle,
            author: rawAuthor,
            siteName: "微信公众号",
            content: bodyText,
            isWeChatOfficial: true
        )
    }

    // MARK: - Generic Readability-Style Extractor

    private static func extractGenericArticle(url: URL, html: String) throws -> ExtractedDocument {
        let title = extractMetaContent(propertyOrName: "og:title", in: html)
            ?? extractFirstTagText(tagName: "h1", in: html)
            ?? extractTitleTag(in: html)
            ?? (url.host ?? "网页文章")

        let author = extractMetaContent(propertyOrName: "author", in: html)
            ?? extractMetaContent(propertyOrName: "article:author", in: html)
            ?? ""

        let siteName = extractMetaContent(propertyOrName: "og:site_name", in: html)
            ?? url.host
            ?? "网页文章"

        let stripped = stripNoiseTags(html, removeLayoutChrome: true)
        let bodyScope = extractFirstTagInnerHTML(tagName: "body", in: stripped) ?? stripped

        // Gather candidate semantic & layout blocks and rank them by Readability-style score.
        let candidates = extractCandidateBlocks(in: bodyScope)
        var bestHTML = bodyScope
        var bestScore: Double = -1.0

        for candidate in candidates {
            let score = scoreCandidate(tagName: candidate.tagName, innerHTML: candidate.innerHTML)
            if score > bestScore {
                bestScore = score
                bestHTML = candidate.innerHTML
            }
        }

        let content = htmlToCleanParagraphs(bestHTML, stripWeChatPromos: false)
        guard !content.isEmpty else {
            throw UrlExtractionError.emptyContent
        }

        return ExtractedDocument(
            url: url.absoluteString,
            title: title,
            author: author,
            siteName: siteName,
            content: content,
            isWeChatOfficial: false
        )
    }

    private static func scoreCandidate(tagName: String, innerHTML: String) -> Double {
        let plain = inlineText(from: innerHTML)
        let charCount = plain.count
        guard charCount >= 24 else { return 0.0 }

        let punctuationSet = CharacterSet(charactersIn: "。！？，、；：.,!?;:")
        let punctCount = plain.unicodeScalars.filter { punctuationSet.contains($0) }.count

        // Calculate link text density so navbars and sidebars are strongly penalized.
        let linkChars = totalLinkTextLength(in: innerHTML)
        let linkDensity = Double(linkChars) / Double(max(1, charCount))
        let linkFactor = max(0.08, 1.0 - min(0.92, linkDensity))

        let pCount = countOpeningTags(named: "p", in: innerHTML)
        let tagBonus: Double
        switch tagName.lowercased() {
        case "article": tagBonus = 1.45
        case "main": tagBonus = 1.25
        default: tagBonus = 1.0
        }

        let baseScore = Double(charCount) + Double(punctCount) * 18.0 + Double(pCount) * 45.0
        return baseScore * linkFactor * tagBonus
    }

    // MARK: - Balanced HTML Element Scanners (Zero External Dependencies)

    /// Finds the first element with `id == targetId` and returns its balanced inner HTML,
    /// properly tracking nested tags of the same tag name (e.g. `<div>` inside `<div>`).
    internal static func extractElementInnerHTML(byId targetId: String, in html: String) -> String? {
        let escapedId = NSRegularExpression.escapedPattern(for: targetId)
        let openPattern = #"<([A-Za-z][A-Za-z0-9]*)\b[^>]*\bid\s*=\s*(?:"\#(escapedId)"|'\#(escapedId)'|\#(escapedId)(?=[\s/>]))[^>]*>"#
        return extractBalancedInnerHTML(matchingOpenPattern: openPattern, in: html)
    }

    private static func extractElementInnerHTML(byClassContaining classToken: String, in html: String) -> String? {
        let escaped = NSRegularExpression.escapedPattern(for: classToken)
        let openPattern = #"<([A-Za-z][A-Za-z0-9]*)\b[^>]*\bclass\s*=\s*["'][^"']*\b\#(escaped)\b[^"']*["'][^>]*>"#
        return extractBalancedInnerHTML(matchingOpenPattern: openPattern, in: html)
    }

    private static func extractFirstTagInnerHTML(tagName: String, in html: String) -> String? {
        let escaped = NSRegularExpression.escapedPattern(for: tagName)
        let openPattern = #"<(\#(escaped))\b[^>]*>"#
        return extractBalancedInnerHTML(matchingOpenPattern: openPattern, in: html)
    }

    private static func extractBalancedInnerHTML(matchingOpenPattern pattern: String, in html: String) -> String? {
        guard let openRegex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else {
            return nil
        }
        let nsHTML = html as NSString
        let fullRange = NSRange(location: 0, length: nsHTML.length)
        guard let openMatch = openRegex.firstMatch(in: html, options: [], range: fullRange),
              openMatch.numberOfRanges >= 2 else {
            return nil
        }
        let tagName = nsHTML.substring(with: openMatch.range(at: 1))
        let openingTagText = nsHTML.substring(with: openMatch.range)
        if openingTagText.hasSuffix("/>") {
            return ""
        }
        let contentStart = openMatch.range.location + openMatch.range.length
        guard let closeStart = findMatchingClosingTagLocation(
            tagName: tagName,
            in: html,
            nsHTML: nsHTML,
            fromUTF16Offset: contentStart
        ) else {
            return nil
        }
        let innerRange = NSRange(location: contentStart, length: closeStart - contentStart)
        return nsHTML.substring(with: innerRange)
    }

    private static func findMatchingClosingTagLocation(
        tagName: String,
        in html: String,
        nsHTML: NSString,
        fromUTF16Offset startOffset: Int
    ) -> Int? {
        let escapedTag = NSRegularExpression.escapedPattern(for: tagName)
        let tokenPattern = #"<(/?)\#(escapedTag)\b[^>]*>"#
        guard let tokenRegex = try? NSRegularExpression(pattern: tokenPattern, options: [.caseInsensitive]) else {
            return nil
        }
        let searchRange = NSRange(location: startOffset, length: max(0, nsHTML.length - startOffset))
        let matches = tokenRegex.matches(in: html, options: [], range: searchRange)

        var depth = 1
        for match in matches {
            let fullTag = nsHTML.substring(with: match.range)
            let isClosing = match.range(at: 1).length > 0
            if isClosing {
                depth -= 1
                if depth == 0 {
                    return match.range.location
                }
            } else if !fullTag.hasSuffix("/>") {
                depth += 1
            }
        }
        return nil
    }

    private static func extractCandidateBlocks(in html: String) -> [(tagName: String, innerHTML: String)] {
        let openPattern = #"<(article|main|section|div)\b([^>]*)>"#
        guard let openRegex = try? NSRegularExpression(pattern: openPattern, options: [.caseInsensitive]) else {
            return []
        }
        let nsHTML = html as NSString
        let matches = openRegex.matches(in: html, options: [], range: NSRange(location: 0, length: nsHTML.length))

        let noiseAttrPattern = #"\b(?:sidebar|comment|comments|advertisement|ad-banner|ad-slot|promo|footer|navbar|breadcrumb|share)\b"#
        let noiseRegex = try? NSRegularExpression(pattern: noiseAttrPattern, options: [.caseInsensitive])

        var blocks: [(String, String)] = []
        blocks.reserveCapacity(min(matches.count, 64))

        for match in matches.prefix(96) {
            let tagName = nsHTML.substring(with: match.range(at: 1))
            let attrs = nsHTML.substring(with: match.range(at: 2))
            if let noiseRegex,
               noiseRegex.firstMatch(in: attrs, options: [], range: NSRange(location: 0, length: (attrs as NSString).length)) != nil {
                continue
            }
            let fullTag = nsHTML.substring(with: match.range)
            if fullTag.hasSuffix("/>") { continue }

            let contentStart = match.range.location + match.range.length
            if let closeStart = findMatchingClosingTagLocation(
                tagName: tagName,
                in: html,
                nsHTML: nsHTML,
                fromUTF16Offset: contentStart
            ) {
                let inner = nsHTML.substring(with: NSRange(location: contentStart, length: closeStart - contentStart))
                blocks.append((tagName, inner))
            }
        }
        return blocks
    }

    // MARK: - Metadata & Cleaning Helpers

    private static func extractMetaContent(propertyOrName key: String, in html: String) -> String? {
        let escaped = NSRegularExpression.escapedPattern(for: key)
        let patterns = [
            #"<meta\b[^>]*\b(?:property|name)\s*=\s*["']\#(escaped)["'][^>]*\bcontent\s*=\s*["']([^"']+)["'][^>]*>"#,
            #"<meta\b[^>]*\bcontent\s*=\s*["']([^"']+)["'][^>]*\b(?:property|name)\s*=\s*["']\#(escaped)["'][^>]*>"#,
        ]
        let nsHTML = html as NSString
        let fullRange = NSRange(location: 0, length: nsHTML.length)
        for pattern in patterns {
            guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
                  let match = regex.firstMatch(in: html, options: [], range: fullRange),
                  match.numberOfRanges >= 2 else {
                continue
            }
            let decoded = decodeHTMLEntities(nsHTML.substring(with: match.range(at: 1)))
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !decoded.isEmpty { return decoded }
        }
        return nil
    }

    private static func extractTitleTag(in html: String) -> String? {
        extractFirstTagText(tagName: "title", in: html)
    }

    private static func extractFirstTagText(tagName: String, in html: String) -> String? {
        guard let inner = extractFirstTagInnerHTML(tagName: tagName, in: html) else { return nil }
        let cleaned = inlineText(from: inner)
        return cleaned.isEmpty ? nil : cleaned
    }

    private static func stripNoiseTags(_ html: String, removeLayoutChrome: Bool) -> String {
        var result = replaceRegex(#"<!--[\s\S]*?-->"#, in: html, with: "")
        var noisyTags = ["script", "style", "noscript", "svg", "iframe", "template"]
        if removeLayoutChrome {
            noisyTags += ["nav", "footer", "header", "aside", "form"]
        }
        for tag in noisyTags {
            result = replaceRegex(
                #"<\#(tag)\b[^>]*>[\s\S]*?</\#(tag)>"#,
                in: result,
                with: "",
                caseInsensitive: true
            )
        }
        return result
    }

    private static func htmlToCleanParagraphs(_ html: String, stripWeChatPromos: Bool) -> String {
        var text = html
        // Turn explicit line breaks and block element boundaries into paragraph separators.
        text = replaceRegex(#"<br\s*/?>"#, in: text, with: "\n", caseInsensitive: true)
        text = replaceRegex(
            #"</(?:p|div|section|article|h[1-6]|li|blockquote|tr)>"#,
            in: text,
            with: "\n\n",
            caseInsensitive: true
        )
        text = replaceRegex(
            #"<(?:p|div|section|h[1-6]|li|blockquote)\b[^>]*>"#,
            in: text,
            with: "\n",
            caseInsensitive: true
        )
        // Strip remaining tags.
        text = replaceRegex(#"<[^>]+>"#, in: text, with: "")
        text = decodeHTMLEntities(text)

        let rawLines = text
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .components(separatedBy: "\n")

        var paragraphs: [String] = []
        paragraphs.reserveCapacity(rawLines.count)

        for rawLine in rawLines {
            let collapsed = collapseInlineWhitespace(rawLine)
            guard !collapsed.isEmpty else { continue }
            if stripWeChatPromos,
               promoLineMarkers.contains(where: { collapsed.contains($0) }) {
                continue
            }
            paragraphs.append(collapsed)
        }
        return paragraphs.joined(separator: "\n\n")
    }

    private static func inlineText(from html: String) -> String {
        let noTags = replaceRegex(#"<[^>]+>"#, in: html, with: " ")
        return collapseInlineWhitespace(decodeHTMLEntities(noTags))
    }

    private static func collapseInlineWhitespace(_ value: String) -> String {
        let replaced = replaceRegex(#"[\t \u00A0\u3000]+"#, in: value, with: " ")
        return replaced.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func totalLinkTextLength(in html: String) -> Int {
        guard let regex = try? NSRegularExpression(
            pattern: #"<a\b[^>]*>([\s\S]*?)</a>"#,
            options: [.caseInsensitive]
        ) else {
            return 0
        }
        let nsHTML = html as NSString
        let matches = regex.matches(in: html, options: [], range: NSRange(location: 0, length: nsHTML.length))
        var total = 0
        for match in matches where match.numberOfRanges >= 2 {
            total += inlineText(from: nsHTML.substring(with: match.range(at: 1))).count
        }
        return total
    }

    private static func countOpeningTags(named tagName: String, in html: String) -> Int {
        guard let regex = try? NSRegularExpression(
            pattern: #"<\#(tagName)\b[^>]*>"#,
            options: [.caseInsensitive]
        ) else {
            return 0
        }
        return regex.numberOfMatches(
            in: html,
            options: [],
            range: NSRange(location: 0, length: (html as NSString).length)
        )
    }

    private static func decodeHTMLEntities(_ text: String) -> String {
        guard text.contains("&") else { return text }
        var result = text
        let namedEntities: [(String, String)] = [
            ("&nbsp;", " "),
            ("&amp;", "&"),
            ("&lt;", "<"),
            ("&gt;", ">"),
            ("&quot;", "\""),
            ("&#39;", "'"),
            ("&apos;", "'"),
            ("&mdash;", "—"),
            ("&ndash;", "–"),
            ("&hellip;", "…"),
            ("&ldquo;", "“"),
            ("&rdquo;", "”"),
            ("&lsquo;", "‘"),
            ("&rsquo;", "’"),
        ]
        for (entity, replacement) in namedEntities {
            result = result.replacingOccurrences(of: entity, with: replacement)
        }

        // Decode decimal (&#12345;) and hexadecimal (&#x4E2D;) character references.
        if let numericRegex = try? NSRegularExpression(pattern: #"&#(x?[0-9A-Fa-f]+);"#, options: []) {
            let nsResult = result as NSString
            let matches = numericRegex.matches(in: result, options: [], range: NSRange(location: 0, length: nsResult.length))
            if !matches.isEmpty {
                let mutable = NSMutableString(string: result)
                for match in matches.reversed() where match.numberOfRanges >= 2 {
                    let codeText = nsResult.substring(with: match.range(at: 1))
                    let scalarValue: UInt32?
                    if codeText.lowercased().hasPrefix("x") {
                        scalarValue = UInt32(codeText.dropFirst(), radix: 16)
                    } else {
                        scalarValue = UInt32(codeText, radix: 10)
                    }
                    if let value = scalarValue, let scalar = UnicodeScalar(value) {
                        mutable.replaceCharacters(in: match.range, with: String(scalar))
                    }
                }
                result = mutable as String
            }
        }
        return result
    }

    private static func replaceRegex(
        _ pattern: String,
        in source: String,
        with template: String,
        caseInsensitive: Bool = false
    ) -> String {
        let options: NSRegularExpression.Options = caseInsensitive ? [.caseInsensitive] : []
        guard let regex = try? NSRegularExpression(pattern: pattern, options: options) else {
            return source
        }
        let range = NSRange(location: 0, length: (source as NSString).length)
        return regex.stringByReplacingMatches(in: source, options: [], range: range, withTemplate: template)
    }

    private static func decodeHTMLData(_ data: Data) -> String {
        if let utf8 = String(data: data, encoding: .utf8) {
            return utf8
        }
        #if canImport(CoreFoundation) && !os(Linux)
        let gb18030 = String.Encoding(
            rawValue: CFStringConvertEncodingToNSStringEncoding(
                CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)
            )
        )
        if let gbk = String(data: data, encoding: gb18030) {
            return gbk
        }
        #endif
        return String(decoding: data, as: UTF8.self)
    }
}
