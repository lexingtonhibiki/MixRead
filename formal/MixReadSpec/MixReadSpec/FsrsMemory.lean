/-!
# MixRead v3 Formal Specification: FSRS-5 Memory & Finite Dormancy Model

Machine-checked invariants for MixRead's spaced-repetition scheduler (`Fsrs5Scheduler`).

## Correspondence to Kotlin/TypeScript/Swift FSRS-5 Curve
The production schedulers implement the canonical FSRS-5 power-law forgetting curve:
  `R_FSRS5(t, S) = (1 + FACTOR * t / S)^(-0.5)`   where `FACTOR = 19 / 81`, `DECAY = -0.5`.

Squaring both sides yields the exact rational hyperbolic decay:
  `R_FSRS5(t, S)^2 = 1 / (1 + (19 / 81) * t / S) = S / (S + (19 / 81) * t)`.

Because `x ↦ √x` is strictly increasing on `[0, ∞)` and `t ↦ (19 / 81) * t` is a positive
linear rescaling of elapsed time, the monotonicity and boundary properties of `R_FSRS5(t, S)`
match the integer-scaled permille curve:
  `retrievabilityPermille(S, t) = (1000 * S) / (S + t)`
without relying on fragile IEEE-754 floating-point axioms.
-/

namespace MixReadSpec.FsrsMemory

/-- Visibility & lifecycle state of a vocabulary entry across all MixRead clients. -/
inductive WordStatus where
  | active
  | dormant
  | floorExcluded
  | userSuppressed
  deriving DecidableEq, Repr

/-- Clamp a natural number `x` into `[lo, hi]`. -/
def clampNat (x lo hi : Nat) : Nat :=
  if x < lo then lo
  else if hi < x then hi
  else x

/-- Lower and upper bounds (in days) for "Too Easy · Defer Reappearance" finite dormancy. -/
def minEasyDormancyDays : Nat := 30
def maxEasyDormancyDays : Nat := 365

/--
Integer-scaled FSRS-5 retrievability in permille `[0, 1000]`.
Corresponds monotonically to `R(t, S) = (1 + FACTOR * t / S)^(-0.5)` (`FACTOR = 19/81`)
while remaining pure `Nat` arithmetic with zero floating-point axioms.
-/
def retrievabilityPermille (stabilityDays elapsedDays : Nat) : Nat :=
  (1000 * stabilityDays) / (stabilityDays + elapsedDays)

/-- Persistent per-word memory state. -/
structure CardState where
  stabilityDays : Nat
  difficulty : Nat
  streak : Nat
  dueDay : Nat
  intervalDays : Nat
  status : WordStatus
  deriving DecidableEq, Repr

/-- FSRS-5 four-point recall rating scale. -/
inductive Rating where
  | again
  | hard
  | good
  | easy
  deriving DecidableEq, Repr

/--
"Too Easy · Defer Reappearance" transition:
never permanently deletes a word; instead transitions it to `.dormant` with a finite
interval strictly clamped into `[30, 365]` days so it re-enters low-frequency Stage 2 checks.
-/
def deferAsTooEasy (s : CardState) (nowDay : Nat) : CardState :=
  let proposed := 45 + s.stabilityDays * 2 + s.streak * 15
  let clampedInterval := clampNat proposed minEasyDormancyDays maxEasyDormancyDays
  { s with
    intervalDays := clampedInterval
    dueDay := nowDay + clampedInterval
    status := .dormant }

/--
Primary FSRS grading transition.
When `isReinforcement = true` (end-of-batch `+1` reinforcement retry), returns `s` verbatim
so reinforcement practice can never whitewash a first-attempt miss or inflate mastery.
-/
def grade (s : CardState) (r : Rating) (nowDay : Nat) (isReinforcement : Bool) : CardState :=
  if isReinforcement then
    s
  else
    match r with
    | .again =>
      let newS := 1
      let newD := clampNat (s.difficulty + 2) 1 10
      { stabilityDays := newS
        difficulty := newD
        streak := 0
        dueDay := nowDay + newS
        intervalDays := newS
        status := .active }
    | .hard =>
      let newS := clampNat (if s.stabilityDays == 0 then 2 else s.stabilityDays + 1) 1 365
      let newD := clampNat (s.difficulty + 1) 1 10
      { stabilityDays := newS
        difficulty := newD
        streak := s.streak + 1
        dueDay := nowDay + newS
        intervalDays := newS
        status := .active }
    | .good =>
      let newS := clampNat (if s.stabilityDays == 0 then 3 else s.stabilityDays * 2) 1 365
      let newD := clampNat s.difficulty 1 10
      { stabilityDays := newS
        difficulty := newD
        streak := s.streak + 1
        dueDay := nowDay + newS
        intervalDays := newS
        status := .active }
    | .easy =>
      let newS := clampNat (if s.stabilityDays == 0 then 16 else s.stabilityDays * 3) 1 365
      let newD := clampNat (s.difficulty - 1) 1 10
      { stabilityDays := newS
        difficulty := newD
        streak := s.streak + 1
        dueDay := nowDay + newS
        intervalDays := newS
        status := .active }

