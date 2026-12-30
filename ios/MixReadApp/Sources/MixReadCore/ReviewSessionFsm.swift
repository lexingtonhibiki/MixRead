import Foundation

// MARK: - Reading & Review Invitation FSM (ReviewSessionFsm.lean)

/// Reader session states mirroring `formal/MixReadSpec/MixReadSpec/ReviewSessionFsm.lean`.
public enum SessionState: String, Codable, Sendable, Equatable {
    case reading
    case quietPending
    case invited
    case reviewing
    case receipt
    case exitedToBookshelf
}

/// Reader & review interaction events mirroring `ReviewSessionFsm.lean`.
public enum SessionEvent: String, Codable, Sendable, Equatable, CaseIterable {
    case pageTurn
    case blankTap
    case tokenTap
    case swipe
    case volumeKey
    case hudBack
    case acceptInvite
    case skip
    case missAnswer
    case hitAnswer
    case completeReview
    case exitToBookshelf
    case thresholdReached
    case nightThresholdReached
}

/// Deterministic, side-effect-free transition rules enforcing:
/// - `receipt_non_blocking_universal`: ANY navigation or reading event immediately dismisses `.receipt` -> `.reading`.
/// - `hud_back_exits_to_bookshelf`: `.hudBack` ALWAYS exits directly to `.exitedToBookshelf` without modal gates.
public enum ReviewSessionFsm {
    /// Returns `true` for the 5 core reading/navigation gestures that a receipt may NEVER block.
    public static func isNavOrReadingEvent(_ event: SessionEvent) -> Bool {
        switch event {
        case .pageTurn, .blankTap, .tokenTap, .swipe, .volumeKey:
            return true
        case .hudBack, .acceptInvite, .skip, .missAnswer, .hitAnswer,
             .completeReview, .exitToBookshelf, .thresholdReached, .nightThresholdReached:
            return false
        }
    }

    public static func stepState(_ state: SessionState, event: SessionEvent) -> SessionState {
        // Universal invariant: HUD back and explicit bookshelf exit always succeed immediately.
        if event == .hudBack || event == .exitToBookshelf {
            return .exitedToBookshelf
        }

        switch state {
        case .reading:
            switch event {
            case .thresholdReached:
                return .invited
            case .nightThresholdReached:
                return .quietPending
            default:
                return .reading
            }

        case .quietPending:
            // Late-night quiet mode stays silent inside the reader until exit to bookshelf.
            return .quietPending

        case .invited:
            switch event {
            case .acceptInvite:
                return .reviewing
            case .skip:
                return .receipt
            case .pageTurn, .blankTap, .tokenTap, .swipe, .volumeKey:
                // Reading interaction gracefully dismisses the ribbon without blocking or penalizing.
                return .reading
            default:
                return .invited
            }

        case .reviewing:
            switch event {
            case .completeReview, .skip:
                return .receipt
            case .missAnswer, .hitAnswer:
                return .reviewing
            default:
                return .reviewing
            }

        case .receipt:
            // Formal theorem `receipt_non_blocking_universal`:
            // Every reading/navigation event transitions out of `.receipt` immediately.
            if isNavOrReadingEvent(event) || event == .skip {
                return .reading
            }
            return .receipt

        case .exitedToBookshelf:
            return .exitedToBookshelf
        }
    }
}

// MARK: - Non-Blocking Reading Receipt & Dwell Tracker

/// Calm reading summary card ("阅读小票") shown non-blockingly or archived on the bookshelf.
public struct ReadingReceipt: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let bookTitle: String
    public let chapterTitle: String
    public let effectiveMinutes: Int
    public let hanziCount: Int
    public let encounteredTargets: [String]
    public let newFamiliarCount: Int
    public let isNightQuiet: Bool
    public let createdAtMillis: Int64

    public init(
        id: String,
        bookTitle: String,
        chapterTitle: String,
        effectiveMinutes: Int,
        hanziCount: Int,
        encounteredTargets: [String],
        newFamiliarCount: Int,
        isNightQuiet: Bool,
        createdAtMillis: Int64
    ) {
        self.id = id
        self.bookTitle = bookTitle
        self.chapterTitle = chapterTitle
        self.effectiveMinutes = max(0, effectiveMinutes)
        self.hanziCount = max(0, hanziCount)
        self.encounteredTargets = encounteredTargets
        self.newFamiliarCount = max(0, newFamiliarCount)
        self.isNightQuiet = isNightQuiet
        self.createdAtMillis = createdAtMillis
    }

    public var headline: String {
        isNightQuiet ? "今夜阅读小结" : "本段阅读小票"
    }
}

