import MixReadCore
import SwiftUI

/// Production MixRead v3 Reader View aligned 1:1 with the Lean 4 formal contracts:
/// - Subtle editorial italic (`-6°` shear) + understated small ruby annotation (ZERO loud blue pills)
/// - Pure color-temperature eye-care overlay (`6500K -> 2700K`, multiplicative OLED true-black safe)
/// - Strict `AVSpeechSynthesizer` `en-US` / `en-GB` isolation
/// - Non-blocking reading receipt (`ReviewSessionFsm.isNavOrReadingEvent`) & direct `hudBack` exit
/// - `RelayoutAnchorPreservation` via `anchorCharOffset` (NEVER jumps back to page 0 on relayout)
/// - In-reader「太简单 · 暂缓复现」finite dormancy (`30...365` days)
public struct ReaderView: View {
    @EnvironmentObject private var store: MixReadAppStore

    public let bookId: String
    public let onExitToBookshelf: () -> Void

    @State private var pages: [PageSpan] = []
    @State private var currentPageIndex: Int = 0
    @State private var anchorCharOffset: Int = 0
    @State private var viewportSize: CGSize = CGSize(width: 390, height: 700)

    @State private var showHud: Bool = false
    @State private var showStyleSheet: Bool = false
    @State private var selectedMatch: SparseMatch?
    @State private var toastMessage: String?

    @State private var sessionTracker = ReadingSessionTracker()
    @State private var activeReceipt: ReadingReceipt?
    @State private var pageEnteredAt: Date = Date()

    public init(bookId: String, onExitToBookshelf: @escaping () -> Void) {
        self.bookId = bookId
        self.onExitToBookshelf = onExitToBookshelf
    }

    private var book: StarterBookItem? {
        store.books.first(where: { $0.id == bookId })
    }

    private var currentPageSpan: PageSpan? {
        guard currentPageIndex >= 0 && currentPageIndex < pages.count else { return nil }
        return pages[currentPageIndex]
    }

    private var currentPageText: String {
        guard let book, let span = currentPageSpan else { return "" }
        return RelayoutPaginator.slice(of: book.content, span: span)
    }

    private var currentPageMatches: [SparseMatch] {
        guard !currentPageText.isEmpty else { return [] }
        let matcher = SparseMatcher(rules: store.lexiconRules)
        let config = SparseMatcherConfig(
            minGap: store.minGapChars,
            cap: store.densityCapPerPage,
            vocabFloorTier: store.vocabFloorTier,
            enabledPackIds: store.enabledPackIds,
            excludedWordIds: store.excludedWordIds()
        )
        return matcher.match(in: currentPageText, config: config)
    }

    private var relayoutSignature: String {
        let excludedHash = store.excludedWordIds().sorted().joined(separator: ",")
        return "\(store.fontSize)-\(store.subtleItalicEnabled)-\(store.rubyHintsEnabled)-\(store.vocabFloorTier.rawValue)-\(Int(viewportSize.width))x\(Int(viewportSize.height))-\(excludedHash)"
    }

