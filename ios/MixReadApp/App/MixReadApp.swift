import AVFoundation
import MixReadCore
import SwiftUI

// MARK: - Editorial Paper Theme Palette

public enum PaperTheme: String, CaseIterable, Identifiable, Codable, Sendable {
    case paperSage = "paper_sage"
    case warmWhite = "warm_white"
    case oledBlack = "oled_black"

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .paperSage: return "纸感绿"
        case .warmWhite: return "暖白"
        case .oledBlack: return "纯黑"
        }
    }

    public var isDark: Bool {
        self == .oledBlack
    }

    public var canvasColor: Color {
        switch self {
        case .paperSage: return Color(red: 0.949, green: 0.961, blue: 0.941) // #F2F5F0
        case .warmWhite: return Color(red: 0.969, green: 0.961, blue: 0.941) // #F7F5F0
        case .oledBlack: return Color.black                                  // #000000
        }
    }

    public var cardColor: Color {
        switch self {
        case .paperSage: return Color(red: 0.980, green: 0.984, blue: 0.976)
        case .warmWhite: return Color(red: 0.992, green: 0.988, blue: 0.976)
        case .oledBlack: return Color(red: 0.085, green: 0.095, blue: 0.090)
        }
    }

    public var textColor: Color {
        switch self {
        case .paperSage: return Color(red: 0.149, green: 0.173, blue: 0.157) // #262C28
        case .warmWhite: return Color(red: 0.188, green: 0.208, blue: 0.184) // #30352F
        case .oledBlack: return Color(red: 0.804, green: 0.804, blue: 0.788) // #CDCDC9
        }
    }

    public var accentColor: Color {
        switch self {
        case .paperSage, .warmWhite:
            return Color(red: 0.227, green: 0.388, blue: 0.318) // #3A6351
        case .oledBlack:
            return Color(red: 0.529, green: 0.749, blue: 0.631) // #87BFA1
        }
    }

    public var borderColor: Color {
        switch self {
        case .paperSage: return Color(red: 0.773, green: 0.812, blue: 0.776)
        case .warmWhite: return Color(red: 0.816, green: 0.800, blue: 0.761)
        case .oledBlack: return Color(red: 0.180, green: 0.200, blue: 0.188)
        }
    }
}

// MARK: - Strict Offline AVSpeechSynthesizer Service (en-US / en-GB Isolation)

/// Local `TtsPort` adapter over Apple's `AVSpeechSynthesizer` enforcing MixRead's strict
/// accent-isolation invariant (`en-GB` NEVER silently falls back to `en-US`).
@MainActor
public final class AVSpeechTtsService: ObservableObject, TtsPort {
    public nonisolated let providerId: String = "apple-avspeech-local"
    public nonisolated let isLocal: Bool = true
    public nonisolated let supportedLocales: [String] = SpeechLocaleIsolation.supportedEnglishAccents

    private let synthesizer = AVSpeechSynthesizer()
    @Published public private(set) var lastWarning: String?

    public init() {}

    /// Speaks `text` using a strictly accent-matched offline `AVSpeechSynthesisVoice`.
    /// When `quietMode == true` and `userInitiated == false`, playback is suppressed cleanly.
    public func speak(
        text: String,
        locale: String,
        rate: Float = AVSpeechUtteranceDefaultSpeechRate,
        quietMode: Bool = false,
        userInitiated: Bool = true
    ) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        if SpeechLocaleIsolation.shouldSuppressSpeech(quietMode: quietMode, userInitiated: userInitiated) {
            return
        }

        guard let voice = resolveStrictVoice(for: locale) else {
            lastWarning = "未找到系统 \(locale) 语音包，已严禁跨口音回退。"
            return
        }

        lastWarning = nil
        if synthesizer.isSpeaking {
            synthesizer.stopSpeaking(at: .immediate)
        }

