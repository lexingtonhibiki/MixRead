import MixReadSpec.FsrsMemory

/-!
# MixRead v3 Formal Specification: Review Session FSM & Bounded Reinforcement Queue

Machine-checked behavioral safety guarantees for MixRead's calm reading/review lifecycle:
1. Micro-receipt (`receipt`) is strictly non-blocking under every navigation/reading event.
2. HUD Back (`hudBack`) immediately exits to the bookshelf from both `.reading` and `.invited`.
3. End-of-batch `+1` reinforcement queue is strictly bounded by `2 * initialSize`.
4. Skipping a quiz item incurs strictly zero penalty on the persistent word memory map.
-/

namespace MixReadSpec.ReviewSessionFsm

open MixReadSpec.FsrsMemory

/-- Top-level reader & review session states. -/
inductive SessionState where
  | reading
  | quietPending
  | invited
  | reviewing
  | receipt
  | exitedToBookshelf
  deriving DecidableEq, Repr

/-- Exhaustive user & lifecycle events handled by the reader/review state machine. -/
inductive SessionEvent where
  | pageTurn
  | blankTap
  | tokenTap
  | swipe
  | volumeKey
  | hudBack
  | acceptInvite
  | skip
  | missAnswer
  | hitAnswer
  | completeReview
  | exitToBookshelf
  deriving DecidableEq, Repr

/-- Predicate identifying ordinary reading & page-navigation interactions. -/
def isNavOrReadingEvent : SessionEvent → Bool
  | .pageTurn  => true
  | .blankTap  => true
  | .tokenTap  => true
  | .swipe     => true
  | .volumeKey => true
  | _          => false

/-- Deterministic session state transition function. -/
def stepState (st : SessionState) (ev : SessionEvent) : SessionState :=
  match st, ev with
  | .exitedToBookshelf, _ => .exitedToBookshelf
  | _, .exitToBookshelf   => .exitedToBookshelf
  | .reading, .hudBack      => .exitedToBookshelf
  | .quietPending, .hudBack => .exitedToBookshelf
  | .invited, .hudBack      => .exitedToBookshelf
  | .receipt, .hudBack      => .exitedToBookshelf
  | .reviewing, .hudBack    => .reading
  -- Reading state: quiet due detection on page turns, uninterrupted reading on taps/swipes
  | .reading, .pageTurn     => .quietPending
  | .reading, _             => .reading
  -- Quiet pending: surfaces calm invite at natural reading breaks
  | .quietPending, .pageTurn     => .invited
  | .quietPending, .swipe        => .invited
  | .quietPending, .volumeKey    => .invited
  | .quietPending, .acceptInvite => .reviewing
  | .quietPending, .skip         => .reading
  | .quietPending, _             => .quietPending
  -- Invited: accepting enters review; any reading gesture or skip returns seamlessly to reading
  | .invited, .acceptInvite => .reviewing
  | .invited, .skip         => .reading
  | .invited, .pageTurn     => .reading
  | .invited, .blankTap     => .reading
  | .invited, .tokenTap     => .reading
  | .invited, .swipe        => .reading
  | .invited, .volumeKey    => .reading
  | .invited, _             => .invited
  -- Reviewing: stays in review across answers/skips; completion shows non-blocking micro-receipt
  | .reviewing, .completeReview => .receipt
  | .reviewing, _               => .reviewing
  -- Receipt: universally dismissed by any reading/navigation gesture or skip (never modal!)
  | .receipt, .pageTurn  => .reading
  | .receipt, .blankTap  => .reading
  | .receipt, .tokenTap  => .reading
  | .receipt, .swipe     => .reading
  | .receipt, .volumeKey => .reading
  | .receipt, .skip      => .reading
  | .receipt, _          => .receipt

/--
Theorem 1: The reading micro-receipt NEVER blocks reading or navigation.
Every event with `isNavOrReadingEvent ev = true` leaves `.receipt` immediately.
-/
theorem receipt_non_blocking_universal :
    ∀ ev, isNavOrReadingEvent ev = true → stepState .receipt ev ≠ .receipt := by
  intro ev h
  cases ev <;> simp [isNavOrReadingEvent, stepState] at h ⊢

