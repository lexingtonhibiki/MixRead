/-!
# MixRead v3 Formal Specification: Vocabulary Assessment (Yes/No + Pseudoword Guess-Correction)

Machine-checked psychometric scoring and adaptive window recommendation invariants for
MixRead's Read-Frog-inspired Yes/No + Pseudoword Guess-Correction vocabulary assessment.

All rates are represented in pure constructive `Nat` permille arithmetic (`0..1000`, where
`1000` corresponds to `1.0` / `100%`) with zero floating-point axioms, zero Mathlib,
zero `sorry`, and zero custom axioms:
1. `guess_corrected_rate_bounded`: For all `h f : Nat`, `guessCorrectedRate h f ≤ 1000`.
2. `high_false_alarm_invalidates`: Whenever `fakeTotal > 0` and `2 * fakeYes > fakeTotal`
   (false-alarm rate strictly exceeds 50%), `isReliable fakeYes fakeTotal = false`.
3. `estimate_bounded_by_corpus`: For any 6 band rates, `estimateVocab [r1, ..., r6] ≤ 20000`
   (bounded by the sum of `bandWeights`).
4. `recommended_window_valid`: For every reliability flag and mastered-band streak, the
   recommended band window `(fl, cl)` satisfies `1 ≤ fl ∧ fl ≤ cl ∧ cl ≤ 6`.
-/

namespace MixReadSpec.VocabAssessment

/--
Corpus word-count weights across the 6 frequency bands (Band 1 .. Band 6).
Total corpus size = `1000 + 1500 + 2000 + 3000 + 5000 + 7500 = 20000`.
-/
def bandWeights : List Nat := [1000, 1500, 2000, 3000, 5000, 7500]

/--
Psychometric reliability check against pseudoword false alarms.
Returns `true` when no pseudowords were presented (`fakeTotal = 0`) or when at most half
of the pseudowords were falsely claimed as known (`2 * fakeYes ≤ fakeTotal`); returns `false`
whenever the false-alarm rate strictly exceeds 50%.
-/
def isReliable (fakeYes fakeTotal : Nat) : Bool :=
  fakeTotal == 0 || decide (2 * fakeYes ≤ fakeTotal)

/--
Integer-scaled Abbott / Yes-No guess-correction formula in permille `[0, 1000]`:
  `p_corr = (hit - fake) / (1 - fake)`
Returns `0` when `hitRate ≤ fakeRate` or `fakeRate ≥ 1000`, and clamps to `1000` otherwise.
-/
def guessCorrectedRate (hitRate fakeRate : Nat) : Nat :=
  if hitRate ≤ fakeRate ∨ fakeRate ≥ 1000 then
    0
  else
    min 1000 (((hitRate - fakeRate) * 1000) / (1000 - fakeRate))

/--
Weighted sum over frequency bands, adding `(w * min 1000 r) / 1000` for each `(weight, rate)` pair.
-/
def weightedBandSum : List Nat → List Nat → Nat
  | [], _ => 0
  | _, [] => 0
  | w :: ws, r :: rs => (w * min 1000 r) / 1000 + weightedBandSum ws rs

/-- Estimated vocabulary size across the 6 canonical corpus frequency bands. -/
def estimateVocab (bandRates : List Nat) : Nat :=
  weightedBandSum bandWeights bandRates

/--
Recommend an initial active reading difficulty window `(floor, ceil)` within bands `1..6`.
- Unreliable assessments fall back to the full unclipped window `(1, 6)`.
- Reliable assessments start at `floor = min 5 (max 1 (consecutiveMastered + 1))` and span
  up to `ceil = min 6 (floor + 2)`.
-/
def recommendWindow (reliable : Bool) (consecutiveMastered : Nat) : Nat × Nat :=
  if !reliable then
    (1, 6)
  else
    let floor := min 5 (max 1 (consecutiveMastered + 1))
    let ceil := min 6 (floor + 2)
    (floor, ceil)

private def listSum : List Nat → Nat
  | [] => 0
  | x :: xs => x + listSum xs

private theorem nat_div_le_of_le_mul {a d k : Nat} (hd : 0 < d) (h : a ≤ k * d) :
    a / d ≤ k := by
  by_cases hgt : k < a / d
  · have h1 : (k + 1) * d ≤ (a / d) * d := Nat.mul_le_mul_right d hgt
    have h2 : (a / d) * d ≤ a := Nat.div_mul_le_self a d
    have h3 : (k + 1) * d ≤ k * d := Nat.le_trans h1 (Nat.le_trans h2 h)
    rw [Nat.add_mul, Nat.one_mul] at h3
    omega
  · omega