        let utterance = AVSpeechUtterance(string: trimmed)
        utterance.voice = voice
        utterance.rate = min(AVSpeechUtteranceMaximumSpeechRate, max(AVSpeechUtteranceMinimumSpeechRate, rate))
        synthesizer.speak(utterance)
    }

    public func speak(text: String, locale: String, rate: Float, userInitiated: Bool) async {
        speak(text: text, locale: locale, rate: rate, quietMode: false, userInitiated: userInitiated)
    }

    public func stop() async {
        synthesizer.stopSpeaking(at: .immediate)
    }

    /// Strict BCP-47 matcher: `en-GB` matches ONLY `en-gb` voices and never falls back to `en-US`.
    private func resolveStrictVoice(for requestedLocale: String) -> AVSpeechSynthesisVoice? {
        let matchingVoices = AVSpeechSynthesisVoice.speechVoices().filter { voice in
            SpeechLocaleIsolation.matchesStrictAccent(
                candidateLocale: voice.language,
                requestedLocale: requestedLocale
            )
        }
        if let best = matchingVoices.max(by: { $0.quality.rawValue < $1.quality.rawValue }) {
            return best
        }
        // Fallback to exact system lookup ONLY if its resolved language strictly matches.
        if let direct = AVSpeechSynthesisVoice(language: requestedLocale),
           SpeechLocaleIsolation.matchesStrictAccent(
               candidateLocale: direct.language,
               requestedLocale: requestedLocale
           ) {
            return direct
        }
        return nil
    }
}

// MARK: - Shared App Store

@MainActor
public final class MixReadAppStore: ObservableObject {
    @Published public var books: [StarterBookItem]
    @Published public var lexiconRules: [LexiconRule] = StarterLexicon.rules
    @Published public var wordStates: [String: FsrsCardState]
    @Published public var archivedReceipts: [ReadingReceipt] = []

    // Reader & typography preferences
    @Published public var paperTheme: PaperTheme = .paperSage
    @Published public var fontSize: Double = 19.0
    @Published public var subtleItalicEnabled: Bool = true
    @Published public var rubyHintsEnabled: Bool = true
    @Published public var densityCapPerPage: Int = 14
    @Published public var minGapChars: Int = 8
    @Published public var vocabFloorTier: LexicalTier = .tier1
    @Published public var vocabCeilingTier: LexicalTier = .tier6
    @Published public var enabledPackIds: Set<String> = Set(StarterLexicon.packs.map(\.id))

    // Vocabulary assessment history
    @Published public var lastVocabEstimate: Int = 0
    @Published public var lastVocabCefr: String = ""

    // Eye-care pure color temperature (6500K -> 2700K) & boundary-deferred eye rest
    @Published public var eyeCareEnabled: Bool = false
    @Published public var eyeCareKelvin: Int = 4500
    @Published public var eyeRestEnabled: Bool = true
    @Published public var eyeRestIntervalMinutes: Int = 25
    @Published public var eyeRestDurationSeconds: Int = EyeRestState.defaultRestDurationSeconds
    @Published public var eyeRestSkipsToday: Int = 0

    // Audio preferences (strict en-US / en-GB isolation + independent study quiz switch)
    @Published public var preferredAccent: String = SpeechLocaleIsolation.defaultLocaleTag
    @Published public var quizAutoSpeak: Bool = false

    // Optional BYOK / local-Ollama AI contextual explanation (disabled & empty by default)
    @Published public var aiConfig: MixReadAiConfig

    // v3.3 Native upstream subscriptions, metadata-only pinboard & <= 15 LRU body cache
    @Published public var feedSubscriptions: [FeedSubscription] = []
    @Published public var feedItems: [FeedArticleItem] = []
    @Published public var pinnedDocuments: [PinnedDocument] = []
    @Published public var bodyCache = BoundedBodyCacheOrder(maxCap: BoundedBodyCacheOrder.defaultMaxCap)

    // v3.3 One-tap official update checker (zero manual URL box)
    public let currentAppVersionCode: Int64 = 32674
    public let currentAppVersionName: String = "1.1.4-v3"
    @Published public var updateStatus: UpdateCheckStatus?
    @Published public var isCheckingUpdate: Bool = false

    public let tts = AVSpeechTtsService()
    public let aiGateway = MixReadAiGateway()
    private let defaults = UserDefaults.standard
    private let wordStatesKey = "mixread.v3.wordStates"
    private let booksKey = "mixread.v3.books"
    private let aiConfigKey = "mixread.v3.aiConfig"
    private let feedsKey = "mixread.v33.feeds"
    private let feedItemsKey = "mixread.v33.feedItems"
    private let pinnedDocsKey = "mixread.v33.pinnedDocs"
    private let bodyCacheKey = "mixread.v33.bodyCache"
    private let lastVocabEstimateKey = "mixread.v33.lastVocabEstimate"
    private let lastVocabCefrKey = "mixread.v33.lastVocabCefr"

