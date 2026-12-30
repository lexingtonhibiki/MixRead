import MixReadCore
import SwiftUI

/// Production MixRead v3 Reader View aligned 1:1 with the Lean 4 formal contracts:
/// - Single mutually exclusive `ReaderOverlayState` driven purely via `ReaderOverlayFsm.reduce`
///   (`ReaderOverlayFsm.lean`: mutual exclusion, non-blocking receipt, direct `hudBack`, race-safe AI updates)
/// - Subtle editorial italic (`-6°` shear) + understated small ruby annotation (ZERO loud blue pills)
/// - Pure color-temperature eye-care overlay (`6500K -> 2700K`, multiplicative OLED true-black safe)
/// - Strict `AVSpeechSynthesizer` `en-US` / `en-GB` isolation
/// - Optional offline-first `MixReadAiGateway` contextual explanation with local PII redaction
/// - `RelayoutAnchorPreservation` via `anchorCharOffset` (NEVER jumps back to page 0 on relayout)
/// - In-reader「太简单 · 暂缓复现」finite dormancy (`30...365` days) with automatic expiry wake-up
public struct ReaderView: View {
    @EnvironmentObject private var store: MixReadAppStore

    public let bookId: String
    public let onExitToBookshelf: () -> Void

    @State private var pages: [PageSpan] = []
    @State private var currentPageIndex: Int = 0
    @State private var anchorCharOffset: Int = 0
    @State private var viewportSize: CGSize = CGSize(width: 390, height: 700)

    /// Single mutually exclusive overlay state machine replacing all separate overlay booleans.
    @State private var overlayState: ReaderOverlayState = .cleanReading
    @State private var statusBarHidden: Bool = true
    @State private var lookupSequence: Int = 0
    @State private var toastMessage: String?

    @State private var sessionTracker = ReadingSessionTracker()
    @State private var eyeRestState = EyeRestState()
    @State private var pageEnteredAt: Date = Date()

    public init(bookId: String, onExitToBookshelf: @escaping () -> Void) {
        self.bookId = bookId
        self.onExitToBookshelf = onExitToBookshelf
    }

    private enum ActiveReaderSheet: String, Identifiable {
        case styleSheet
        case tocSheet
        case mixReadSheet
        case lightReview

        var id: String { rawValue }
    }