    public var body: some View {
        ZStack {
            store.paperTheme.canvasColor
                .ignoresSafeArea()

            GeometryReader { proxy in
                VStack(alignment: .leading, spacing: 0) {
                    // Subtle chapter header
                    HStack {
                        Text(book?.title ?? "")
                            .font(.caption)
                            .foregroundStyle(store.paperTheme.textColor.opacity(0.50))
                            .lineLimit(1)
                        Spacer()
                        Text("\(currentPageIndex + 1) / \(max(1, pages.count))")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(store.paperTheme.textColor.opacity(0.50))
                    }
                    .padding(.horizontal, 22)
                    .padding(.top, 12)
                    .padding(.bottom, 8)

                    // Editorial reading surface
                    EditorialPageSurface(
                        pageText: currentPageText,
                        matches: currentPageMatches,
                        theme: store.paperTheme,
                        fontSize: store.fontSize,
                        subtleItalicEnabled: store.subtleItalicEnabled,
                        rubyHintsEnabled: store.rubyHintsEnabled,
                        stageLookup: { wordId in store.familiarityStage(for: wordId) },
                        onTokenTap: { match in
                            handleReadingEvent(.tokenTap)
                            selectedMatch = match
                            store.tts.speak(
                                text: match.rule.target,
                                locale: store.preferredAccent,
                                quietMode: store.isNightQuietActive,
                                userInitiated: false
                            )
                        }
                    )
                    .padding(.horizontal, 22)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .contentShape(Rectangle())
                    .onTapGesture(coordinateSpace: .local) { location in
                        handleSurfaceTap(at: location, width: proxy.size.width)
                    }
                    .gesture(
                        DragGesture(minimumDistance: 28, coordinateSpace: .local)
                            .onEnded { value in
                                handleReadingEvent(.swipe)
                                if value.translation.width < -28 {
                                    turnPage(delta: 1)
                                } else if value.translation.width > 28 {
                                    turnPage(delta: -1)
                                }
                            }
                    )
                }
                .onAppear {
                    viewportSize = proxy.size
                    initializeBookAnchor()
                    recomputePaginationPreservingAnchor()
                    pageEnteredAt = Date()
                }
                .onChange(of: proxy.size) { newSize in
                    viewportSize = newSize
                    recomputePaginationPreservingAnchor()
                }
            }

            // Non-blocking reading receipt ribbon (allows reading gestures to pass through / dismiss cleanly)
            if sessionTracker.state == .receipt, let receipt = activeReceipt {
                VStack {
                    Spacer()
                    NonBlockingReceiptRibbon(receipt: receipt, theme: store.paperTheme) {
                        handleReadingEvent(.skip)
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, showHud ? 88 : 20)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            // Subtle non-blocking toast for「已暂缓 X 天，遗忘前再轻检」
            if let toastMessage {
                VStack {
                    Spacer()
                    Text(toastMessage)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(store.paperTheme.canvasColor)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(store.paperTheme.textColor.opacity(0.86))
                        .clipShape(Capsule())
                        .padding(.bottom, 34)
                }
                .allowsHitTesting(false)
                .transition(.opacity)
            }

            // Reader HUD overlay (top back bar + bottom typography/eye-care bar)
            if showHud {
                ReaderHudChrome(
                    title: book?.title ?? "",
                    pageIndex: currentPageIndex,
                    pageCount: max(1, pages.count),
                    theme: store.paperTheme,
                    onBack: { exitDirectlyToBookshelf() },
                    onOpenStyle: { showStyleSheet = true },
                    onShowReceiptPreview: {
                        if let book {
                            commitCurrentPageDwell()
                            activeReceipt = sessionTracker.makeReceipt(
                                bookTitle: book.title,
                                chapterTitle: "第 \(currentPageIndex + 1) 页",
                                nowMillis: store.currentMillis()
                            )
                            sessionTracker.presentReceipt()
                            showHud = false
                        }
                    },
                    onSeekPage: { targetIdx in
                        let clamped = min(max(0, targetIdx), max(0, pages.count - 1))
                        currentPageIndex = clamped
                        if clamped < pages.count {
                            anchorCharOffset = pages[clamped].start
                            store.updateBookAnchor(bookId: bookId, anchorCharOffset: anchorCharOffset)
                        }
                    }
                )
            }

            // Lookup detail card with「太简单 · 暂缓复现」& strict accent TTS
            if let match = selectedMatch {
                VStack {
                    Spacer()
                    InlineLookupCard(
                        match: match,
                        cardState: store.wordStates[match.rule.id] ?? FsrsCardState(),
                        ipaText: store.displayIPA(for: match.rule),
                        accentLabel: store.preferredAccent,
                        theme: store.paperTheme,
                        ttsWarning: store.tts.lastWarning,
                        onSpeak: {
                            store.tts.speak(
                                text: match.rule.target,
                                locale: store.preferredAccent,
                                quietMode: store.isNightQuietActive,
                                userInitiated: true
                            )
                        },
                        onDeferAsTooEasy: {
                            let days = store.deferWordAsTooEasy(wordId: match.rule.id)
                            selectedMatch = nil
                            recomputePaginationPreservingAnchor()
                            showTransientToast("已暂缓 \(days) 天，遗忘前再轻检")
                        },
                        onRestoreActive: {
                            store.restoreWordActive(wordId: match.rule.id)
                            selectedMatch = nil
                            recomputePaginationPreservingAnchor()
                            showTransientToast("已恢复出现，记忆进度已保留")
                        },
                        onDismiss: {
                            selectedMatch = nil
                        }
                    )
                    .padding(14)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            // Pure blackbody color-temperature eye-care overlay (6500K -> 2700K)
            // Multiplicative blending preserves OLED #000000 bit-identically and never intercepts touches.
            if store.eyeCareEnabled && !EyeCareColorTemp.isIdentityKelvin(store.eyeCareKelvin) {
                let gains = EyeCareColorTemp.rgbGains(forKelvin: store.eyeCareKelvin)
                Color(red: gains.r, green: gains.g, blue: gains.b)
                    .blendMode(.multiply)
                    .ignoresSafeArea()
                    .allowsHitTesting(false)
            }
        }
        .onChange(of: relayoutSignature) { _ in
            recomputePaginationPreservingAnchor()
        }
        .sheet(isPresented: $showStyleSheet) {
            ReaderStyleAndEyeCareSheet()
                .environmentObject(store)
        }
    }

    // MARK: - Relayout Anchor Preservation & FSM Helpers

    private func initializeBookAnchor() {
        if let book {
            anchorCharOffset = book.anchorCharOffset
        }
    }

    /// Formal invariant (`RelayoutAnchor.lean` `relayout_preserves_anchor`):
    /// Always re-resolves `currentPageIndex` from `anchorCharOffset` so font changes or
    /// tapping「太简单 · 暂缓复现」NEVER jump back to page 0.
    private func recomputePaginationPreservingAnchor() {
        guard let book else { return }
        let charsPerLine = max(12, Int((viewportSize.width - 44.0) / max(14.0, store.fontSize * 1.05)))
        let linesPerPage = max(8, Int((viewportSize.height - 130.0) / (store.fontSize * 2.05)))
        let budget = max(80, charsPerLine * linesPerPage)

        let newPages = RelayoutPaginator.paginate(text: book.content, maxCharsPerPage: budget)
        pages = newPages
        currentPageIndex = RelayoutPaginator.resolvePageForAnchor(
            pages: newPages,
            anchorCharOffset: anchorCharOffset
        )
    }

    private func handleSurfaceTap(at point: CGPoint, width: CGFloat) {
        if selectedMatch != nil {
            selectedMatch = nil
            return
        }
        let leftZone = width * 0.28
        let rightZone = width * 0.72
        if point.x < leftZone {
            handleReadingEvent(.pageTurn)
            turnPage(delta: -1)
        } else if point.x > rightZone {
            handleReadingEvent(.pageTurn)
            turnPage(delta: 1)
        } else {
            handleReadingEvent(.blankTap)
            withAnimation(.easeInOut(duration: 0.18)) {
                showHud.toggle()
            }
        }
    }

    private func handleReadingEvent(_ event: SessionEvent) {
        let next = sessionTracker.send(event)
        if next != .receipt {
            activeReceipt = nil
        }
    }

    private func turnPage(delta: Int) {
        guard !pages.isEmpty else { return }
        commitCurrentPageDwell()
        let nextIdx = min(max(0, currentPageIndex + delta), pages.count - 1)
        currentPageIndex = nextIdx
        anchorCharOffset = pages[nextIdx].start
        store.updateBookAnchor(bookId: bookId, anchorCharOffset: anchorCharOffset)
        pageEnteredAt = Date()
    }

    private func commitCurrentPageDwell() {
        let elapsed = Date().timeIntervalSince(pageEnteredAt)
        sessionTracker.recordPageDwell(
            seconds: elapsed,
            hanzi: currentPageText.count,
            encountered: currentPageMatches.map(\.rule.target),
            eyeCareKelvin: store.eyeCareEnabled ? store.eyeCareKelvin : EyeCareColorTemp.maxKelvin
        )
    }

    /// Formal invariant (`hud_back_exits_to_bookshelf`): HUD back ALWAYS exits straight to bookshelf.
    private func exitDirectlyToBookshelf() {
        commitCurrentPageDwell()
        if let book, sessionTracker.hanziCount > 0 {
            let receipt = sessionTracker.makeReceipt(
                bookTitle: book.title,
                chapterTitle: "第 \(currentPageIndex + 1) 页",
                nowMillis: store.currentMillis()
            )
            store.archiveReceipt(receipt)
        }
        _ = sessionTracker.send(.hudBack)
        store.updateBookAnchor(bookId: bookId, anchorCharOffset: anchorCharOffset)
        onExitToBookshelf()
    }

    private func showTransientToast(_ message: String) {
        withAnimation(.easeInOut(duration: 0.2)) {
            toastMessage = message
        }
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 2_200_000_000)
            if toastMessage == message {
                withAnimation(.easeOut(duration: 0.25)) {
                    toastMessage = nil
                }
            }
        }
    }
}

// MARK: - Editorial -6° Subtle Italic & Inline Ruby Layout (Zero Blue Pills)

/// Applies a calm `-6°` editorial shear matching CSS `skewX(-6deg)` around the glyph center.
private struct EditorialItalicEffect: GeometryEffect {
    let degrees: Double

    func effectValue(size: CGSize) -> ProjectionTransform {
        let radians = degrees * .pi / 180.0
        let shear = CGFloat(tan(radians))
        let cx = size.width / 2.0
        let cy = size.height / 2.0

        var transform = CGAffineTransform.identity
        transform = transform.translatedBy(x: cx, y: cy)
        transform = transform.concatenating(CGAffineTransform(a: 1, b: 0, c: shear, d: 1, tx: 0, ty: 0))
        transform = transform.translatedBy(x: -cx, y: -cy)
        return ProjectionTransform(transform)
    }
}

private enum InlineSegment: Identifiable {
    case plainChunk(id: String, text: String)
    case matchToken(SparseMatch)

    var id: String {
        switch self {
        case .plainChunk(let id, _): return id
        case .matchToken(let match): return match.id
        }
    }
}

/// Bottom-aligned inline wrapping flow layout (iOS 16 `Layout` protocol) so small understated
/// ruby annotations float cleanly above `-6°` English words without breaking Chinese baselines.
private struct EditorialInlineFlowLayout: Layout {
    let lineSpacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? 340
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > maxWidth {
                x = 0
                y += rowHeight + lineSpacing
                rowHeight = 0
            }
            x += size.width
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: maxWidth, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let maxWidth = bounds.width
        var rows: [[(subview: LayoutSubview, size: CGSize)]] = []
        var currentRow: [(LayoutSubview, CGSize)] = []
        var rowWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if !currentRow.isEmpty && rowWidth + size.width > maxWidth {
                rows.append(currentRow)
                currentRow = []
                rowWidth = 0
            }
            currentRow.append((subview, size))
            rowWidth += size.width
        }
        if !currentRow.isEmpty {
            rows.append(currentRow)
        }

        var y = bounds.minY
        for row in rows {
            let rowHeight = row.map { $0.size.height }.max() ?? 0
            var x = bounds.minX
            for item in row {
                // Bottom-align each item so plain Chinese text aligns cleanly with the English word baseline.
                let itemY = y + (rowHeight - item.size.height)
                item.subview.place(
                    at: CGPoint(x: x, y: itemY),
                    proposal: ProposedViewSize(item.size)
                )
                x += item.size.width
            }
            y += rowHeight + lineSpacing
        }
    }
}