/-- Stronger corollary: every reading/navigation event transitions `.receipt` directly to `.reading`. -/
theorem receipt_returns_to_reading :
    ∀ ev, isNavOrReadingEvent ev = true → stepState .receipt ev = .reading := by
  intro ev h
  cases ev <;> simp [isNavOrReadingEvent, stepState] at h ⊢

/--
Theorem 2: Pressing HUD Back exits directly to the bookshelf from both `.reading` and `.invited`
(never trapped by an invite banner or overlay).
-/
theorem hud_back_exits_to_bookshelf :
    stepState .reading .hudBack = .exitedToBookshelf ∧
    stepState .invited .hudBack = .exitedToBookshelf :=
  ⟨rfl, rfl⟩

/-! ## Bounded `+1` End-of-Batch Reinforcement Queue -/

/-- State of a review batch queue with capped `+1` reinforcement retries. -/
structure QuizQueue where
  initialSize : Nat
  remaining : Nat
  reinforcedCount : Nat
  deriving DecidableEq, Repr

/-- Create a fresh review batch of `n` primary cards with zero reinforcements scheduled. -/
def QuizQueue.init (n : Nat) : QuizQueue :=
  { initialSize := n, remaining := n, reinforcedCount := 0 }

/--
Guard determining whether another `+1` reinforcement retry may be appended.
Each primary item may spawn at most one reinforcement retry, capping total reinforcements
at `initialSize`.
-/
def canQueue (q : QuizQueue) : Bool :=
  decide (q.reinforcedCount < q.initialSize)

/--
Queue step on a missed card (`missAnswer`):
if the queue is non-empty, the item is a primary card (`!isReinforcement`), and `canQueue q`,
we pop the primary card and append one reinforcement retry at the tail (keeping `remaining`
unchanged while incrementing `reinforcedCount` by `1`); otherwise we simply consume one card.
-/
def missStep (q : QuizQueue) (isReinforcement : Bool := false) : QuizQueue :=
  if q.remaining = 0 then
    q
  else if !isReinforcement && canQueue q then
    { q with reinforcedCount := q.reinforcedCount + 1 }
  else
    { q with remaining := q.remaining - 1 }

/-- Queue step on a recalled card (`hitAnswer`): consumes one card without scheduling retries. -/
def hitStep (q : QuizQueue) : QuizQueue :=
  if q.remaining = 0 then
    q
  else
    { q with remaining := q.remaining - 1 }

/-- Queue step on a skipped card (`skip`): advances past one card without scheduling retries. -/
def skipStep (q : QuizQueue) : QuizQueue :=
  if q.remaining = 0 then
    q
  else
    { q with remaining := q.remaining - 1 }

/-- Inductive reachability relation capturing all finite sequences of quiz queue transitions. -/
inductive ReachableQueue (n : Nat) : QuizQueue → Prop where
  | init : ReachableQueue n (QuizQueue.init n)
  | miss {q : QuizQueue} (isReinforcement : Bool) :
      ReachableQueue n q → ReachableQueue n (missStep q isReinforcement)
  | hit {q : QuizQueue} :
      ReachableQueue n q → ReachableQueue n (hitStep q)
  | skip {q : QuizQueue} :
      ReachableQueue n q → ReachableQueue n (skipStep q)