/-- Update visibility status without mutating learned FSRS memory parameters. -/
def setVisibility (s : CardState) (st : WordStatus) : CardState :=
  { s with status := st }

/-- Restore a dormant or excluded word back to `.active` visibility without losing memory history. -/
def restoreActive (s : CardState) : CardState :=
  { s with status := .active }

/--
Predicate determining whether a card should wake up from finite dormancy for a low-frequency
Stage 2 recheck at `nowDay`.
- `.dormant`: wakes up automatically once `nowDay ≥ s.dueDay` (finite dormancy expiry).
- `.userSuppressed`: explicit permanent user mute — NEVER auto-wakes for any `nowDay`.
- `.active` / `.floorExcluded`: not awaiting dormancy wake-up (`false`).
-/
def shouldWakeDormant (s : CardState) (nowDay : Nat) : Bool :=
  match s.status with
  | .dormant        => decide (s.dueDay ≤ nowDay)
  | .userSuppressed => false
  | .active         => false
  | .floorExcluded  => false

/--
Apply the dormancy wake-up check at `nowDay`: restores `.dormant` cards whose `dueDay` has
expired back to `.active` without mutating learned FSRS memory parameters; leaves all other
cards (including `.userSuppressed`) untouched.
-/
def wakeIfDormancyExpired (s : CardState) (nowDay : Nat) : CardState :=
  if shouldWakeDormant s nowDay then
    restoreActive s
  else
    s

private theorem clampNat_bounds (x lo hi : Nat) (h : lo ≤ hi) :
    lo ≤ clampNat x lo hi ∧ clampNat x lo hi ≤ hi := by
  unfold clampNat
  by_cases h1 : x < lo
  · simp [h1]
    exact h
  · by_cases h2 : hi < x
    · simp [h1, h2]
      exact h
    · simp [h1, h2]
      omega

/--
Theorem 1: Marking a word "Too Easy" ALWAYS yields finite dormancy in `[30, 365]` days
with status `.dormant` (never permanent deletion, never zero-day busy loop).
-/
theorem easy_defer_finite_dormancy (s : CardState) (nowDay : Nat) :
    (deferAsTooEasy s nowDay).status = .dormant ∧
    30 ≤ (deferAsTooEasy s nowDay).intervalDays ∧
    (deferAsTooEasy s nowDay).intervalDays ≤ 365 := by
  unfold deferAsTooEasy minEasyDormancyDays maxEasyDormancyDays
  have hBounds := clampNat_bounds (45 + s.stabilityDays * 2 + s.streak * 15) 30 365 (by omega)
  exact ⟨rfl, hBounds.1, hBounds.2⟩

/-- Corollary: `deferAsTooEasy` schedules `dueDay` within `[nowDay + 30, nowDay + 365]`. -/
theorem easy_defer_due_in_window (s : CardState) (nowDay : Nat) :
    nowDay + 30 ≤ (deferAsTooEasy s nowDay).dueDay ∧
    (deferAsTooEasy s nowDay).dueDay ≤ nowDay + 365 := by
  unfold deferAsTooEasy minEasyDormancyDays maxEasyDormancyDays
  dsimp only
  have hBounds := clampNat_bounds (45 + s.stabilityDays * 2 + s.streak * 15) 30 365 (by omega)
  omega

/--
Theorem 2: End-of-batch reinforcement retries (`isReinforcement = true`) leave `CardState`
strictly invariant, regardless of rating or timestamp.
-/
theorem reinforcement_never_upgrades_mastery (s : CardState) (r : Rating) (nowDay : Nat) :
    grade s r nowDay true = s :=
  rfl