private struct EditorialPageSurface: View {
    let pageText: String
    let matches: [SparseMatch]
    let theme: PaperTheme
    let fontSize: Double
    let subtleItalicEnabled: Bool
    let rubyHintsEnabled: Bool
    let stageLookup: (String) -> Int
    let onTokenTap: (SparseMatch) -> Void

    private var paragraphs: [(offset: Int, text: String, matches: [SparseMatch])] {
        let chars = Array(pageText)
        var result: [(Int, String, [SparseMatch])] = []
        var start = 0

        for idx in 0...chars.count {
            let isBreak = (idx == chars.count) || (chars[idx] == "\n")
            if isBreak {
                if idx > start {
                    var trimmedStart = start
                    var trimmedEnd = idx
                    while trimmedStart < trimmedEnd && chars[trimmedStart].isWhitespace {
                        trimmedStart += 1
                    }
                    while trimmedEnd > trimmedStart && chars[trimmedEnd - 1].isWhitespace {
                        trimmedEnd -= 1
                    }
                    if trimmedStart < trimmedEnd {
                        let slice = String(chars[trimmedStart..<trimmedEnd])
                        let localMatches = matches.compactMap { match -> SparseMatch? in
                            guard match.span.start >= trimmedStart, match.span.stop <= trimmedEnd else { return nil }
                            guard let localSpan = TextSpan(
                                start: match.span.start - trimmedStart,
                                stop: match.span.stop - trimmedStart
                            ) else { return nil }
                            return SparseMatch(span: localSpan, rule: match.rule)
                        }
                        result.append((trimmedStart, slice, localMatches))
                    }
                }
                start = idx + 1
            }
        }
        return result
    }

