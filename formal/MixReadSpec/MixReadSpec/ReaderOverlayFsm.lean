/-!
# MixRead v3 Formal Specification: Reader Overlay Exclusive FSM

Machine-checked invariants for the Android/multi-platform reader overlay controller:
1. Mutual exclusion across all 9 overlay states (`activeCount s ≤ 1`, zero iff `.cleanReading`).
2. Non-blocking reading micro-receipt: every reading, navigation, dismissal, or sheet-open
   event transitions immediately out of `.readingReceipt` and emits `.dismissReceiptTracker`.
3. Direct bookshelf exit on HUD Back from `.hudVisible`.
4. System Back exits to bookshelf from `.cleanReading` and collapses any active overlay back
   to `.cleanReading` with its appropriate cleanup effect.
5. Quiet review invitation banner is permitted strictly in `.cleanReading`.

Pure Lean 4 (Init / core only, zero Mathlib, zero `sorry`, zero custom axioms).
-/

namespace MixReadSpec.ReaderOverlayFsm

/-- Nine mutually exclusive top-level UI states of the MixRead reader screen. -/
inductive OverlayState where
  | cleanReading
  | hudVisible
  | wordLookup
  | lightReview
  | readingReceipt
  | styleSheet
  | tocSheet
  | mixReadSheet
  | eyeRestInterstitial
  deriving DecidableEq, Repr, BEq

/-- Exhaustive user, navigation, and lifecycle events handled by the reader overlay FSM. -/
inductive OverlayEvent where
  | tapCenter
  | pageTurn
  | swipeAction
  | volumeKey
  | tapToken
  | openReview
  | showReceipt
  | openStyle
  | openToc
  | openMixRead
  | openEyeRest
  | hudBack
  | systemBack
  | dismiss
  deriving DecidableEq, Repr, BEq

/-- Side effects emitted by the pure reader overlay reducer for the UI shell to execute. -/
inductive OverlayEffect where
  | none
  | exitToBookshelf
  | dismissReceiptTracker
  | clearTokenSelection
  | showSystemBars
  | hideSystemBars
  deriving DecidableEq, Repr, BEq

/-- Number of active overlays in a given `OverlayState` (`0` for `.cleanReading`, `1` otherwise). -/
def activeCount : OverlayState → Nat
  | .cleanReading => 0
  | _             => 1

/--
Predicate identifying reading, navigation, dismissal, and sheet-open events that must never
be blocked by the non-modal `.readingReceipt` micro-card.
-/
def isReadingOrNavEvent : OverlayEvent → Bool
  | .tapCenter   => true
  | .pageTurn    => true
  | .swipeAction => true
  | .volumeKey   => true
  | .tapToken    => true
  | .systemBack  => true
  | .dismiss     => true
  | .openStyle   => true
  | .openToc     => true
  | .openMixRead => true
  | _            => false

/--
Whether the calm review invitation banner may be displayed.
Strictly restricted to `.cleanReading` so it never collides with HUD, sheets, lookup cards,
review panels, or micro-receipts.
-/
def canShowInvitationBanner (s : OverlayState) : Bool :=
  match s with
  | .cleanReading => true
  | _             => false