/--
Theorem 3: Floor-exclusion visibility toggling is 100% lossless and reversible:
restoring `.active` preserves `stabilityDays`, `difficulty`, and `streak` verbatim.
-/
theorem floor_exclusion_reversible (s : CardState) :
    let s' := setVisibility s .floorExcluded
    (restoreActive s').stabilityDays = s.stabilityDays ∧
    (restoreActive s').difficulty = s.difficulty ∧
    (restoreActive s').streak = s.streak ∧
    (restoreActive s').status = .active :=
  ⟨rfl, rfl, rfl, rfl⟩

/-- Corollary: Restoring a deferred dormant card also preserves all learned memory fields. -/
theorem dormancy_restore_preserves_memory (s : CardState) (nowDay : Nat) :
    let s' := deferAsTooEasy s nowDay
    (restoreActive s').stabilityDays = s.stabilityDays ∧
    (restoreActive s').difficulty = s.difficulty ∧
    (restoreActive s').streak = s.streak ∧
    (restoreActive s').status = .active :=
  ⟨rfl, rfl, rfl, rfl⟩

private theorem nat_div_anti_right {a d₁ d₂ : Nat} (hd₁ : 0 < d₁) (hle : d₁ ≤ d₂) :
    a / d₂ ≤ a / d₁ := by
  have h1 : (a / d₂) * d₂ ≤ a := Nat.div_mul_le_self a d₂
  have h2 : (a / d₂) * d₁ ≤ (a / d₂) * d₂ := Nat.mul_le_mul_left (a / d₂) hle
  have h3 : (a / d₂) * d₁ ≤ a := Nat.le_trans h2 h1
  exact (Nat.le_div_iff_mul_le hd₁).mpr h3

/--
Theorem 4: Retrievability is monotonically non-increasing in elapsed time for every
positive stability `S > 0`.
-/
theorem retrievability_monotone_decreasing :
    ∀ S t₁ t₂, 0 < S → t₁ ≤ t₂ →
      retrievabilityPermille S t₂ ≤ retrievabilityPermille S t₁ := by
  intro S t₁ t₂ hS ht
  unfold retrievabilityPermille
  apply nat_div_anti_right
  · omega
  · omega

/-- Retrievability at zero elapsed days is exactly `1000` permille (`1.0`) for `S > 0`. -/
theorem retrievability_at_zero (S : Nat) (hS : 0 < S) :
    retrievabilityPermille S 0 = 1000 := by
  unfold retrievabilityPermille
  rw [Nat.add_zero, Nat.mul_div_cancel 1000 hS]

/-- Retrievability is always bounded above by `1000` permille (`1.0`). -/
theorem retrievability_le_1000 (S t : Nat) :
    retrievabilityPermille S t ≤ 1000 := by
  cases S with
  | zero =>
    simp [retrievabilityPermille]
  | succ k =>
    have hPos : 0 < Nat.succ k := Nat.succ_pos k
    have hMono := retrievability_monotone_decreasing (Nat.succ k) 0 t hPos (Nat.zero_le t)
    rw [retrievability_at_zero (Nat.succ k) hPos] at hMono
    exact hMono

/--
Theorem 5: Finite dormancy wake-up vs. permanent user suppression.
1. Any card in `.dormant` status transitions to wake-up recheck (`shouldWakeDormant s nowDay = true`
   and `(wakeIfDormancyExpired s nowDay).status = .active`) whenever `nowDay ≥ s.dueDay`.
2. Any card in `.userSuppressed` status (explicit permanent mute) NEVER auto-wakes
   (`shouldWakeDormant sup nowDay = false` and `wakeIfDormancyExpired sup nowDay = sup`) for any `nowDay`.
-/
theorem dormant_word_wakes_on_expiry (s sup : CardState) (nowDay : Nat) :
    (s.status = .dormant → s.dueDay ≤ nowDay →
      shouldWakeDormant s nowDay = true ∧ (wakeIfDormancyExpired s nowDay).status = .active) ∧
    (sup.status = .userSuppressed →
      shouldWakeDormant sup nowDay = false ∧ wakeIfDormancyExpired sup nowDay = sup) := by
  constructor
  · intro hStatus hDue
    simp [wakeIfDormancyExpired, restoreActive, shouldWakeDormant, hStatus, hDue]
  · intro hSup
    simp [wakeIfDormancyExpired, shouldWakeDormant, hSup]

/--
Corollary: A card deferred via "Too Easy" (`deferAsTooEasy s startDay`) is guaranteed to
wake up automatically once `nowDay ≥ startDay + 365`, whereas `setVisibility s .userSuppressed`
never auto-wakes for any `nowDay`.
-/
theorem easy_defer_eventually_wakes (s : CardState) (startDay nowDay : Nat)
    (hAfter : startDay + 365 ≤ nowDay) :
    shouldWakeDormant (deferAsTooEasy s startDay) nowDay = true ∧
    shouldWakeDormant (setVisibility s .userSuppressed) nowDay = false := by
  have hWin := easy_defer_due_in_window s startDay
  have hDorm := easy_defer_finite_dormancy s startDay
  have hWake :=
    dormant_word_wakes_on_expiry (deferAsTooEasy s startDay) (setVisibility s .userSuppressed) nowDay
  refine ⟨(hWake.1 hDorm.1 (by omega)).1, (hWake.2 rfl).1⟩

end MixReadSpec.FsrsMemory