    var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: fontSize * 0.75) {
                ForEach(paragraphs, id: \.offset) { para in
                    let segments = buildSegments(text: para.text, matches: para.matches, paraOffset: para.offset)
                    EditorialInlineFlowLayout(lineSpacing: fontSize * 0.42) {
                        ForEach(segments) { segment in
                            switch segment {
                            case .plainChunk(_, let text):
                                Text(text)
                                    .font(.system(size: fontSize, design: .serif))
                                    .foregroundStyle(theme.textColor)
                            case .matchToken(let match):
                                EditorialRubyTokenView(
                                    match: match,
                                    theme: theme,
                                    fontSize: fontSize,
                                    subtleItalicEnabled: subtleItalicEnabled,
                                    hintStyle: HintStylePolicy.resolve(
                                        stage: stageLookup(match.rule.id),
                                        isDarkBackground: theme.isDark,
                                        hintsEnabled: rubyHintsEnabled
                                    ),
                                    onTap: { onTokenTap(match) }
                                )
                            }
                        }
                    }
                }
            }
            .padding(.vertical, 6)
        }
    }

    private func buildSegments(text: String, matches: [SparseMatch], paraOffset: Int) -> [InlineSegment] {
        let chars = Array(text)
        var segments: [InlineSegment] = []
        var cursor = 0

        for match in matches {
            let safeStart = min(chars.count, max(cursor, match.span.start))
            let safeStop = min(chars.count, max(safeStart, match.span.stop))
            if safeStart > cursor {
                appendPlainChunks(chars: chars, from: cursor, to: safeStart, paraOffset: paraOffset, into: &segments)
            }
            segments.append(.matchToken(match))
            cursor = safeStop
        }
        if cursor < chars.count {
            appendPlainChunks(chars: chars, from: cursor, to: chars.count, paraOffset: paraOffset, into: &segments)
        }
        return segments
    }

    private func appendPlainChunks(
        chars: [Character],
        from start: Int,
        to stop: Int,
        paraOffset: Int,
        into segments: inout [InlineSegment]
    ) {
        // Emit individual CJK characters / ASCII words so wrapping stays crisp at every edge.
        var i = start
        while i < stop {
            let ch = chars[i]
            if ch.isASCII && (ch.isLetter || ch.isNumber) {
                var j = i + 1
                while j < stop && chars[j].isASCII && (chars[j].isLetter || chars[j].isNumber || chars[j] == "-") {
                    j += 1
                }
                segments.append(.plainChunk(id: "p:\(paraOffset):\(i)", text: String(chars[i..<j])))
                i = j
            } else {
                segments.append(.plainChunk(id: "p:\(paraOffset):\(i)", text: String(ch)))
                i += 1
            }
        }
    }
}