private theorem weightedBandTerm_le_weight (w r : Nat) :
    (w * min 1000 r) / 1000 ≤ w := by
  have hMin : min 1000 r ≤ 1000 := Nat.min_le_left 1000 r
  have hMul : w * min 1000 r ≤ w * 1000 := Nat.mul_le_mul_left w hMin
  exact nat_div_le_of_le_mul (by omega) hMul

private theorem weightedBandSum_le_listSum :
    ∀ (ws rs : List Nat), weightedBandSum ws rs ≤ listSum ws
  | [], _ => by simp [weightedBandSum, listSum]
  | w :: ws, [] => by simp [weightedBandSum, listSum]
  | w :: ws, r :: rs => by
    unfold weightedBandSum listSum
    have hHead : (w * min 1000 r) / 1000 ≤ w := weightedBandTerm_le_weight w r
    have hTail : weightedBandSum ws rs ≤ listSum ws := weightedBandSum_le_listSum ws rs
    exact Nat.add_le_add hHead hTail

/--
Theorem 1: The guess-corrected permille rate is always bounded above by `1000` (`100%`),
for arbitrary `hitRate` and `fakeRate`.
-/
theorem guess_corrected_rate_bounded :
    ∀ h f : Nat, guessCorrectedRate h f ≤ 1000 := by
  intro h f
  unfold guessCorrectedRate
  split
  · omega
  · exact Nat.min_le_left 1000 _

/--
Corollary: When `hitRate ≤ 1000` and `fakeRate < hitRate`, the raw Abbott quotient
`((hitRate - fakeRate) * 1000) / (1000 - fakeRate)` is intrinsically `≤ 1000` before clamping.
-/
theorem raw_guess_corrected_quotient_le_1000 (h f : Nat) (hLe : h ≤ 1000) (hGt : f < h) :
    ((h - f) * 1000) / (1000 - f) ≤ 1000 := by
  have hDenPos : 0 < 1000 - f := by omega
  have hNumLe : (h - f) * 1000 ≤ 1000 * (1000 - f) := by
    rw [Nat.mul_comm 1000 (1000 - f)]
    exact Nat.mul_le_mul_right 1000 (by omega)
  exact nat_div_le_of_le_mul hDenPos hNumLe

/--
Theorem 2: High pseudoword false-alarm rate (`fakeTotal > 0` and `2 * fakeYes > fakeTotal`)
strictly invalidates assessment reliability (`isReliable fakeYes fakeTotal = false`).
-/
theorem high_false_alarm_invalidates :
    ∀ fakeYes fakeTotal : Nat,
      fakeTotal > 0 → 2 * fakeYes > fakeTotal →
        isReliable fakeYes fakeTotal = false := by
  intro fakeYes fakeTotal hPos hHigh
  unfold isReliable
  have hNe : (fakeTotal == 0) = false := by
    simp only [beq_eq_false_iff_ne]
    omega
  have hNotLe : decide (2 * fakeYes ≤ fakeTotal) = false := by
    simp only [decide_eq_false_iff_not]
    omega
  simp [hNe, hNotLe]

/--
Theorem 3: Estimated vocabulary size across the 6 frequency bands never exceeds the total
corpus capacity of `20000` words, regardless of raw band rate inputs.
-/
theorem estimate_bounded_by_corpus :
    ∀ r1 r2 r3 r4 r5 r6 : Nat,
      estimateVocab [r1, r2, r3, r4, r5, r6] ≤ 20000 := by
  intro r1 r2 r3 r4 r5 r6
  exact weightedBandSum_le_listSum bandWeights [r1, r2, r3, r4, r5, r6]

/-- Corollary: `estimateVocab` is bounded by `20000` for any list of band rates of any length. -/
theorem estimate_bounded_by_corpus_any (bandRates : List Nat) :
    estimateVocab bandRates ≤ 20000 :=
  weightedBandSum_le_listSum bandWeights bandRates

/--
Theorem 4: The recommended reading window `(fl, cl)` is always a valid non-empty sub-interval
of the 6-band scale: `1 ≤ fl ≤ cl ≤ 6`.
-/
theorem recommended_window_valid :
    ∀ reliable : Bool, ∀ m : Nat,
      let (fl, cl) := recommendWindow reliable m
      1 ≤ fl ∧ fl ≤ cl ∧ cl ≤ 6 := by
  intro reliable m
  cases reliable
  · simp [recommendWindow]
  · simp only [recommendWindow, Bool.not_true, Bool.false_eq_true, ↓reduceIte]
    omega

end MixReadSpec.VocabAssessment