/// Foreground reading dwell accumulator (ignores quick flips `< 4s` and backgrounded durations).
public struct ReadingSessionTracker: Equatable, Sendable {
    public let minDwellSeconds: Double
    public let reviewThresholdMinutes: Int

    public private(set) var state: SessionState = .reading
    public private(set) var effectiveSeconds: Double = 0.0
    public private(set) var hanziCount: Int = 0
    public private(set) var encounteredTargets: [String] = []
    public private(set) var newFamiliarCount: Int = 0
    public private(set) var isInBackground: Bool = false

    public init(minDwellSeconds: Double = 4.0, reviewThresholdMinutes: Int = 30) {
        self.minDwellSeconds = max(1.0, minDwellSeconds)
        self.reviewThresholdMinutes = max(5, min(60, reviewThresholdMinutes))
    }

    public mutating func setBackground(_ backgrounded: Bool) {
        isInBackground = backgrounded
    }

    public mutating func recordPageDwell(
        seconds: Double,
        hanzi: Int,
        encountered: [String],
        eyeCareKelvin: Int
    ) {
        guard !isInBackground, seconds.isFinite, seconds >= minDwellSeconds else { return }
        effectiveSeconds += seconds
        hanziCount += max(0, hanzi)
        for word in encountered where !word.isEmpty && !encounteredTargets.contains(word) {
            if encounteredTargets.count < 64 {
                encounteredTargets.append(word)
            }
        }

        let thresholdSeconds = Double(reviewThresholdMinutes) * 60.0
        if state == .reading && effectiveSeconds >= thresholdSeconds && !encounteredTargets.isEmpty {
            let nightQuiet = EyeCareColorTemp.isNightQuiet(kelvin: eyeCareKelvin)
            state = ReviewSessionFsm.stepState(
                state,
                event: nightQuiet ? .nightThresholdReached : .thresholdReached
            )
        }
    }

    @discardableResult
    public mutating func send(_ event: SessionEvent) -> SessionState {
        state = ReviewSessionFsm.stepState(state, event: event)
        return state
    }

    /// Transitions cleanly into the non-blocking `.receipt` ribbon state (which any reading or
    /// navigation gesture immediately dismisses via `receipt_non_blocking_universal`).
    public mutating func presentReceipt() {
        if state == .reading {
            state = ReviewSessionFsm.stepState(state, event: .thresholdReached)
        }
        if state == .invited || state == .reviewing {
            state = ReviewSessionFsm.stepState(state, event: .skip)
        }
    }

    public func makeReceipt(
        bookTitle: String,
        chapterTitle: String,
        nowMillis: Int64
    ) -> ReadingReceipt {
        ReadingReceipt(
            id: "receipt-\(nowMillis)-\(hanziCount)",
            bookTitle: bookTitle,
            chapterTitle: chapterTitle,
            effectiveMinutes: max(1, Int((effectiveSeconds / 60.0).rounded())),
            hanziCount: hanziCount,
            encounteredTargets: Array(encounteredTargets.prefix(8)),
            newFamiliarCount: newFamiliarCount,
            isNightQuiet: state == .quietPending,
            createdAtMillis: nowMillis
        )
    }
}

// MARK: - Capped +1 Reinforcement Study Quiz Queue (ReviewSessionFsm.lean)

/// One of the 4 multiple-choice options on a study quiz card.
public struct QuizOption: Identifiable, Equatable, Hashable, Sendable {
    public let id: String
    public let label: String
    public let isCorrect: Bool

    public init(id: String, label: String, isCorrect: Bool) {
        self.id = id
        self.label = label
        self.isCorrect = isCorrect
    }
}

/// Voluntary study quiz card supporting in-place reveal, on-demand masked sentence expansion,
/// and capped `+1` end-of-round reinforcement.
public struct QuizCard: Identifiable, Equatable, Hashable, Sendable {
    public let id: String
    public let wordId: String
    public let target: String
    public let source: String
    public let ipaUs: String
    public let ipaUk: String?
    public let tier: LexicalTier
    public let correctMeaning: String
    public let options: [QuizOption]
    public let novelSnippet: String
    public let maskedSnippet: String
    public let bookTitle: String
    public let chapterTitle: String
    public let isReinforcement: Bool

    public init(
        id: String,
        wordId: String,
        target: String,
        source: String,
        ipaUs: String,
        ipaUk: String? = nil,
        tier: LexicalTier,
        correctMeaning: String,
        options: [QuizOption],
        novelSnippet: String = "",
        maskedSnippet: String = "",
        bookTitle: String = "",
        chapterTitle: String = "",
        isReinforcement: Bool = false
    ) {
        self.id = id
        self.wordId = wordId
        self.target = target
        self.source = source
        self.ipaUs = ipaUs
        self.ipaUk = ipaUk
        self.tier = tier
        self.correctMeaning = correctMeaning
        self.options = options
        self.novelSnippet = novelSnippet
        self.maskedSnippet = maskedSnippet
        self.bookTitle = bookTitle
        self.chapterTitle = chapterTitle
        self.isReinforcement = isReinforcement
    }