private struct EditorialRubyTokenView: View {
    let match: SparseMatch
    let theme: PaperTheme
    let fontSize: Double
    let subtleItalicEnabled: Bool
    let hintStyle: HintStyle
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(spacing: 1) {
                if hintStyle.showHint {
                    Text(match.rule.source)
                        .font(.system(size: max(9.5, fontSize * 0.50), weight: .regular))
                        .foregroundStyle(theme.textColor.opacity(hintStyle.hintAlpha))
                        .lineLimit(1)
                }

                Text(" \(match.rule.target) ")
                    .font(.system(size: fontSize, weight: .regular, design: .serif))
                    .foregroundStyle(theme.textColor)
                    .modifier(EditorialItalicEffect(degrees: subtleItalicEnabled ? -6.0 : 0.0))
                    .overlay(alignment: .bottom) {
                        if hintStyle.showHint && hintStyle.underlineAlpha > 0 {
                            Rectangle()
                                .fill(theme.textColor.opacity(hintStyle.underlineAlpha))
                                .frame(height: 0.75)
                                .padding(.horizontal, 3)
                        }
                    }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(match.rule.target)，释义 \(match.rule.meaning)")
    }
}

// MARK: - HUD Chrome, Non-Blocking Receipt & Lookup Card

private struct ReaderHudChrome: View {
    let title: String
    let pageIndex: Int
    let pageCount: Int
    let theme: PaperTheme
    let onBack: () -> Void
    let onOpenStyle: () -> Void
    let onShowReceiptPreview: () -> Void
    let onSeekPage: (Int) -> Void