    public init() {
        if let data = defaults.data(forKey: wordStatesKey),
           let decoded = try? JSONDecoder().decode([String: FsrsCardState].self, from: data) {
            self.wordStates = decoded
        } else {
            self.wordStates = [:]
        }

        if let data = defaults.data(forKey: booksKey),
           let decoded = try? JSONDecoder().decode([StarterBookItem].self, from: data),
           !decoded.isEmpty {
            self.books = decoded
        } else {
            self.books = StarterLexicon.starterBooks
        }

        if let data = defaults.data(forKey: aiConfigKey),
           let decoded = try? JSONDecoder().decode(MixReadAiConfig.self, from: data) {
            self.aiConfig = decoded
        } else {
            self.aiConfig = .disabled
        }

        if let data = defaults.data(forKey: feedsKey),
           let decoded = try? JSONDecoder().decode([FeedSubscription].self, from: data) {
            self.feedSubscriptions = decoded
        }
        if let data = defaults.data(forKey: feedItemsKey),
           let decoded = try? JSONDecoder().decode([FeedArticleItem].self, from: data) {
            self.feedItems = decoded
        }
        if let data = defaults.data(forKey: pinnedDocsKey),
           let decoded = try? JSONDecoder().decode([PinnedDocument].self, from: data) {
            self.pinnedDocuments = decoded
        }
        if let data = defaults.data(forKey: bodyCacheKey),
           let decoded = try? JSONDecoder().decode(BoundedBodyCacheOrder.self, from: data) {
            self.bodyCache = decoded
        }
        self.lastVocabEstimate = defaults.integer(forKey: lastVocabEstimateKey)
        self.lastVocabCefr = defaults.string(forKey: lastVocabCefrKey) ?? ""
    }

    public var isNightQuietActive: Bool {
        eyeCareEnabled && EyeCareColorTemp.isNightQuiet(kelvin: eyeCareKelvin)
    }