    /// Replaces the Chinese `source` inside `snippet` with the English `target` so the on-demand
    /// context sentence never leaks the Chinese answer before the user chooses.
    public static func maskSource(in snippet: String, source: String, target: String) -> String {
        guard !snippet.isEmpty, !source.isEmpty, !target.isEmpty else { return snippet }
        guard let range = snippet.range(of: source) else { return snippet }
        return snippet.replacingCharacters(in: range, with: " \(target) ")
            .replacingOccurrences(of: "  ", with: " ")
            .trimmingCharacters(in: .whitespaces)
    }

    /// Produces a `+1` reinforcement copy with rotated options.
    internal func makeReinforcementCopy() -> QuizCard {
        let rotatedOptions: [QuizOption]
        if options.count > 1 {
            rotatedOptions = Array(options.dropFirst()) + [options[0]]
        } else {
            rotatedOptions = options
        }
        return QuizCard(
            id: "\(id):recheck",
            wordId: wordId,
            target: target,
            source: source,
            ipaUs: ipaUs,
            ipaUk: ipaUk,
            tier: tier,
            correctMeaning: correctMeaning,
            options: rotatedOptions,
            novelSnippet: novelSnippet,
            maskedSnippet: maskedSnippet,
            bookTitle: bookTitle,
            chapterTitle: chapterTitle,
            isReinforcement: true
        )
    }
}

/// Result returned when the user taps an option on a `QuizCard` (used for in-place reveal).
public struct QuizSubmissionOutcome: Equatable, Sendable {
    public let cardId: String
    public let wordId: String
    public let selectedOptionId: String
    public let isCorrect: Bool
    public let wasReinforcement: Bool
    public let enqueuedReinforcement: Bool
    public let updatedCardState: FsrsCardState
}

/// Stateful quiz round model enforcing all Lean 4 `ReviewSessionFsm.lean` queue invariants:
/// - `reinforcement_queue_bounded`: `initialSize + reinforcedCount <= 2 * initialSize` (each missed word at most `+1`).
/// - `reinforcement_never_upgrades_mastery`: reinforcement card answers leave FSRS `wordStates` strictly unchanged.
/// - `skip_zero_penalty`: `skipCurrent()` advances without mutating `wordStates` or adding any penalty.
public struct StudyQuizSession: Equatable, Sendable {
    public let initialSize: Int
    public private(set) var queue: [QuizCard]
    public private(set) var currentIndex: Int = 0
    public private(set) var reinforcedWordIds: Set<String> = []
    public private(set) var reinforcedCount: Int = 0
    public private(set) var firstAttemptHits: Int = 0
    public private(set) var firstAttemptMisses: Int = 0
    public private(set) var skippedCount: Int = 0
    public private(set) var wordStates: [String: FsrsCardState]

    public init(cards: [QuizCard], wordStates: [String: FsrsCardState] = [:]) {
        // Ensure initial deck contains only non-reinforcement cards with unique word IDs.
        var seenWordIds: Set<String> = []
        var cleanInitial: [QuizCard] = []
        for card in cards where !card.isReinforcement && seenWordIds.insert(card.wordId).inserted {
            cleanInitial.append(card)
        }
        self.initialSize = cleanInitial.count
        self.queue = cleanInitial
        self.wordStates = wordStates
    }

    public var currentCard: QuizCard? {
        guard currentIndex >= 0 && currentIndex < queue.count else { return nil }
        return queue[currentIndex]
    }

    public var isCompleted: Bool {
        currentIndex >= queue.count
    }

    public var remainingCount: Int {
        max(0, queue.count - currentIndex)
    }

    /// Formal bound predicate matching `reinforcement_queue_bounded`.
    public var respectsQueueBound: Bool {
        initialSize + reinforcedCount <= 2 * initialSize && queue.count <= 2 * initialSize
    }