    private var activeSheetBinding: Binding<ActiveReaderSheet?> {
        Binding(
            get: {
                switch overlayState {
                case .styleSheet: return .styleSheet
                case .tocSheet: return .tocSheet
                case .mixReadSheet: return .mixReadSheet
                case .lightReview: return .lightReview
                case .cleanReading, .hudVisible, .wordLookup, .readingReceipt, .eyeRestInterstitial:
                    return nil
                }
            },
            set: { newValue in
                if newValue == nil {
                    switch overlayState {
                    case .styleSheet, .tocSheet, .mixReadSheet, .lightReview:
                        dispatchOverlay(.dismiss)
                    case .cleanReading, .hudVisible, .wordLookup, .readingReceipt, .eyeRestInterstitial:
                        break
                    }
                }
            }
        )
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
        return "\(store.fontSize)-\(store.subtleItalicEnabled)-\(store.rubyHintsEnabled)-\(store.vocabFloorTier.rawValue)-\(store.densityCapPerPage)-\(store.minGapChars)-\(Int(viewportSize.width))x\(Int(viewportSize.height))-\(excludedHash)"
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
                            handleTokenTap(match)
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
                                _ = sessionTracker.send(.swipe)
                                dispatchOverlay(.swipeAction)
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
                    store.wakeExpiredDormantWords()
                    initializeBookAnchor()
                    recomputePaginationPreservingAnchor()
                    syncEyeRestConfig()
                    pageEnteredAt = Date()
                }
                .onChange(of: proxy.size) { newSize in
                    viewportSize = newSize
                    recomputePaginationPreservingAnchor()
                }
            }

            // Quiet review invitation banner — strictly permitted ONLY in `.cleanReading`
            // (`ReaderOverlayFsm.lean`: `invitation_banner_only_in_clean_reading`)
            if sessionTracker.state == .invited && ReaderOverlayFsm.canShowInvitationBanner(overlayState) {
                VStack {
                    Spacer()
                    QuietReviewInvitationBanner(
                        theme: store.paperTheme,
                        onAccept: {
                            _ = sessionTracker.send(.acceptInvite)
                            dispatchOverlay(.openReview)
                        },
                        onSkip: {
                            if let book {
                                commitCurrentPageDwell()
                                let receipt = sessionTracker.makeReceipt(
                                    bookTitle: book.title,
                                    chapterTitle: "第 \(currentPageIndex + 1) 页",
                                    nowMillis: store.currentMillis()
                                )
                                _ = sessionTracker.send(.skip)
                                dispatchOverlay(.showReceipt(receipt))
                            }
                        }
                    )
                    .padding(.horizontal, 16)
                    .padding(.bottom, 20)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            // Mutually exclusive inline overlays driven strictly by `overlayState`
            switch overlayState {
            case .readingReceipt(let receipt):
                VStack {
                    Spacer()
                    NonBlockingReceiptRibbon(receipt: receipt, theme: store.paperTheme) {
                        dispatchOverlay(.dismiss)
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 20)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))

            case .hudVisible:
                ReaderHudChrome(
                    title: book?.title ?? "",
                    pageIndex: currentPageIndex,
                    pageCount: max(1, pages.count),
                    theme: store.paperTheme,
                    onBack: { dispatchOverlay(.hudBack) },
                    onOpenToc: { dispatchOverlay(.openToc) },
                    onOpenMixRead: { dispatchOverlay(.openMixRead) },
                    onOpenStyle: { dispatchOverlay(.openStyle) },
                    onShowReceiptPreview: {
                        if let book {
                            commitCurrentPageDwell()
                            let receipt = sessionTracker.makeReceipt(
                                bookTitle: book.title,
                                chapterTitle: "第 \(currentPageIndex + 1) 页",
                                nowMillis: store.currentMillis()
                            )
                            sessionTracker.presentReceipt()
                            dispatchOverlay(.showReceipt(receipt))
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

            case .wordLookup(let payload, let aiState):
                VStack {
                    Spacer()
                    InlineLookupCard(
                        payload: payload,
                        aiState: aiState,
                        isAiConfigured: store.aiConfig.isConfigured,
                        cardState: store.wordStates[payload.match.rule.id] ?? FsrsCardState(),
                        ipaText: store.displayIPA(for: payload.match.rule),
                        accentLabel: store.preferredAccent,
                        theme: store.paperTheme,
                        ttsWarning: store.tts.lastWarning,
                        onSpeak: {
                            store.tts.speak(
                                text: payload.match.rule.target,
                                locale: store.preferredAccent,
                                quietMode: store.isNightQuietActive,
                                userInitiated: true
                            )
                        },
                        onRequestAiExplain: {
                            requestAiExplain(for: payload)
                        },
                        onOpenAiSettings: {
                            dispatchOverlay(.openMixRead)
                        },
                        onDeferAsTooEasy: {
                            let days = store.deferWordAsTooEasy(wordId: payload.match.rule.id)
                            dispatchOverlay(.dismiss)
                            recomputePaginationPreservingAnchor()
                            showTransientToast("已暂缓 \(days) 天，遗忘前再轻检")
                        },
                        onRestoreActive: {
                            store.restoreWordActive(wordId: payload.match.rule.id)
                            dispatchOverlay(.dismiss)
                            recomputePaginationPreservingAnchor()
                            showTransientToast("已恢复出现，记忆进度已保留")
                        },
                        onDismiss: {
                            dispatchOverlay(.dismiss)
                        }
                    )
                    .padding(14)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))

            case .eyeRestInterstitial(let currentRest):
                EyeRestInterstitialView(
                    eyeRestState: currentRest,
                    theme: store.paperTheme,
                    todayReadMinutes: max(1, Int((sessionTracker.effectiveSeconds / 60.0).rounded())),
                    encounteredWords: sessionTracker.encounteredTargets.count,
                    onStartRest: {
                        let started = EyeRestReminderFsm.onStartRest(currentRest, allowManualFromIdle: true)
                        eyeRestState = started
                        dispatchOverlay(.updateEyeRest(started))
                    },
                    onSkip: {
                        let skipped = EyeRestReminderFsm.onSkip(currentRest)
                        eyeRestState = skipped
                        store.eyeRestSkipsToday = skipped.skipsToday
                        dispatchOverlay(.dismiss)
                    },
                    onResume: {
                        let resumed = EyeRestReminderFsm.onResumeAfterEncouragement(currentRest)
                        eyeRestState = resumed
                        dispatchOverlay(.dismiss)
                    }
                )
                .transition(.opacity)

            case .cleanReading, .lightReview, .styleSheet, .tocSheet, .mixReadSheet:
                EmptyView()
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
        .readerStatusBarHidden(statusBarHidden)
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                guard !Task.isCancelled else { break }
                handleOneSecondEyeRestTick()
            }
        }
        .onChange(of: store.eyeRestIntervalMinutes) { _ in
            syncEyeRestConfig()
        }
        .onChange(of: relayoutSignature) { _ in
            recomputePaginationPreservingAnchor()
        }
        .sheet(item: activeSheetBinding) { sheet in
            switch sheet {
            case .styleSheet:
                ReaderStyleAndEyeCareSheet(
                    onTriggerEyeRestNow: {
                        let started = EyeRestReminderFsm.onStartRest(
                            EyeRestState(
                                phase: .pendingAtBoundary,
                                elapsedReadSeconds: 0,
                                intervalSeconds: max(60, store.eyeRestIntervalMinutes * 60),
                                restDurationSeconds: store.eyeRestDurationSeconds,
                                skipsToday: store.eyeRestSkipsToday,
                                tipIndex: eyeRestState.tipIndex
                            )
                        )
                        eyeRestState = started
                        dispatchOverlay(.dismiss)
                        dispatchOverlay(.openEyeRest(started))
                    }
                )
                .environmentObject(store)
            case .tocSheet:
                ReaderTocSheet(
                    bookTitle: book?.title ?? "",
                    pages: pages,
                    currentPageIndex: currentPageIndex,
                    onSelectPage: { targetIdx in
                        let clamped = min(max(0, targetIdx), max(0, pages.count - 1))
                        currentPageIndex = clamped
                        if clamped < pages.count {
                            anchorCharOffset = pages[clamped].start
                            store.updateBookAnchor(bookId: bookId, anchorCharOffset: anchorCharOffset)
                        }
                        dispatchOverlay(.dismiss)
                    }
                )
            case .mixReadSheet:
                ReaderMixReadControlSheet()
                    .environmentObject(store)
            case .lightReview:
                ReaderLightReviewSheet(onClose: {
                    dispatchOverlay(.dismiss)
                })
                .environmentObject(store)
            }
        }
    }

    // MARK: - Single Overlay FSM Dispatch & AI Context Hook

    private func dispatchOverlay(_ event: ReaderOverlayEvent) {
        let transition = ReaderOverlayFsm.reduce(overlayState, event)
        withAnimation(.easeInOut(duration: 0.18)) {
            overlayState = transition.state
        }
        applyOverlayEffect(transition.effect)
    }

    private func applyOverlayEffect(_ effect: OverlayEffect) {
        switch effect {
        case .none:
            break
        case .exitToBookshelf:
            exitDirectlyToBookshelf()
        case .dismissReceiptTracker:
            if sessionTracker.state == .receipt {
                _ = sessionTracker.send(.skip)
            }
        case .clearTokenSelection:
            break
        case .showSystemBars:
            statusBarHidden = false
        case .hideSystemBars:
            statusBarHidden = true
        }
    }

    private func handleTokenTap(_ match: SparseMatch) {
        lookupSequence += 1
        let sentence = extractContextSentence(in: currentPageText, around: match.span)
        let payload = WordLookupPayload(
            tokenId: "\(anchorCharOffset):\(match.id):\(lookupSequence)",
            match: match,
            sentence: sentence
        )
        _ = sessionTracker.send(.tokenTap)
        dispatchOverlay(.tapToken(payload))
        store.tts.speak(
            text: match.rule.target,
            locale: store.preferredAccent,
            quietMode: store.isNightQuietActive,
            userInitiated: false
        )
    }

    private func requestAiExplain(for payload: WordLookupPayload) {
        let tokenId = payload.tokenId
        let config = store.aiConfig
        let contextSentence = payload.sentence.isEmpty ? payload.match.rule.sampleSentence : payload.sentence

        dispatchOverlay(.updateLookupAi(tokenId: tokenId, state: .loading))

        Task { @MainActor in
            let nextAiState = await store.aiGateway.explainWordInContext(
                word: payload.match.rule.target,
                source: payload.match.rule.source,
                sentence: contextSentence,
                config: config
            )
            // Race-safe: `ReaderOverlayFsm.reduce` drops stale responses if the card was closed or replaced.
            dispatchOverlay(.updateLookupAi(tokenId: tokenId, state: nextAiState))
        }
    }

    private func extractContextSentence(in pageText: String, around span: TextSpan) -> String {
        let chars = Array(pageText)
        guard !chars.isEmpty else { return "" }
        let safeStart = min(max(0, span.start), chars.count - 1)
        let safeStop = min(max(safeStart + 1, span.stop), chars.count)
        let boundaries: Set<Character> = ["\n", "。", "！", "？", "!", "?", ";", "；"]

        var left = safeStart
        while left > 0 && !boundaries.contains(chars[left - 1]) && (safeStart - left) < 90 {
            left -= 1
        }
        var right = safeStop
        while right < chars.count && !boundaries.contains(chars[right]) && (right - safeStop) < 90 {
            right += 1
        }
        if right < chars.count && boundaries.contains(chars[right]) && chars[right] != "\n" {
            right += 1
        }
        return String(chars[left..<right]).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - Relayout Anchor Preservation & Page Turn Helpers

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
        if case .wordLookup = overlayState {
            dispatchOverlay(.tapCenter)
            return
        }
        let leftZone = width * 0.28
        let rightZone = width * 0.72
        if point.x < leftZone {
            _ = sessionTracker.send(.pageTurn)
            dispatchOverlay(.pageTurn)
            turnPage(delta: -1)
        } else if point.x > rightZone {
            _ = sessionTracker.send(.pageTurn)
            dispatchOverlay(.pageTurn)
            turnPage(delta: 1)
        } else {
            _ = sessionTracker.send(.blankTap)
            dispatchOverlay(.tapCenter)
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

        // Natural page boundary trigger (`EyeRestFsm.lean`: `page_boundary_triggers_rest_only_when_pending`)
        if store.eyeRestEnabled && eyeRestState.phase == .pendingAtBoundary {
            let triggered = EyeRestReminderFsm.onPageBoundary(eyeRestState)
            eyeRestState = triggered
            dispatchOverlay(.openEyeRest(triggered))
        }
    }

    private func syncEyeRestConfig() {
        let intervalSec = max(60, store.eyeRestIntervalMinutes * 60)
        if eyeRestState.phase == .idle {
            eyeRestState = EyeRestState(
                phase: .idle,
                elapsedReadSeconds: eyeRestState.elapsedReadSeconds,
                intervalSeconds: intervalSec,
                restDurationSeconds: store.eyeRestDurationSeconds,
                skipsToday: store.eyeRestSkipsToday,
                tipIndex: eyeRestState.tipIndex
            )
        }
    }

    @MainActor
    private func handleOneSecondEyeRestTick() {
        switch overlayState {
        case .cleanReading:
            eyeRestState = EyeRestReminderFsm.onReadTick(
                eyeRestState,
                deltaSeconds: 1,
                enabled: store.eyeRestEnabled
            )
        case .eyeRestInterstitial(let currentRest):
            if case .resting = currentRest.phase {
                let nextRest = EyeRestReminderFsm.onRestTick(currentRest)
                eyeRestState = nextRest
                dispatchOverlay(.updateEyeRest(nextRest))
            }
        case .hudVisible, .wordLookup, .lightReview, .readingReceipt, .styleSheet, .tocSheet, .mixReadSheet:
            break
        }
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

    /// Formal invariant (`hud_back_always_exits_to_bookshelf`): HUD back ALWAYS exits straight to bookshelf.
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

private extension View {
    @ViewBuilder
    func readerStatusBarHidden(_ hidden: Bool) -> some View {
        #if os(iOS)
        self.statusBarHidden(hidden)
        #else
        self
        #endif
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

// MARK: - HUD Chrome, Quiet Invitation, Non-Blocking Receipt & Lookup Card

private struct ReaderHudChrome: View {
    let title: String
    let pageIndex: Int
    let pageCount: Int
    let theme: PaperTheme
    let onBack: () -> Void
    let onOpenToc: () -> Void
    let onOpenMixRead: () -> Void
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
                HStack(spacing: 16) {
                    Text("第 \(pageIndex + 1) / \(pageCount) 页")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(theme.textColor.opacity(0.75))
                    Spacer()
                    Button(action: onOpenToc) {
                        Label("目录", systemImage: "list.bullet")
                            .font(.caption.weight(.medium))
                    }
                    Button(action: onOpenMixRead) {
                        Label("词频与 AI", systemImage: "slider.horizontal.3")
                            .font(.caption.weight(.medium))
                    }
                    Button(action: onOpenStyle) {
                        Label("排印护眼", systemImage: "textformat.size")
                            .font(.caption.weight(.medium))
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

private struct QuietReviewInvitationBanner: View {
    let theme: PaperTheme
    let onAccept: () -> Void
    let onSkip: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("本段阅读已积累数个新邂逅词")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(theme.textColor)
                Text("可做 1 分钟轻复盘，或继续无打扰阅读")
                    .font(.caption2)
                    .foregroundStyle(theme.textColor.opacity(0.65))
            }
            Spacer()
            Button("跳过", action: onSkip)
                .font(.caption)
                .foregroundStyle(theme.textColor.opacity(0.65))
            Button("轻复盘", action: onAccept)
                .font(.caption.weight(.semibold))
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
    let payload: WordLookupPayload
    let aiState: AiLookupState
    let isAiConfigured: Bool
    let cardState: FsrsCardState
    let ipaText: String
    let accentLabel: String
    let theme: PaperTheme
    let ttsWarning: String?
    let onSpeak: () -> Void
    let onRequestAiExplain: () -> Void
    let onOpenAiSettings: () -> Void
    let onDeferAsTooEasy: () -> Void
    let onRestoreActive: () -> Void
    let onDismiss: () -> Void

    private var match: SparseMatch { payload.match }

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

            // Optional offline-first AI contextual explanation section (BYOK / local Ollama)
            aiContextualSection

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

    @ViewBuilder
    private var aiContextualSection: some View {
        switch aiState {
        case .idle:
            HStack(spacing: 8) {
                Button(action: onRequestAiExplain) {
                    Label("AI 语境精讲", systemImage: "sparkles")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(theme.accentColor)
                }
                .buttonStyle(.plain)

                if !isAiConfigured {
                    Text("默认离线 · 可选 BYOK")
                        .font(.caption2)
                        .foregroundStyle(theme.textColor.opacity(0.45))
                }
            }

        case .loading:
            HStack(spacing: 8) {
                ProgressView()
                    .scaleEffect(0.75)
                Text("正在结合上下文分析…")
                    .font(.caption)
                    .foregroundStyle(theme.textColor.opacity(0.68))
            }
            .padding(.vertical, 2)

        case .ready(let explain):
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    Text("语境精讲")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(theme.accentColor)
                    if explain.fromCache {
                        Text("缓存")
                            .font(.caption2)
                            .foregroundStyle(theme.textColor.opacity(0.55))
                    }
                    if explain.redactedCount > 0 {
                        Text("已脱敏 \(explain.redactedCount) 处")
                            .font(.caption2)
                            .foregroundStyle(theme.textColor.opacity(0.55))
                    } else if explain.route == .localLoopbackLlm {
                        Text("本机回环")
                            .font(.caption2)
                            .foregroundStyle(theme.textColor.opacity(0.55))
                    }
                }

                Text(explain.contextMeaning)
                    .font(.footnote)
                    .foregroundStyle(theme.textColor.opacity(0.92))

                if !explain.nuance.isEmpty {
                    Text("语感：\(explain.nuance)")
                        .font(.caption)
                        .foregroundStyle(theme.textColor.opacity(0.75))
                }
                if !explain.etymology.isEmpty {
                    Text("词源：\(explain.etymology)")
                        .font(.caption)
                        .foregroundStyle(theme.textColor.opacity(0.70))
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.canvasColor.opacity(0.75))
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

        case .offlineFallback(let message):
            HStack(spacing: 8) {
                Text(message)
                    .font(.caption2)
                    .foregroundStyle(theme.textColor.opacity(0.68))
                    .lineLimit(2)
                Spacer()
                if isAiConfigured {
                    Button("重试", action: onRequestAiExplain)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(theme.accentColor)
                } else {
                    Button("配置 AI", action: onOpenAiSettings)
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(theme.accentColor)
                }
            }
            .padding(.vertical, 2)
        }
    }
}

// MARK: - Modal Reader Sheets (Style, TOC, MixRead + Optional AI, Light Review)

private struct ReaderStyleAndEyeCareSheet: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    let onTriggerEyeRestNow: () -> Void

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

                Section {
                    Toggle("翻页边界护眼小憩提醒", isOn: $store.eyeRestEnabled)
                    if store.eyeRestEnabled {
                        Picker("提醒间隔", selection: $store.eyeRestIntervalMinutes) {
                            Text("15 分钟").tag(15)
                            Text("20 分钟").tag(20)
                            Text("25 分钟（推荐）").tag(25)
                            Text("30 分钟").tag(30)
                            Text("45 分钟").tag(45)
                        }
                    }
                    Button {
                        onTriggerEyeRestNow()
                    } label: {
                        Label("立即小憩 \(store.eyeRestDurationSeconds) 秒", systemImage: "eye")
                    }
                } header: {
                    Text("护眼小憩")
                } footer: {
                    Text("阅读倒计时满后绝不在页中弹窗打断，仅在下次自然翻页时柔和切入 20 秒远眺间页。")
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

private struct ReaderTocSheet: View {
    let bookTitle: String
    let pages: [PageSpan]
    let currentPageIndex: Int
    let onSelectPage: (Int) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(Array(pages.enumerated()), id: \.offset) { idx, span in
                    Button {
                        onSelectPage(idx)
                    } label: {
                        HStack {
                            Text("第 \(idx + 1) 页")
                                .font(.subheadline.weight(idx == currentPageIndex ? .semibold : .regular))
                            Spacer()
                            Text("字符 \(span.start)–\(span.stop)")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle(bookTitle.isEmpty ? "目录与页码" : bookTitle)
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

private struct ReaderMixReadControlSheet: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("稀疏沉浸控制") {
                    Stepper(value: $store.densityCapPerPage, in: 4...24, step: 1) {
                        Text("单页上限：\(store.densityCapPerPage) 词")
                    }
                    Stepper(value: $store.minGapChars, in: 4...20, step: 1) {
                        Text("最小间距：\(store.minGapChars) 字")
                    }
                    Picker("起点分级（可逆过滤）", selection: $store.vocabFloorTier) {
                        ForEach(LexicalTier.allCases, id: \.self) { tier in
                            Text(tier.displayName).tag(tier)
                        }
                    }
                }

                Section {
                    Toggle("启用 AI 语境精讲（可选 BYOK）", isOn: $store.aiConfig.enabled)

                    if store.aiConfig.enabled {
                        Picker("服务商", selection: $store.aiConfig.provider) {
                            ForEach(AiProviderKind.allCases) { provider in
                                Text(provider.displayName).tag(provider)
                            }
                        }

                        TextField(
                            store.aiConfig.provider.defaultBaseURL,
                            text: $store.aiConfig.baseURL
                        )
                        .autocorrectionDisabled(true)
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        #endif

                        if store.aiConfig.provider.requiresApiKey {
                            SecureField("API Key（仅存本机）", text: $store.aiConfig.apiKey)
                                .autocorrectionDisabled(true)
                                #if os(iOS)
                                .textInputAutocapitalization(.never)
                                #endif
                        }

                        TextField(
                            store.aiConfig.provider.defaultModel,
                            text: $store.aiConfig.model
                        )
                        .autocorrectionDisabled(true)
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        #endif
                    }
                } header: {
                    Text("AI 语境助手")
                } footer: {
                    Text("默认完全离线，零网络请求；远程 BYOK 请求自动先经本地 PII 脱敏，本地 Ollama 严格校验回环地址。")
                }
            }
            .navigationTitle("MixRead 控制")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        store.saveAiConfig()
                        dismiss()
                    }
                }
            }
            .onDisappear {
                store.saveAiConfig()
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct ReaderLightReviewSheet: View {
    let onClose: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("本段轻复盘")
                    .font(.headline)
                Spacer()
                Button("返回阅读", action: onClose)
                    .font(.subheadline.weight(.medium))
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)

            Divider()

            StudyQuizView()
        }
        .presentationDetents([.large])
    }
}
