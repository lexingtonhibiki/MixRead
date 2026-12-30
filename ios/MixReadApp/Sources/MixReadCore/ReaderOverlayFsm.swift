import Foundation

// MARK: - Reader Overlay Exclusive FSM (ReaderOverlayFsm.lean)

/// Payload displayed by the inline word lookup overlay card.
/// Carries a race-safety `tokenId` so late async AI explanations can never overwrite or reopen
/// a dismissed or replaced lookup card.
public struct WordLookupPayload: Equatable, Hashable, Sendable {
    public let tokenId: String
    public let match: SparseMatch
    public let sentence: String

    public init(tokenId: String? = nil, match: SparseMatch, sentence: String = "") {
        self.tokenId = tokenId ?? match.id
        self.match = match
        self.sentence = sentence
    }
}

/// Closed 9-case mutually exclusive top-level UI state of the MixRead reader screen.
///
/// Mirrors `formal/MixReadSpec/MixReadSpec/ReaderOverlayFsm.lean` 1:1:
/// - `activeCount(state) <= 1` and `activeCount(state) == 0 <-> state == .cleanReading`.
/// - No two overlays (HUD, lookup card, review sheet, receipt, style/TOC/MixRead sheets,
///   or eye-rest interstitial) can ever be simultaneously active.
public enum ReaderOverlayState: Equatable, Sendable {
    case cleanReading
    case hudVisible
    case wordLookup(payload: WordLookupPayload, aiState: AiLookupState)
    case lightReview
    case readingReceipt(ReadingReceipt)
    case styleSheet
    case tocSheet
    case mixReadSheet
    case eyeRestInterstitial(EyeRestState)

    public var isCleanReading: Bool {
        if case .cleanReading = self { return true }
        return false
    }

    public var isHudVisible: Bool {
        if case .hudVisible = self { return true }
        return false
    }

    public var activeLookup: (payload: WordLookupPayload, aiState: AiLookupState)? {
        if case let .wordLookup(payload, aiState) = self {
            return (payload, aiState)
        }
        return nil
    }

    public var activeReceipt: ReadingReceipt? {
        if case let .readingReceipt(receipt) = self {
            return receipt
        }
        return nil
    }

    public var activeEyeRest: EyeRestState? {
        if case let .eyeRestInterstitial(restState) = self {
            return restState
        }
        return nil
    }
}

/// Exhaustive user, navigation, async-AI, eye-rest, and lifecycle events handled by `ReaderOverlayFsm`.
/// Mirrors `ReaderOverlayFsm.lean` plus race-safe `updateLookupAi(tokenId:state:)` and `updateEyeRest(_:)`.
public enum ReaderOverlayEvent: Equatable, Sendable {
    case tapCenter
    case pageTurn
    case swipeAction
    case volumeKey
    case tapToken(WordLookupPayload)
    case updateLookupAi(tokenId: String, state: AiLookupState)
    case openReview
    case showReceipt(ReadingReceipt)
    case openStyle
    case openToc
    case openMixRead
    case openEyeRest(EyeRestState)
    case updateEyeRest(EyeRestState)
    case hudBack
    case systemBack
    case dismiss
}

/// Side effects emitted by the pure `ReaderOverlayFsm.reduce(_:_:)` reducer for the UI shell to execute.
/// Mirrors `ReaderOverlayFsm.lean`'s `OverlayEffect` 1:1.
public enum OverlayEffect: String, Equatable, Hashable, Codable, Sendable, CaseIterable {
    case none
    case exitToBookshelf
    case dismissReceiptTracker
    case clearTokenSelection
    case showSystemBars
    case hideSystemBars
}

/// Pure result of a single `ReaderOverlayFsm.reduce(_:_:)` transition.
public struct OverlayTransition: Equatable, Sendable {
    public let state: ReaderOverlayState
    public let effect: OverlayEffect

    public init(state: ReaderOverlayState, effect: OverlayEffect = .none) {
        self.state = state
        self.effect = effect
    }
}

/// Pure, total, side-effect-free state transition reducer for the MixRead reader overlay controller.
///
/// Enforces all 5 machine-checked theorems from `formal/MixReadSpec/MixReadSpec/ReaderOverlayFsm.lean`:
/// 1. `overlay_mutual_exclusion`: `activeCount(state) <= 1`, zero iff `.cleanReading`.
/// 2. `receipt_never_blocks_any_reading_event`: every reading, navigation, dismissal, or sheet-open
///    event immediately exits `.readingReceipt` and emits `.dismissReceiptTracker`.
/// 3. `hud_back_always_exits_to_bookshelf`: `.hudVisible + .hudBack -> (.cleanReading, .exitToBookshelf)`.
/// 4. `system_back_from_clean_exits`: `.cleanReading + .systemBack -> .exitToBookshelf`, while every
///    non-clean overlay collapses cleanly back to `.cleanReading`.
/// 5. `invitation_banner_only_in_clean_reading`: `canShowInvitationBanner(state) == true <-> state == .cleanReading`.
public enum ReaderOverlayFsm {
    /// Number of active overlays (`0` for `.cleanReading`, `1` for every other state).
    public static func activeCount(_ state: ReaderOverlayState) -> Int {
        switch state {
        case .cleanReading:
            return 0
        case .hudVisible,
             .wordLookup,
             .lightReview,
             .readingReceipt,
             .styleSheet,
             .tocSheet,
             .mixReadSheet,
             .eyeRestInterstitial:
            return 1
        }
    }