/-- Core inductive invariant: `initialSize` is preserved and `reinforcedCount ≤ initialSize`. -/
theorem reachable_queue_invariant {n : Nat} {q : QuizQueue} (h : ReachableQueue n q) :
    q.initialSize = n ∧ q.reinforcedCount ≤ q.initialSize := by
  induction h with
  | init =>
    simp [QuizQueue.init]
  | @miss q' isReinf _ ih =>
    by_cases hrem : q'.remaining = 0
    · simp only [missStep, hrem, ↓reduceIte]
      exact ih
    · by_cases hcond : (!isReinf && canQueue q') = true
      · simp only [missStep, hrem, hcond, ↓reduceIte]
        simp only [Bool.and_eq_true, canQueue, decide_eq_true_eq] at hcond
        refine ⟨ih.1, ?_⟩
        omega
      · simp only [missStep, hrem, hcond, ↓reduceIte]
        exact ih
  | @hit q' _ ih =>
    by_cases hrem : q'.remaining = 0 <;> simp only [hitStep, hrem, ↓reduceIte] <;> exact ih
  | @skip q' _ ih =>
    by_cases hrem : q'.remaining = 0 <;> simp only [skipStep, hrem, ↓reduceIte] <;> exact ih

/--
Theorem 3: For every reachable quiz queue state, total scheduled cards
(`initialSize + reinforcedCount`) NEVER exceed `2 * initialSize`.
-/
theorem reinforcement_queue_bounded {n : Nat} {q : QuizQueue} (h : ReachableQueue n q) :
    q.initialSize + q.reinforcedCount ≤ 2 * q.initialSize := by
  have ⟨_, hLe⟩ := reachable_queue_invariant h
  omega

/-- Local step-preservation form: `missStep` preserves the `2 * initialSize` bound. -/
theorem missStep_preserves_bound (q : QuizQueue) (isReinforcement : Bool)
    (hInv : q.reinforcedCount ≤ q.initialSize) :
    (missStep q isReinforcement).initialSize + (missStep q isReinforcement).reinforcedCount ≤
      2 * (missStep q isReinforcement).initialSize := by
  by_cases hrem : q.remaining = 0
  · simp [missStep, hrem]
    omega
  · by_cases hcond : (!isReinforcement && canQueue q) = true
    · simp only [missStep, hrem, hcond, ↓reduceIte]
      simp only [Bool.and_eq_true, canQueue, decide_eq_true_eq] at hcond
      omega
    · simp [missStep, hrem, hcond]
      omega

/-! ## Quiz Session Memory Semantics & Zero-Penalty Skip -/

/-- Vocabulary identifier key. -/
abbrev WordId := String

/-- Persistent word memory map from `WordId` to optional FSRS `CardState`. -/
abbrev MemoryMap := WordId → Option CardState

/-- Combined review session state pairing FSM state, bounded queue, and FSRS memory map. -/
structure QuizSession where
  state : SessionState
  queue : QuizQueue
  memory : MemoryMap

/--
Apply a quiz action to the combined session.
- `.skip`: advances the queue without mutating `memory` (zero penalty!).
- `.missAnswer` / `.hitAnswer`: delegates memory updates to `FsrsMemory.grade` (which is a
  no-op whenever `isReinforcement = true`).
-/
def applyQuizAction
    (sess : QuizSession)
    (wordId : WordId)
    (ev : SessionEvent)
    (nowDay : Nat)
    (isReinforcement : Bool) : QuizSession :=
  match ev with
  | .skip =>
    { sess with
      state := stepState sess.state .skip
      queue := skipStep sess.queue }
  | .missAnswer =>
    let updatedMem : MemoryMap := fun id =>
      if id == wordId then
        (sess.memory id).map (fun c => grade c .again nowDay isReinforcement)
      else
        sess.memory id
    { state := stepState sess.state .missAnswer
      queue := missStep sess.queue isReinforcement
      memory := updatedMem }
  | .hitAnswer =>
    let updatedMem : MemoryMap := fun id =>
      if id == wordId then
        (sess.memory id).map (fun c => grade c .good nowDay isReinforcement)
      else
        sess.memory id
    { state := stepState sess.state .hitAnswer
      queue := hitStep sess.queue
      memory := updatedMem }
  | other =>
    { sess with state := stepState sess.state other }

/--
Theorem 4: Skipping an item in a review session leaves the entire word memory map
strictly unchanged (zero lapse, zero difficulty increase, zero stability loss).
-/
theorem skip_zero_penalty
    (sess : QuizSession) (wordId : WordId) (nowDay : Nat) (isReinforcement : Bool) :
    (applyQuizAction sess wordId .skip nowDay isReinforcement).memory = sess.memory :=
  rfl

/--
Bonus invariant: Any reinforcement pass (`isReinforcement = true`) preserves every entry
in the word memory map pointwise, even on `.missAnswer` or `.hitAnswer`.
-/
theorem reinforcement_action_preserves_memory_pointwise
    (sess : QuizSession) (wordId : WordId) (ev : SessionEvent) (nowDay : Nat) (id : WordId) :
    (applyQuizAction sess wordId ev nowDay true).memory id = sess.memory id := by
  cases ev <;> simp [applyQuizAction, reinforcement_never_upgrades_mastery]
  all_goals
    split
    · cases h : sess.memory id <;> rfl
    · rfl

end MixReadSpec.ReviewSessionFsm