    /// Evaluates the user's answer on the current card without auto-advancing, supporting in-place reveal.
    @discardableResult
    public mutating func submitChoice(
        optionId: String,
        nowMillis: Int64
    ) -> QuizSubmissionOutcome? {
        guard let card = currentCard,
              let chosen = card.options.first(where: { $0.id == optionId }) else {
            return nil
        }

        let priorState = wordStates[card.wordId] ?? FsrsCardState()
        let rating: FsrsRating = chosen.isCorrect ? .good : .again

        // Formal invariant: `isReinforcement == true` leaves `priorState` strictly unchanged!
        let nextState = Fsrs5Scheduler.review(
            current: priorState,
            rating: rating,
            nowMillis: nowMillis,
            isReinforcement: card.isReinforcement
        )
        if !card.isReinforcement {
            wordStates[card.wordId] = nextState
        }

        var enqueued = false
        if !card.isReinforcement {
            if chosen.isCorrect {
                firstAttemptHits += 1
            } else {
                firstAttemptMisses += 1
                // Capped +1 end-of-round reinforcement per missed word.
                if !reinforcedWordIds.contains(card.wordId),
                   reinforcedCount < initialSize {
                    reinforcedWordIds.insert(card.wordId)
                    reinforcedCount += 1
                    queue.append(card.makeReinforcementCopy())
                    enqueued = true
                }
            }
        }

        return QuizSubmissionOutcome(
            cardId: card.id,
            wordId: card.wordId,
            selectedOptionId: optionId,
            isCorrect: chosen.isCorrect,
            wasReinforcement: card.isReinforcement,
            enqueuedReinforcement: enqueued,
            updatedCardState: nextState
        )
    }

    /// Advances to the next card after in-place reveal.
    @discardableResult
    public mutating func advanceAfterReveal() -> Bool {
        guard currentIndex < queue.count else { return false }
        currentIndex += 1
        return !isCompleted
    }

    /// Skips the current card with strictly ZERO penalty (`skip_zero_penalty`):
    /// `wordStates` is never mutated and no reinforcement card is queued.
    @discardableResult
    public mutating func skipCurrent() -> Bool {
        guard currentIndex < queue.count else { return false }
        skippedCount += 1
        currentIndex += 1
        return !isCompleted
    }

    /// Defers the current word via「太简单 · 暂缓复现」(finite `30...365` day dormancy) and advances.
    @discardableResult
    public mutating func deferCurrentAsTooEasy(nowMillis: Int64) -> FsrsCardState? {
        guard let card = currentCard else { return nil }
        let prior = wordStates[card.wordId] ?? FsrsCardState()
        let dormant = Fsrs5Scheduler.deferAsTooEasy(current: prior, nowMillis: nowMillis)
        wordStates[card.wordId] = dormant
        currentIndex += 1
        return dormant
    }

    /// Convenience deterministic deck builder from a lexicon list.
    public static func buildDeck(
        from rules: [LexiconRule],
        wordStates: [String: FsrsCardState],
        deckSize: Int = 8,
        bookTitle: String = "示例阅读"
    ) -> StudyQuizSession {
        let eligible = rules.filter { rule in
            let status = wordStates[rule.id]?.status ?? .active
            return status == .active
        }
        guard !eligible.isEmpty else {
            return StudyQuizSession(cards: [], wordStates: wordStates)
        }

        let picked = Array(eligible.prefix(max(1, min(deckSize, eligible.count))))
        let allMeanings = rules.map(\.meaning).filter { !$0.isEmpty }

        let cards: [QuizCard] = picked.enumerated().map { idx, rule in
            var distractors: [String] = []
            var cursor = (idx * 3 + 1) % max(1, allMeanings.count)
            var attempts = 0
            while distractors.count < 3 && attempts < allMeanings.count {
                let candidate = allMeanings[cursor]
                if candidate != rule.meaning && !distractors.contains(candidate) {
                    distractors.append(candidate)
                }
                cursor = (cursor + 1) % allMeanings.count
                attempts += 1
            }

            var rawOptions = distractors.enumerated().map { dIdx, label in
                QuizOption(id: "\(rule.id):d:\(dIdx)", label: label, isCorrect: false)
            }
            rawOptions.append(QuizOption(id: "\(rule.id):correct", label: rule.meaning, isCorrect: true))

            let shift = (idx + rule.id.count) % max(1, rawOptions.count)
            let rotated = Array(rawOptions.dropFirst(shift)) + Array(rawOptions.prefix(shift))

            let rawSnippet = rule.sampleSentence
            let masked = QuizCard.maskSource(in: rawSnippet, source: rule.source, target: rule.target)

            return QuizCard(
                id: "quiz:\(idx):\(rule.id)",
                wordId: rule.id,
                target: rule.target,
                source: rule.source,
                ipaUs: rule.ipaUs,
                ipaUk: rule.ipaUk,
                tier: rule.tier,
                correctMeaning: rule.meaning,
                options: rotated,
                novelSnippet: rawSnippet,
                maskedSnippet: masked,
                bookTitle: bookTitle,
                chapterTitle: "语境原句",
                isReinforcement: false
            )
        }

        return StudyQuizSession(cards: cards, wordStates: wordStates)
    }
}