    var body: some View {
        VStack {
            // Top bar: direct hudBack exit to bookshelf
            HStack(spacing: 12) {
                Button(action: onBack) {
                    Label("书架", systemImage: "chevron.left")
                        .font(.subheadline.weight(.medium))
                }
                Spacer()
                Text(title)
                    .font(.subheadline.weight(.medium))
                    .lineLimit(1)
                Spacer()
                Button(action: onShowReceiptPreview) {
                    Image(systemName: "doc.plaintext")
                }
                .accessibilityLabel("查看非阻塞阅读小票")
            }
            .foregroundStyle(theme.textColor)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(theme.cardColor.opacity(0.96))

            Spacer()

            // Bottom bar
            VStack(spacing: 10) {
                HStack {
                    Text("第 \(pageIndex + 1) / \(pageCount) 页")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(theme.textColor.opacity(0.75))
                    Spacer()
                    Button {
                        onOpenStyle()
                    } label: {
                        Label("排印与护眼", systemImage: "textformat.size")
                            .font(.subheadline.weight(.medium))
                    }
                }

                if pageCount > 1 {
                    Slider(
                        value: Binding(
                            get: { Double(pageIndex) },
                            set: { onSeekPage(Int($0.rounded())) }
                        ),
                        in: 0...Double(pageCount - 1),
                        step: 1
                    )
                    .tint(theme.accentColor)
                }
            }
            .foregroundStyle(theme.textColor)
            .padding(.horizontal, 18)
            .padding(.vertical, 14)
            .background(theme.cardColor.opacity(0.96))
        }
    }
}

private struct NonBlockingReceiptRibbon: View {
    let receipt: ReadingReceipt
    let theme: PaperTheme
    let onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text("\(receipt.headline) · \(receipt.hanziCount) 字")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(theme.textColor)
                Text("继续翻页即可自动收起，绝不打断阅读")
                    .font(.caption2)
                    .foregroundStyle(theme.textColor.opacity(0.65))
            }
            Spacer()
            Button("继续读", action: onDismiss)
                .font(.caption.weight(.medium))
                .foregroundStyle(theme.accentColor)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(theme.cardColor.opacity(0.96))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(theme.borderColor, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

private struct InlineLookupCard: View {
    let match: SparseMatch
    let cardState: FsrsCardState
    let ipaText: String
    let accentLabel: String
    let theme: PaperTheme
    let ttsWarning: String?
    let onSpeak: () -> Void
    let onDeferAsTooEasy: () -> Void
    let onRestoreActive: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(match.rule.target)
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(theme.textColor)
                Text(ipaText)
                    .font(.caption)
                    .foregroundStyle(theme.textColor.opacity(0.68))
                Text(match.rule.tier.shortCode)
                    .font(.caption2.weight(.medium))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(theme.accentColor.opacity(0.14))
                    .foregroundStyle(theme.accentColor)
                    .clipShape(Capsule())
                Spacer()
                Button(action: onSpeak) {
                    Label(accentLabel, systemImage: "speaker.wave.2")
                        .font(.caption.weight(.medium))
                }
                .foregroundStyle(theme.accentColor)
                Button(action: onDismiss) {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(theme.textColor.opacity(0.45))
                }
            }

            Text("\(match.rule.pos) \(match.rule.meaning)")
                .font(.subheadline)
                .foregroundStyle(theme.textColor)

            if let ttsWarning {
                Text(ttsWarning)
                    .font(.caption2)
                    .foregroundStyle(.orange)
            }

            HStack {
                Text(
                    cardState.stabilityDays > 0
                        ? String(format: "FSRS-5 稳定度 %.1f 天", cardState.stabilityDays)
                        : "首次邂逅 · 未进入长休眠"
                )
                .font(.caption2)
                .foregroundStyle(theme.textColor.opacity(0.60))

                Spacer()

                if cardState.status == .dormant {
                    Button("恢复出现", action: onRestoreActive)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(theme.accentColor)
                } else {
                    Button("太简单 · 暂缓复现", action: onDeferAsTooEasy)
                        .font(.footnote.weight(.medium))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(theme.accentColor.opacity(0.14))
                        .foregroundStyle(theme.accentColor)
                        .clipShape(Capsule())
                }
            }
        }
        .padding(16)
        .background(theme.cardColor)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(theme.borderColor, lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .shadow(color: Color.black.opacity(0.12), radius: 10, y: 4)
    }
}