/--
Pure total state transition reducer for the MixRead reader overlay state machine.
Enforces single-active-overlay semantics and faithful Android reader side effects.
-/
def reduce (s : OverlayState) (e : OverlayEvent) : OverlayState × OverlayEffect :=
  match s, e with
  -- Clean reading surface
  | .cleanReading, .tapCenter   => (.hudVisible, .showSystemBars)
  | .cleanReading, .pageTurn    => (.cleanReading, .none)
  | .cleanReading, .swipeAction => (.cleanReading, .none)
  | .cleanReading, .volumeKey   => (.cleanReading, .none)
  | .cleanReading, .tapToken    => (.wordLookup, .none)
  | .cleanReading, .openReview  => (.lightReview, .none)
  | .cleanReading, .showReceipt => (.readingReceipt, .none)
  | .cleanReading, .openStyle   => (.styleSheet, .none)
  | .cleanReading, .openToc     => (.tocSheet, .none)
  | .cleanReading, .openMixRead => (.mixReadSheet, .none)
  | .cleanReading, .openEyeRest => (.eyeRestInterstitial, .none)
  | .cleanReading, .hudBack     => (.cleanReading, .exitToBookshelf)
  | .cleanReading, .systemBack  => (.cleanReading, .exitToBookshelf)
  | .cleanReading, .dismiss     => (.cleanReading, .none)

  -- Top/bottom reading HUD visible
  | .hudVisible, .tapCenter   => (.cleanReading, .hideSystemBars)
  | .hudVisible, .pageTurn    => (.cleanReading, .hideSystemBars)
  | .hudVisible, .swipeAction => (.cleanReading, .hideSystemBars)
  | .hudVisible, .volumeKey   => (.cleanReading, .hideSystemBars)
  | .hudVisible, .tapToken    => (.wordLookup, .hideSystemBars)
  | .hudVisible, .openReview  => (.lightReview, .hideSystemBars)
  | .hudVisible, .showReceipt => (.readingReceipt, .hideSystemBars)
  | .hudVisible, .openStyle   => (.styleSheet, .hideSystemBars)
  | .hudVisible, .openToc     => (.tocSheet, .hideSystemBars)
  | .hudVisible, .openMixRead => (.mixReadSheet, .hideSystemBars)
  | .hudVisible, .openEyeRest => (.eyeRestInterstitial, .hideSystemBars)
  | .hudVisible, .hudBack     => (.cleanReading, .exitToBookshelf)
  | .hudVisible, .systemBack  => (.cleanReading, .hideSystemBars)
  | .hudVisible, .dismiss     => (.cleanReading, .hideSystemBars)

  -- Inline word lookup bottom card
  | .wordLookup, .tapCenter   => (.cleanReading, .clearTokenSelection)
  | .wordLookup, .pageTurn    => (.cleanReading, .clearTokenSelection)
  | .wordLookup, .swipeAction => (.cleanReading, .clearTokenSelection)
  | .wordLookup, .volumeKey   => (.cleanReading, .clearTokenSelection)
  | .wordLookup, .tapToken    => (.wordLookup, .none)
  | .wordLookup, .openReview  => (.lightReview, .clearTokenSelection)
  | .wordLookup, .showReceipt => (.readingReceipt, .clearTokenSelection)
  | .wordLookup, .openStyle   => (.styleSheet, .clearTokenSelection)
  | .wordLookup, .openToc     => (.tocSheet, .clearTokenSelection)
  | .wordLookup, .openMixRead => (.mixReadSheet, .clearTokenSelection)
  | .wordLookup, .openEyeRest => (.eyeRestInterstitial, .clearTokenSelection)
  | .wordLookup, .hudBack     => (.cleanReading, .clearTokenSelection)
  | .wordLookup, .systemBack  => (.cleanReading, .clearTokenSelection)
  | .wordLookup, .dismiss     => (.cleanReading, .clearTokenSelection)

  -- Non-blocking micro-receipt: EVERY reading/nav/action event exits `.readingReceipt` immediately
  | .readingReceipt, .tapCenter   => (.cleanReading, .dismissReceiptTracker)
  | .readingReceipt, .pageTurn    => (.cleanReading, .dismissReceiptTracker)
  | .readingReceipt, .swipeAction => (.cleanReading, .dismissReceiptTracker)
  | .readingReceipt, .volumeKey   => (.cleanReading, .dismissReceiptTracker)
  | .readingReceipt, .tapToken    => (.wordLookup, .dismissReceiptTracker)
  | .readingReceipt, .openReview  => (.lightReview, .dismissReceiptTracker)
  | .readingReceipt, .showReceipt => (.readingReceipt, .none)
  | .readingReceipt, .openStyle   => (.styleSheet, .dismissReceiptTracker)
  | .readingReceipt, .openToc     => (.tocSheet, .dismissReceiptTracker)
  | .readingReceipt, .openMixRead => (.mixReadSheet, .dismissReceiptTracker)
  | .readingReceipt, .openEyeRest => (.eyeRestInterstitial, .dismissReceiptTracker)
  | .readingReceipt, .hudBack     => (.cleanReading, .exitToBookshelf)
  | .readingReceipt, .systemBack  => (.cleanReading, .dismissReceiptTracker)
  | .readingReceipt, .dismiss     => (.cleanReading, .dismissReceiptTracker)

  -- Light review sheet
  | .lightReview, .showReceipt => (.readingReceipt, .none)
  | .lightReview, .hudBack     => (.cleanReading, .none)
  | .lightReview, .systemBack  => (.cleanReading, .none)
  | .lightReview, .dismiss     => (.cleanReading, .none)
  | .lightReview, _            => (.lightReview, .none)

  -- Modal configuration / navigation sheets (style, TOC, MixRead controls)
  | .styleSheet, .hudBack    => (.cleanReading, .none)
  | .styleSheet, .systemBack => (.cleanReading, .none)
  | .styleSheet, .dismiss    => (.cleanReading, .none)
  | .styleSheet, _           => (.styleSheet, .none)

  | .tocSheet, .hudBack    => (.cleanReading, .none)
  | .tocSheet, .systemBack => (.cleanReading, .none)
  | .tocSheet, .dismiss    => (.cleanReading, .none)
  | .tocSheet, _           => (.tocSheet, .none)

  | .mixReadSheet, .hudBack    => (.cleanReading, .none)
  | .mixReadSheet, .systemBack => (.cleanReading, .none)
  | .mixReadSheet, .dismiss    => (.cleanReading, .none)
  | .mixReadSheet, _           => (.mixReadSheet, .none)

  -- Eye-rest interstitial (break timer / rest-complete encouragement)
  | .eyeRestInterstitial, .showReceipt => (.readingReceipt, .none)
  | .eyeRestInterstitial, .hudBack     => (.cleanReading, .none)
  | .eyeRestInterstitial, .systemBack  => (.cleanReading, .none)
  | .eyeRestInterstitial, .dismiss     => (.cleanReading, .none)
  | .eyeRestInterstitial, _            => (.eyeRestInterstitial, .none)

