import Foundation

/// Half-open character range `[start, stop)` of a single paginated reader page.
/// Mirrors `formal/MixReadSpec/MixReadSpec/RelayoutAnchor.lean`'s `PageSpan`.
public struct PageSpan: Equatable, Hashable, Codable, Sendable {
    public let start: Int
    public let stop: Int

    public init?(start: Int, stop: Int) {
        guard start >= 0, start < stop else { return nil }
        self.start = start
        self.stop = stop
    }

    internal init(uncheckedStart: Int, stop: Int) {
        self.start = uncheckedStart
        self.stop = stop
    }

    public var length: Int { stop - start }

    public var isNonEmpty: Bool { start < stop }

    public func contains(_ anchorCharOffset: Int) -> Bool {
        start <= anchorCharOffset && anchorCharOffset < stop
    }
}

/// Deterministic paginator and anchor resolver implementing `RelayoutAnchor.lean`'s
/// `theorem relayout_preserves_anchor`.
///
/// Guarantees that re-paginating a chapter after font size change, subtle-italic toggle,
/// or tapping「太简单 · 暂缓复现」NEVER resets the reader back to page 0:
/// for every valid pagination covering `totalLength` and every `0 <= anchor < totalLength`,
/// `resolvePageForAnchor(pages:anchorCharOffset:)` returns the exact page index `idx`
/// satisfying `pages[idx].start <= anchor < pages[idx].stop`.
public enum RelayoutPaginator {
    /// Checks `ValidPagination totalLen pages`:
    /// contiguous, non-empty partition covering `[0, totalLength)`.
    public static func isValidPagination(totalLength: Int, pages: [PageSpan]) -> Bool {
        if totalLength <= 0 {
            return pages.isEmpty
        }
        guard !pages.isEmpty else { return false }
        var cursor = 0
        for page in pages {
            guard page.isNonEmpty, page.start == cursor else { return false }
            cursor = page.stop
        }
        return cursor == totalLength
    }

    /// Paginates `text` into contiguous non-empty `PageSpan` ranges covering `[0, text.count)`.
    /// Prefers clean paragraph/newline boundaries near `maxCharsPerPage` while preserving
    /// strict `ValidPagination` coverage.
    public static func paginate(text: String, maxCharsPerPage: Int) -> [PageSpan] {
        let chars = Array(text)
        let total = chars.count
        guard total > 0 else { return [] }
        let limit = max(20, maxCharsPerPage)

        var pages: [PageSpan] = []
        var cursor = 0
        while cursor < total {
            let hardStop = min(total, cursor + limit)
            if hardStop == total {
                pages.append(PageSpan(uncheckedStart: cursor, stop: total))
                break
            }

            // Look back up to 25% of page budget for a newline or sentence boundary.
            let searchFloor = max(cursor + max(1, limit / 2), hardStop - max(1, limit / 4))
            var chosenStop = hardStop
            var probe = hardStop - 1
            while probe >= searchFloor {
                let ch = chars[probe]
                if ch == "\n" || ch == "。" || ch == "！" || ch == "？" || ch == "." {
                    chosenStop = probe + 1
                    break
                }
                probe -= 1
            }

            pages.append(PageSpan(uncheckedStart: cursor, stop: chosenStop))
            cursor = chosenStop
        }
        return pages
    }

    /// Resolves the 0-based page index containing `anchorCharOffset`.
    /// Mirrors `RelayoutAnchor.lean`'s `resolvePageForAnchor`.
    public static func resolvePageForAnchor(pages: [PageSpan], anchorCharOffset: Int) -> Int {
        guard !pages.isEmpty else { return 0 }
        let safeAnchor = max(0, anchorCharOffset)
        for (idx, page) in pages.enumerated() where page.contains(safeAnchor) {
            return idx
        }
        if safeAnchor < pages[0].start {
            return 0
        }
        return pages.count - 1
    }

    /// Extracts the substring corresponding to a `PageSpan` using Character offsets.
    public static func slice(of text: String, span: PageSpan) -> String {
        let chars = Array(text)
        guard span.start >= 0, span.stop <= chars.count, span.start < span.stop else {
            return ""
        }
        return String(chars[span.start..<span.stop])
    }
}