// MARK: - Style & Pure Color-Temperature Eye-Care Sheet

private struct ReaderStyleAndEyeCareSheet: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("纸感底色") {
                    HStack(spacing: 10) {
                        ForEach(PaperTheme.allCases) { option in
                            Button {
                                store.paperTheme = option
                            } label: {
                                Text(option.label)
                                    .font(.footnote.weight(.medium))
                                    .lineLimit(1)
                                    .frame(minWidth: 68)
                                    .padding(.vertical, 8)
                                    .background(
                                        store.paperTheme == option
                                            ? store.paperTheme.accentColor.opacity(0.18)
                                            : Color.secondary.opacity(0.10)
                                    )
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                Section("编辑排印") {
                    Stepper(value: $store.fontSize, in: 15...28, step: 1) {
                        Text("字号：\(Int(store.fontSize)) pt（重排保锚点）")
                    }
                    Toggle("微斜体（-6° 克制排印）", isOn: $store.subtleItalicEnabled)
                    Toggle("轻声小字注音（无彩色胶囊框）", isOn: $store.rubyHintsEnabled)
                    Picker("发音口音（严格隔离）", selection: $store.preferredAccent) {
                        Text("美式英语 en-US").tag("en-US")
                        Text("英式英语 en-GB").tag("en-GB")
                    }
                }

                Section {
                    Toggle("纯色温护眼（6500K → 2700K）", isOn: $store.eyeCareEnabled)

                    if store.eyeCareEnabled {
                        HStack(spacing: 8) {
                            ForEach(EyeCareColorTemp.Preset.allCases) { preset in
                                Button {
                                    store.eyeCareKelvin = preset.kelvin
                                } label: {
                                    Text("\(preset.label) \(preset.kelvin)K")
                                        .font(.caption2.weight(.medium))
                                        .lineLimit(1)
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 6)
                                        .background(
                                            abs(store.eyeCareKelvin - preset.kelvin) <= 150
                                                ? store.paperTheme.accentColor.opacity(0.18)
                                                : Color.secondary.opacity(0.10)
                                        )
                                        .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                Text("当前色温")
                                Spacer()
                                Text("\(store.eyeCareKelvin) K")
                                    .monospacedDigit()
                            }
                            Slider(
                                value: Binding(
                                    get: { Double(store.eyeCareKelvin) },
                                    set: { store.eyeCareKelvin = EyeCareColorTemp.clampKelvin(Int($0.rounded())) }
                                ),
                                in: Double(EyeCareColorTemp.minKelvin)...Double(EyeCareColorTemp.maxKelvin),
                                step: 50
                            )
                        }
                    }
                } header: {
                    Text("纯色温护眼")
                } footer: {
                    Text("采用乘法色温矩阵：OLED 纯黑 #000000 零灰雾，不修改系统亮度；<= 3500K 自动进入夜间静音。")
                }
            }
            .navigationTitle("排印与护眼")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