    /// Predicate identifying reading, navigation, dismissal, and sheet-open events that must NEVER
    /// be blocked by the non-modal `.readingReceipt` micro-card.
    public static func isReadingOrNavEvent(_ event: ReaderOverlayEvent) -> Bool {
        switch event {
        case .tapCenter,
             .pageTurn,
             .swipeAction,
             .volumeKey,
             .tapToken,
             .systemBack,
             .dismiss,
             .openStyle,
             .openToc,
             .openMixRead:
            return true
        case .openReview,
             .showReceipt,
             .openEyeRest,
             .updateEyeRest,
             .hudBack,
             .updateLookupAi:
            return false
        }
    }

    /// Whether the quiet review invitation banner may be displayed (strictly `.cleanReading` only).
    public static func canShowInvitationBanner(_ state: ReaderOverlayState) -> Bool {
        switch state {
        case .cleanReading:
            return true
        case .hudVisible,
             .wordLookup,
             .lightReview,
             .readingReceipt,
             .styleSheet,
             .tocSheet,
             .mixReadSheet,
             .eyeRestInterstitial:
            return false
        }
    }

    /// Pure total reducer enforcing single-active-overlay semantics and race-safe async updates.
    public static func reduce(
        _ state: ReaderOverlayState,
        _ event: ReaderOverlayEvent
    ) -> OverlayTransition {
        switch state {
        // MARK: Clean Reading Surface
        case .cleanReading:
            switch event {
            case .tapCenter:
                return OverlayTransition(state: .hudVisible, effect: .showSystemBars)
            case .pageTurn, .swipeAction, .volumeKey, .dismiss, .updateLookupAi, .updateEyeRest:
                return OverlayTransition(state: .cleanReading, effect: .none)
            case .tapToken(let payload):
                return OverlayTransition(
                    state: .wordLookup(payload: payload, aiState: .idle),
                    effect: .none
                )
            case .openReview:
                return OverlayTransition(state: .lightReview, effect: .none)
            case .showReceipt(let receipt):
                return OverlayTransition(state: .readingReceipt(receipt), effect: .none)
            case .openStyle:
                return OverlayTransition(state: .styleSheet, effect: .none)
            case .openToc:
                return OverlayTransition(state: .tocSheet, effect: .none)
            case .openMixRead:
                return OverlayTransition(state: .mixReadSheet, effect: .none)
            case .openEyeRest(let restState):
                return OverlayTransition(state: .eyeRestInterstitial(restState), effect: .none)
            case .hudBack, .systemBack:
                return OverlayTransition(state: .cleanReading, effect: .exitToBookshelf)
            }

        // MARK: Top/Bottom Reading HUD Visible
        case .hudVisible:
            switch event {
            case .tapCenter, .pageTurn, .swipeAction, .volumeKey, .systemBack, .dismiss:
                return OverlayTransition(state: .cleanReading, effect: .hideSystemBars)
            case .tapToken(let payload):
                return OverlayTransition(
                    state: .wordLookup(payload: payload, aiState: .idle),
                    effect: .hideSystemBars
                )
            case .updateLookupAi, .updateEyeRest:
                return OverlayTransition(state: .hudVisible, effect: .none)
            case .openReview:
                return OverlayTransition(state: .lightReview, effect: .hideSystemBars)
            case .showReceipt(let receipt):
                return OverlayTransition(state: .readingReceipt(receipt), effect: .hideSystemBars)
            case .openStyle:
                return OverlayTransition(state: .styleSheet, effect: .hideSystemBars)
            case .openToc:
                return OverlayTransition(state: .tocSheet, effect: .hideSystemBars)
            case .openMixRead:
                return OverlayTransition(state: .mixReadSheet, effect: .hideSystemBars)
            case .openEyeRest(let restState):
                return OverlayTransition(state: .eyeRestInterstitial(restState), effect: .hideSystemBars)
            case .hudBack:
                return OverlayTransition(state: .cleanReading, effect: .exitToBookshelf)
            }

        // MARK: Inline Word Lookup Card
        case .wordLookup(let currentPayload, _):
            switch event {
            case .tapCenter, .pageTurn, .swipeAction, .volumeKey, .hudBack, .systemBack, .dismiss:
                return OverlayTransition(state: .cleanReading, effect: .clearTokenSelection)
            case .tapToken(let payload):
                return OverlayTransition(
                    state: .wordLookup(payload: payload, aiState: .idle),
                    effect: .none
                )
            case .updateLookupAi(let tokenId, let aiState):
                // Race-safe token guard: stale or mismatched async AI responses are ignored.
                guard currentPayload.tokenId == tokenId else {
                    return OverlayTransition(state: state, effect: .none)
                }
                return OverlayTransition(
                    state: .wordLookup(payload: currentPayload, aiState: aiState),
                    effect: .none
                )
            case .updateEyeRest:
                return OverlayTransition(state: state, effect: .none)
            case .openReview:
                return OverlayTransition(state: .lightReview, effect: .clearTokenSelection)
            case .showReceipt(let receipt):
                return OverlayTransition(state: .readingReceipt(receipt), effect: .clearTokenSelection)
            case .openStyle:
                return OverlayTransition(state: .styleSheet, effect: .clearTokenSelection)
            case .openToc:
                return OverlayTransition(state: .tocSheet, effect: .clearTokenSelection)
            case .openMixRead:
                return OverlayTransition(state: .mixReadSheet, effect: .clearTokenSelection)
            case .openEyeRest(let restState):
                return OverlayTransition(
                    state: .eyeRestInterstitial(restState),
                    effect: .clearTokenSelection
                )
            }

        // MARK: Non-Blocking Reading Micro-Receipt
        case .readingReceipt:
            switch event {
            case .tapCenter, .pageTurn, .swipeAction, .volumeKey, .systemBack, .dismiss:
                return OverlayTransition(state: .cleanReading, effect: .dismissReceiptTracker)
            case .tapToken(let payload):
                return OverlayTransition(
                    state: .wordLookup(payload: payload, aiState: .idle),
                    effect: .dismissReceiptTracker
                )
            case .openReview:
                return OverlayTransition(state: .lightReview, effect: .dismissReceiptTracker)
            case .showReceipt(let receipt):
                return OverlayTransition(state: .readingReceipt(receipt), effect: .none)
            case .openStyle:
                return OverlayTransition(state: .styleSheet, effect: .dismissReceiptTracker)
            case .openToc:
                return OverlayTransition(state: .tocSheet, effect: .dismissReceiptTracker)
            case .openMixRead:
                return OverlayTransition(state: .mixReadSheet, effect: .dismissReceiptTracker)
            case .openEyeRest(let restState):
                return OverlayTransition(
                    state: .eyeRestInterstitial(restState),
                    effect: .dismissReceiptTracker
                )
            case .hudBack:
                return OverlayTransition(state: .cleanReading, effect: .exitToBookshelf)
            case .updateLookupAi, .updateEyeRest:
                return OverlayTransition(state: state, effect: .none)
            }

        // MARK: Light Review Sheet
        case .lightReview:
            switch event {
            case .showReceipt(let receipt):
                return OverlayTransition(state: .readingReceipt(receipt), effect: .none)
            case .hudBack, .systemBack, .dismiss:
                return OverlayTransition(state: .cleanReading, effect: .none)
            case .tapCenter,
                 .pageTurn,
                 .swipeAction,
                 .volumeKey,
                 .tapToken,
                 .updateLookupAi,
                 .openReview,
                 .openStyle,
                 .openToc,
                 .openMixRead,
                 .openEyeRest,
                 .updateEyeRest:
                return OverlayTransition(state: state, effect: .none)
            }

        // MARK: Modal Style / TOC / MixRead Control Sheets
        case .styleSheet, .tocSheet, .mixReadSheet:
            switch event {
            case .hudBack, .systemBack, .dismiss:
                return OverlayTransition(state: .cleanReading, effect: .none)
            case .tapCenter,
                 .pageTurn,
                 .swipeAction,
                 .volumeKey,
                 .tapToken,
                 .updateLookupAi,
                 .openReview,
                 .showReceipt,
                 .openStyle,
                 .openToc,
                 .openMixRead,
                 .openEyeRest,
                 .updateEyeRest:
                return OverlayTransition(state: state, effect: .none)
            }

        // MARK: Boundary-Deferred Eye-Rest Interstitial
        case .eyeRestInterstitial:
            switch event {
            case .showReceipt(let receipt):
                return OverlayTransition(state: .readingReceipt(receipt), effect: .none)
            case .updateEyeRest(let nextRestState):
                return OverlayTransition(state: .eyeRestInterstitial(nextRestState), effect: .none)
            case .hudBack, .systemBack, .dismiss:
                return OverlayTransition(state: .cleanReading, effect: .none)
            case .tapCenter,
                 .pageTurn,
                 .swipeAction,
                 .volumeKey,
                 .tapToken,
                 .updateLookupAi,
                 .openReview,
                 .openStyle,
                 .openToc,
                 .openMixRead,
                 .openEyeRest:
                return OverlayTransition(state: state, effect: .none)
            }
        }
    }
}
