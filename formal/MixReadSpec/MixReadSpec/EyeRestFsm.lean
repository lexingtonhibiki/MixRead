/-!
# MixRead v3.2 Formal Specification: Eye-Rest Boundary-Deferred FSM

Machine-checked invariants for MixRead's non-intrusive eye-rest reminder state machine:
1. `timer_expiry_never_interrupts_mid_page`: Reading timer ticks from `.reading` can only
   stay in `.reading` or arm `.pendingBoundary` — they never jump mid-page into `.resting`
   or `.restCompleteEncouragement`.
2. `encouragement_only_after_countdown_zero` & `rest_tick_completes_iff_final`: The calm
   rest-complete encouragement state is shown strictly in `.restCompleteEncouragement`, and
   a rest tick enters it from `.resting r` if and only if `r ≤ 1`.
3. `skip_increments_counter_and_resets_non_blocking`: Skipping eye rest always returns
   immediately to `.reading`, resets `elapsedReadSec` to `0`, and increments `skipsToday`.
4. `page_boundary_triggers_rest_only_when_pending`: Reaching a page boundary transitions
   `.pendingBoundary` to `.resting st.restDurationSec`, and leaves `.reading` untouched.

Pure Lean 4 (Init / core only, zero Mathlib, zero `sorry`, zero custom axioms).
-/

namespace MixReadSpec.EyeRestFsm

/-- Lifecycle phases of the boundary-deferred eye-rest controller. -/
inductive EyeRestPhase where
  | reading
  | pendingBoundary
  | resting (remainingSec : Nat)
  | restCompleteEncouragement
  deriving DecidableEq, Repr

/-- Complete pure state of the eye-rest timer and rest-break controller. -/
structure EyeRestState where
  phase : EyeRestPhase
  elapsedReadSec : Nat
  intervalSec : Nat
  restDurationSec : Nat
  skipsToday : Nat
  deriving DecidableEq, Repr

/-- Whether the post-rest encouragement banner/card may be shown. -/
def canShowEncouragement (st : EyeRestState) : Bool :=
  match st.phase with
  | .restCompleteEncouragement => true
  | _ => false

/--
Advance active reading time by `deltaSec`.
When enabled and currently `.reading`, crossing a positive `intervalSec` transitions only to
`.pendingBoundary` (deferring the actual rest interstitial until the next natural page turn).
-/
def onReadTick (st : EyeRestState) (deltaSec : Nat) (enabled : Bool) : EyeRestState :=
  if !enabled then
    st
  else
    match st.phase with
    | .reading =>
        let next := st.elapsedReadSec + deltaSec
        if st.intervalSec > 0 ∧ next ≥ st.intervalSec then
          { st with phase := .pendingBoundary, elapsedReadSec := next }
        else
          { st with elapsedReadSec := next }
    | _ => st

/--
Handle a natural page boundary (page turn / chapter transition).
Triggers `.resting st.restDurationSec` with `elapsedReadSec := 0` strictly when a rest
reminder was armed in `.pendingBoundary`; otherwise leaves state unchanged.
-/
def onPageBoundary (st : EyeRestState) : EyeRestState :=
  match st.phase with
  | .pendingBoundary => { st with phase := .resting st.restDurationSec, elapsedReadSec := 0 }
  | _ => st

/--
Advance the active rest countdown by one second.
Transitions to `.restCompleteEncouragement` once `remainingSec ≤ 1`; otherwise decrements.
-/
def onRestTick (st : EyeRestState) : EyeRestState :=
  match st.phase with
  | .resting r =>
      if r ≤ 1 then
        { st with phase := .restCompleteEncouragement }
      else
        { st with phase := .resting (r - 1) }
  | _ => st

/-- Non-blocking skip: returns straight to `.reading`, resets reading timer, and logs a skip. -/
def onSkip (st : EyeRestState) : EyeRestState :=
  { st with phase := .reading, elapsedReadSec := 0, skipsToday := st.skipsToday + 1 }

/-- Resume reading cleanly after viewing the rest-complete encouragement state. -/
def onResumeFromEncouragement (st : EyeRestState) : EyeRestState :=
  { st with phase := .reading, elapsedReadSec := 0 }

/--
Theorem 1: Reading timer expiry NEVER interrupts the user mid-page.
From `.reading`, `onReadTick` can only remain in `.reading` or enter `.pendingBoundary`.
-/
theorem timer_expiry_never_interrupts_mid_page :
    ∀ (st : EyeRestState) (delta : Nat) (enabled : Bool),
      st.phase = .reading →
        (onReadTick st delta enabled).phase = .reading ∨
        (onReadTick st delta enabled).phase = .pendingBoundary := by
  intro st delta enabled hPhase
  cases enabled
  · left
    simp [onReadTick, hPhase]
  · unfold onReadTick
    simp only [Bool.not_true, Bool.false_eq_true, ↓reduceIte, hPhase]
    split
    · exact Or.inr rfl
    · exact Or.inl rfl

/--
Theorem 2: Post-rest encouragement may be displayed if and only if the FSM is in
`.restCompleteEncouragement`.
-/
theorem encouragement_only_after_countdown_zero :
    ∀ (st : EyeRestState),
      canShowEncouragement st = true ↔ st.phase = .restCompleteEncouragement := by
  intro st
  cases h : st.phase <;> simp [canShowEncouragement, h]

/--
Theorem 3: From `.resting r`, a rest tick transitions to `.restCompleteEncouragement`
if and only if the countdown is on its final tick (`r ≤ 1`).
-/
theorem rest_tick_completes_iff_final :
    ∀ (st : EyeRestState) (r : Nat),
      st.phase = .resting r →
        ((onRestTick st).phase = .restCompleteEncouragement ↔ r ≤ 1) := by
  intro st r hPhase
  simp only [onRestTick, hPhase]
  split
  · rename_i hLe
    exact ⟨fun _ => hLe, fun _ => rfl⟩
  · rename_i hNotLe
    constructor
    · intro h
      cases h
    · intro hLe
      exact absurd hLe hNotLe

/--
Theorem 4: Skipping an eye rest is always non-blocking: it transitions to `.reading`,
increments `skipsToday` by `1`, and resets `elapsedReadSec` to `0`.
-/
theorem skip_increments_counter_and_resets_non_blocking :
    ∀ (st : EyeRestState),
      (onSkip st).phase = .reading ∧
      (onSkip st).skipsToday = st.skipsToday + 1 ∧
      (onSkip st).elapsedReadSec = 0 := by
  intro st
  exact ⟨rfl, rfl, rfl⟩

/--
Theorem 5: Page boundaries trigger `.resting st.restDurationSec` when `.pendingBoundary`
is armed, and never disturb `.reading`.
-/
theorem page_boundary_triggers_rest_only_when_pending :
    ∀ (st : EyeRestState),
      (st.phase = .pendingBoundary → (onPageBoundary st).phase = .resting st.restDurationSec) ∧
      (st.phase = .reading → (onPageBoundary st).phase = .reading) := by
  intro st
  constructor
  · intro hPending
    unfold onPageBoundary
    rw [hPending]
  · intro hReading
    unfold onPageBoundary
    rw [hReading]
    exact hReading

end MixReadSpec.EyeRestFsm