/--
Theorem 1: Strict mutual exclusion across all 9 reader overlay variants.
At most one overlay can ever be active (`activeCount s ≤ 1`), and zero overlays are active
if and only if the reader is in `.cleanReading`.
-/
theorem overlay_mutual_exclusion (s : OverlayState) :
    activeCount s ≤ 1 ∧ (activeCount s = 0 ↔ s = .cleanReading) := by
  cases s <;> simp [activeCount]

/--
Theorem 2: The reading micro-receipt NEVER blocks any reading, navigation, dismissal, or
sheet-open event (`tapCenter`, `pageTurn`, `swipeAction`, `volumeKey`, `tapToken`,
`systemBack`, `dismiss`, `openStyle`, `openToc`, `openMixRead`).
-/
theorem receipt_never_blocks_any_reading_event :
    ∀ e : OverlayEvent, isReadingOrNavEvent e = true →
      (reduce .readingReceipt e).1 ≠ .readingReceipt := by
  intro e h
  cases e <;> simp [isReadingOrNavEvent, reduce] at h ⊢

/-- Corollary: Every reading/nav event on `.readingReceipt` also emits `.dismissReceiptTracker`. -/
theorem receipt_reading_event_emits_dismiss_tracker :
    ∀ e : OverlayEvent, isReadingOrNavEvent e = true →
      (reduce .readingReceipt e).2 = .dismissReceiptTracker := by
  intro e h
  cases e <;> simp [isReadingOrNavEvent, reduce] at h ⊢

/--
Theorem 3: Pressing HUD Back while the reader HUD is visible ALWAYS returns to
`.cleanReading` and emits `.exitToBookshelf`.
-/
theorem hud_back_always_exits_to_bookshelf :
    reduce .hudVisible .hudBack = (.cleanReading, .exitToBookshelf) :=
  rfl

/--
Theorem 4: Pressing System Back in `.cleanReading` exits directly to the bookshelf, while
pressing System Back in any non-clean overlay always collapses back to `.cleanReading`.
-/
theorem system_back_from_clean_exits :
    reduce .cleanReading .systemBack = (.cleanReading, .exitToBookshelf) ∧
    (∀ s : OverlayState, s ≠ .cleanReading → (reduce s .systemBack).1 = .cleanReading) := by
  refine ⟨rfl, ?_⟩
  intro s hs
  cases s with
  | cleanReading => exact absurd rfl hs
  | _ => rfl

/--
Theorem 5: The quiet review invitation banner may ONLY be shown in `.cleanReading`.
-/
theorem invitation_banner_only_in_clean_reading (s : OverlayState) :
    canShowInvitationBanner s = true ↔ s = .cleanReading := by
  cases s <;> simp [canShowInvitationBanner]

/-- Corollary: Every transition of `reduce` preserves overlay mutual exclusion. -/
theorem reduce_preserves_mutual_exclusion (s : OverlayState) (e : OverlayEvent) :
    activeCount (reduce s e).1 ≤ 1 :=
  (overlay_mutual_exclusion (reduce s e).1).1

end MixReadSpec.ReaderOverlayFsm