    public func currentMillis() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000.0)
    }

    public func rule(for wordId: String) -> LexiconRule? {
        lexiconRules.first(where: { $0.id == wordId })
    }

    /// Computes active excluded word IDs for `SparseMatcher`:
    /// dormant words stay hidden until `Fsrs5Scheduler.shouldWakeDormant` flips true on expiry,
    /// whereas explicit `.userSuppressed` words never auto-wake (`dormant_word_wakes_on_expiry`).
    public func excludedWordIds(nowMillis: Int64? = nil) -> Set<String> {
        let now = nowMillis ?? currentMillis()
        var excluded: Set<String> = []
        for (wordId, state) in wordStates {
            switch state.status {
            case .active:
                continue
            case .dormant:
                if !Fsrs5Scheduler.shouldWakeDormant(state: state, nowMillis: now) {
                    excluded.insert(wordId)
                }
            case .floorExcluded, .userSuppressed:
                excluded.insert(wordId)
            }
        }
        return excluded
    }

    /// Wakes any `.dormant` words whose finite dormancy window has expired back to `.active`,
    /// preserving FSRS history and leaving `.userSuppressed` words strictly untouched.
    @discardableResult
    public func wakeExpiredDormantWords(nowMillis: Int64? = nil) -> Int {
        let now = nowMillis ?? currentMillis()
        var wokenCount = 0
        var updated = wordStates
        for (wordId, state) in wordStates {
            let next = Fsrs5Scheduler.wakeIfDormancyExpired(state: state, nowMillis: now)
            if next != state {
                updated[wordId] = next
                wokenCount += 1
            }
        }
        if wokenCount > 0 {
            wordStates = updated
            persistWordStates()
        }
        return wokenCount
    }

    /// Familiarity stage (`0 = 初见`, `1 = 眼熟`, `2 = 裸读`) derived from FSRS-5 card state.
    public func familiarityStage(for wordId: String, nowMillis: Int64? = nil) -> Int {
        guard let state = wordStates[wordId] else { return 0 }
        let now = nowMillis ?? currentMillis()
        // Dormant words returning after expiry enter Stage 2 bare-read re-check.
        if Fsrs5Scheduler.shouldWakeDormant(state: state, nowMillis: now) {
            return 2
        }
        if state.stabilityDays >= 14.0 || state.reps >= 4 {
            return 2
        }
        if state.stabilityDays >= 3.0 || state.reps >= 1 {
            return 1
        }
        return 0
    }

    public func displayIPA(for rule: LexiconRule) -> String {
        if SpeechLocaleIsolation.normalizeLocaleKey(preferredAccent) == "en-gb",
           let uk = rule.ipaUk, !uk.isEmpty {
            return "\(uk) (UK)"
        }
        return rule.ipaUs
    }

    /// Executes「太简单 · 暂缓复现」via `Fsrs5Scheduler.deferAsTooEasy` (`30...365` days finite dormancy)
    /// and returns remaining dormancy days for subtle toast feedback.
    @discardableResult
    public func deferWordAsTooEasy(wordId: String) -> Int {
        let now = currentMillis()
        let current = wordStates[wordId] ?? FsrsCardState()
        let next = Fsrs5Scheduler.deferAsTooEasy(current: current, nowMillis: now)
        wordStates[wordId] = next
        persistWordStates()
        return Fsrs5Scheduler.dormancyDaysRemaining(state: next, nowMillis: now)
    }

    /// Restores a dormant / excluded word back to `.active` without erasing FSRS history.
    public func restoreWordActive(wordId: String) {
        let now = currentMillis()
        let current = wordStates[wordId] ?? FsrsCardState()
        wordStates[wordId] = Fsrs5Scheduler.restoreActive(current: current, nowMillis: now)
        persistWordStates()
    }

    public func syncWordStates(_ updated: [String: FsrsCardState]) {
        wordStates = updated
        persistWordStates()
    }

    public func importExtractedDocument(_ doc: ExtractedDocument) -> StarterBookItem {
        let item = StarterBookItem(
            id: "web:\(UUID().uuidString)",
            title: doc.title,
            author: doc.author.isEmpty ? doc.siteName : doc.author,
            originName: doc.isWeChatOfficial ? "微信公众号" : doc.siteName,
            isWeChatOfficial: doc.isWeChatOfficial,
            sourceURL: doc.url,
            content: doc.content,
            anchorCharOffset: 0
        )
        books.insert(item, at: 0)
        persistBooks()
        return item
    }

    public func updateBookAnchor(bookId: String, anchorCharOffset: Int) {
        guard let idx = books.firstIndex(where: { $0.id == bookId }) else { return }
        let clamped = min(max(0, anchorCharOffset), max(0, books[idx].content.count - 1))
        if books[idx].anchorCharOffset != clamped {
            books[idx].anchorCharOffset = clamped
            persistBooks()
        }
    }

    public func archiveReceipt(_ receipt: ReadingReceipt) {
        archivedReceipts.insert(receipt, at: 0)
        if archivedReceipts.count > 20 {
            archivedReceipts = Array(archivedReceipts.prefix(20))
        }
    }

    public func dismissReceipt(id: String) {
        archivedReceipts.removeAll { $0.id == id }
    }

    /// Applies recommended `[floorTier...ceilingTier]` from a completed vocabulary assessment.
    public func applyVocabAssessment(_ result: VocabAssessmentResult) {
        vocabFloorTier = LexicalTier.clamped(result.recommendedFloorTier)
        vocabCeilingTier = LexicalTier.clamped(result.recommendedCeilingTier)
        lastVocabEstimate = result.estimatedVocabSize
        lastVocabCefr = result.cefrGrade.code
        defaults.set(lastVocabEstimate, forKey: lastVocabEstimateKey)
        defaults.set(lastVocabCefr, forKey: lastVocabCefrKey)
    }

    /// Saves or refreshes an upstream feed subscription and merges items without duplicates,
    /// preserving existing `isRead` flags (`FeedSubscriptionSafety.lean`: `dedup_merge_preserves_nodup`).
    public func addFeedSubscription(_ parsed: ParsedFeed) {
        let now = currentMillis()
        let sub = FeedSubscription(
            feedUrl: parsed.feedUrl,
            siteUrl: parsed.siteUrl,
            title: parsed.title,
            format: parsed.format,
            lastFetchedAtMillis: now
        )
        if let existingIdx = feedSubscriptions.firstIndex(where: { $0.id == sub.id }) {
            feedSubscriptions[existingIdx] = sub
        } else {
            feedSubscriptions.insert(sub, at: 0)
        }
        feedItems = FeedSubscriptionEngine.mergeFeedItems(existing: feedItems, incoming: parsed.items)
        persistFeeds()
    }

    public func removeFeedSubscription(id: String) {
        feedSubscriptions.removeAll { $0.id == id }
        feedItems.removeAll { $0.feedId == id }
        persistFeeds()
    }

    public func markFeedItemRead(id: String) {
        guard let idx = feedItems.firstIndex(where: { $0.id == id }) else { return }
        if !feedItems[idx].isRead {
            feedItems[idx].isRead = true
            persistFeeds()
        }
    }

    public func pinDocument(
        title: String,
        url: String,
        originName: String,
        isWeChatOfficial: Bool
    ) {
        guard FeedSubscriptionEngine.isSafeFeedUrl(url) else { return }
        let doc = PinnedDocument(
            title: title,
            url: url,
            originName: originName,
            isWeChatOfficial: isWeChatOfficial,
            pinnedAtMillis: currentMillis()
        )
        pinnedDocuments.removeAll { $0.id == doc.id }
        pinnedDocuments.insert(doc, at: 0)
        persistFeeds()
    }

    public func unpinDocument(id: String) {
        pinnedDocuments.removeAll { $0.id == id }
        persistFeeds()
    }

    public func cacheArticleBody(key: String, body: String) {
        bodyCache.put(key: key, body: body)
        if let data = try? JSONEncoder().encode(bodyCache) {
            defaults.set(data, forKey: bodyCacheKey)
        }
    }

    public func openOrUpdateArticleBook(
        id: String,
        title: String,
        author: String,
        originName: String,
        isWeChatOfficial: Bool,
        sourceURL: String?,
        content: String
    ) -> StarterBookItem {
        if let idx = books.firstIndex(where: { $0.id == id }) {
            let existingOffset = books[idx].anchorCharOffset
            let updated = StarterBookItem(
                id: id,
                title: title,
                author: author,
                originName: originName,
                isWeChatOfficial: isWeChatOfficial,
                sourceURL: sourceURL,
                content: content,
                anchorCharOffset: min(existingOffset, max(0, content.count - 1))
            )
            books[idx] = updated
            persistBooks()
            return updated
        }
        let created = StarterBookItem(
            id: id,
            title: title,
            author: author,
            originName: originName,
            isWeChatOfficial: isWeChatOfficial,
            sourceURL: sourceURL,
            content: content,
            anchorCharOffset: 0
        )
        books.insert(created, at: 0)
        persistBooks()
        return created
    }

    /// One-tap official update check strictly targeting `AppUpdateChecker.officialManifestUrl`.
    public func checkForOfficialUpdate() async {
        guard !isCheckingUpdate else { return }
        isCheckingUpdate = true
        defer { isCheckingUpdate = false }
        updateStatus = await AppUpdateChecker.checkOfficialFeed(
            currentVersionCode: currentAppVersionCode,
            currentVersionName: currentAppVersionName
        )
    }

    /// Persists optional BYOK / local-Ollama AI config locally on-device (never logs API key).
    public func saveAiConfig() {
        if let data = try? JSONEncoder().encode(aiConfig) {
            defaults.set(data, forKey: aiConfigKey)
        }
    }

    private func persistFeeds() {
        if let data = try? JSONEncoder().encode(feedSubscriptions) {
            defaults.set(data, forKey: feedsKey)
        }
        if let data = try? JSONEncoder().encode(feedItems) {
            defaults.set(data, forKey: feedItemsKey)
        }
        if let data = try? JSONEncoder().encode(pinnedDocuments) {
            defaults.set(data, forKey: pinnedDocsKey)
        }
    }

    private func persistWordStates() {
        if let data = try? JSONEncoder().encode(wordStates) {
            defaults.set(data, forKey: wordStatesKey)
        }
    }

    private func persistBooks() {
        if let data = try? JSONEncoder().encode(books) {
            defaults.set(data, forKey: booksKey)
        }
    }
}

// MARK: - App Entrypoint

@main
public struct MixReadApp: App {
    @StateObject private var store = MixReadAppStore()

    public init() {}

    public var body: some Scene {
        WindowGroup {
            RootTabView()
                .environmentObject(store)
                .tint(store.paperTheme.accentColor)
        }
    }
}

private struct RootTabView: View {
    @EnvironmentObject private var store: MixReadAppStore

    var body: some View {
        TabView {
            BookshelfView()
                .tabItem {
                    Label("书架", systemImage: "books.vertical")
                }

            FeedSubscriptionsView()
                .tabItem {
                    Label("订阅", systemImage: "dot.radiowaves.up.forward")
                }

            WordpackManagerView()
                .tabItem {
                    Label("词库", systemImage: "character.book.closed")
                }

            StudyQuizView()
                .tabItem {
                    Label("轻测", systemImage: "sparkles.rectangle.stack")
                }
        }
    }
}
