/-
  MixRead v3 Formal Specification: Sparse Inline Matcher Safety
  Pure Lean 4 (Init / core only, zero Mathlib, zero sorry, zero custom axioms).
-/

namespace MixReadSpec.MatcherSafety

/-- A valid half-open character interval `[start, stop)` with `start < stop`. -/
structure TextSpan where
  start : Nat
  stop : Nat
  valid : start < stop

/-- Two half-open spans `[a.start, a.stop)` and `[b.start, b.stop)` overlap iff neither ends at or before the other starts. -/
def overlaps (a b : TextSpan) : Prop :=
  a.start < b.stop ∧ b.start < a.stop

/-- Decidable Boolean predicate equivalent to `overlaps`. -/
def overlapsBool (a b : TextSpan) : Bool :=
  decide (a.start < b.stop) && decide (b.start < a.stop)

theorem overlapsBool_eq_false_not_overlaps (a b : TextSpan)
    (h : overlapsBool a b = false) : ¬ overlaps a b := by
  intro ⟨h1, h2⟩
  unfold overlapsBool at h
  simp [h1, h2] at h

/-- Returns `true` iff `s` overlaps at least one span in `protectedSpans`. -/
def intersectsAny : List TextSpan → TextSpan → Bool
  | [], _ => false
  | p :: ps, s => overlapsBool s p || intersectsAny ps s

theorem intersectsAny_eq_false_not_overlaps :
    ∀ (ps : List TextSpan) (s : TextSpan),
      intersectsAny ps s = false → ∀ p, p ∈ ps → ¬ overlaps s p
  | [], _, _, _, hmem => by cases hmem
  | p :: ps, s, h, q, hmem => by
      simp only [intersectsAny, Bool.or_eq_false_iff] at h
      cases hmem with
      | head =>
          exact overlapsBool_eq_false_not_overlaps s p h.1
      | tail _ htail =>
          exact intersectsAny_eq_false_not_overlaps ps s h.2 q htail

/-- Checks whether candidate `s` respects the minimum start offset required after the previous selected span. -/
def gapAllowed (minStart : Option Nat) (s : TextSpan) : Bool :=
  match minStart with
  | none => true
  | some bound => decide (bound ≤ s.start)

/--
  Sorted-order greedy non-overlapping selector helper:
  - rejects candidates overlapping any protected span (`!intersectsAny protectedSpans s`),
  - rejects candidates violating `prev.stop + minGap ≤ s.start` (`gapAllowed minStart s`),
  - stops once `remaining` reaches `0` (equivalent to `acc.length < cap`).
-/
def selectSpansAux
    (protectedSpans : List TextSpan)
    (minGap : Nat)
    (minStart : Option Nat)
    (remaining : Nat) : List TextSpan → List TextSpan
  | [] => []
  | s :: rest =>
      match remaining with
      | 0 => []
      | remaining' + 1 =>
          if !intersectsAny protectedSpans s && gapAllowed minStart s then
            s :: selectSpansAux protectedSpans minGap (some (s.stop + minGap)) remaining' rest
          else
            selectSpansAux protectedSpans minGap minStart (remaining' + 1) rest

/-- Greedy non-overlapping span selector enforcing protected-span shielding, minimum gap, and density cap. -/
def selectSpans
    (protectedSpans : List TextSpan)
    (minGap cap : Nat)
    (candidates : List TextSpan) : List TextSpan :=
  selectSpansAux protectedSpans minGap none cap candidates

theorem selectSpansAux_length_le
    (protectedSpans : List TextSpan) (minGap : Nat) :
    ∀ (candidates : List TextSpan) (minStart : Option Nat) (remaining : Nat),
      (selectSpansAux protectedSpans minGap minStart remaining candidates).length ≤ remaining
  | [], _, _ => by simp [selectSpansAux]
  | _ :: _, _, 0 => by simp [selectSpansAux]
  | s :: rest, minStart, remaining' + 1 => by
      simp only [selectSpansAux]
      split
      · simp only [List.length_cons]
        have ih := selectSpansAux_length_le protectedSpans minGap rest (some (s.stop + minGap)) remaining'
        omega
      · exact selectSpansAux_length_le protectedSpans minGap rest minStart (remaining' + 1)

/-- The number of selected spans never exceeds `cap`. -/
theorem selected_respects_cap
    (protectedSpans : List TextSpan) (minGap cap : Nat) (candidates : List TextSpan) :
    (selectSpans protectedSpans minGap cap candidates).length ≤ cap :=
  selectSpansAux_length_le protectedSpans minGap candidates none cap

theorem selectSpansAux_never_intersects_protected
    (protectedSpans : List TextSpan) (minGap : Nat) :
    ∀ (candidates : List TextSpan) (minStart : Option Nat) (remaining : Nat) (s : TextSpan),
      s ∈ selectSpansAux protectedSpans minGap minStart remaining candidates →
      ∀ p, p ∈ protectedSpans → ¬ overlaps s p
  | [], _, _, _, hmem => by
      simp [selectSpansAux] at hmem
  | _ :: _, _, 0, _, hmem => by
      simp [selectSpansAux] at hmem
  | c :: rest, minStart, remaining' + 1, s, hmem => by
      intro p hp
      simp only [selectSpansAux] at hmem
      split at hmem
      · rename_i hcond
        simp only [Bool.and_eq_true, Bool.not_eq_true'] at hcond
        cases hmem with
        | head =>
            exact intersectsAny_eq_false_not_overlaps protectedSpans c hcond.1 p hp
        | tail _ htail =>
            exact selectSpansAux_never_intersects_protected
              protectedSpans minGap rest (some (c.stop + minGap)) remaining' s htail p hp
      · exact selectSpansAux_never_intersects_protected
          protectedSpans minGap rest minStart (remaining' + 1) s hmem p hp

/-- No selected span ever overlaps any protected span (code, URL, compound shield, courtesy name, etc.). -/
theorem selected_never_intersects_protected
    (protectedSpans : List TextSpan) (minGap cap : Nat) (candidates : List TextSpan) :
    ∀ s, s ∈ selectSpans protectedSpans minGap cap candidates →
      ∀ p, p ∈ protectedSpans → ¬ overlaps s p :=
  selectSpansAux_never_intersects_protected protectedSpans minGap candidates none cap

/-- Any span selected with `minStart = some bound` starts at or after `bound`. -/
theorem selectSpansAux_lower_bound
    (protectedSpans : List TextSpan) (minGap : Nat) :
    ∀ (candidates : List TextSpan) (bound remaining : Nat) (x : TextSpan),
      x ∈ selectSpansAux protectedSpans minGap (some bound) remaining candidates →
      bound ≤ x.start
  | [], _, _, _, hmem => by
      simp [selectSpansAux] at hmem
  | _ :: _, _, 0, _, hmem => by
      simp [selectSpansAux] at hmem
  | c :: rest, bound, remaining' + 1, x, hmem => by
      simp only [selectSpansAux] at hmem
      split at hmem
      · rename_i hcond
        simp only [Bool.and_eq_true, gapAllowed, decide_eq_true_eq] at hcond
        cases hmem with
        | head =>
            exact hcond.2
        | tail _ htail =>
            have ih := selectSpansAux_lower_bound
              protectedSpans minGap rest (c.stop + minGap) remaining' x htail
            have hc : c.start < c.stop := c.valid
            omega
      · exact selectSpansAux_lower_bound
          protectedSpans minGap rest bound (remaining' + 1) x hmem

/-- Separation by `minGap` implies strict non-overlap. -/
theorem gap_implies_not_overlaps {a b : TextSpan} {minGap : Nat}
    (h : a.stop + minGap ≤ b.start) : ¬ overlaps a b := by
  intro ⟨_, hba⟩
  omega

/-- Inductive pairwise separation invariant for output lists. -/
inductive AllSeparated (minGap : Nat) : List TextSpan → Prop where
  | nil : AllSeparated minGap []
  | cons {a : TextSpan} {bs : List TextSpan} :
      (∀ b, b ∈ bs → a.stop + minGap ≤ b.start) →
      AllSeparated minGap bs →
      AllSeparated minGap (a :: bs)

theorem selectSpansAux_allSeparated
    (protectedSpans : List TextSpan) (minGap : Nat) :
    ∀ (candidates : List TextSpan) (minStart : Option Nat) (remaining : Nat),
      AllSeparated minGap (selectSpansAux protectedSpans minGap minStart remaining candidates)
  | [], _, _ => by
      simp only [selectSpansAux]
      exact AllSeparated.nil
  | _ :: _, _, 0 => by
      simp only [selectSpansAux]
      exact AllSeparated.nil
  | c :: rest, minStart, remaining' + 1 => by
      simp only [selectSpansAux]
      split
      · refine AllSeparated.cons ?_ ?_
        · intro b hb
          exact selectSpansAux_lower_bound
            protectedSpans minGap rest (c.stop + minGap) remaining' b hb
        · exact selectSpansAux_allSeparated
            protectedSpans minGap rest (some (c.stop + minGap)) remaining'
      · exact selectSpansAux_allSeparated
          protectedSpans minGap rest minStart (remaining' + 1)

theorem selected_all_separated
    (protectedSpans : List TextSpan) (minGap cap : Nat) (candidates : List TextSpan) :
    AllSeparated minGap (selectSpans protectedSpans minGap cap candidates) :=
  selectSpansAux_allSeparated protectedSpans minGap candidates none cap

theorem list_getElem?_mem {α : Type} :
    ∀ (l : List α) (k : Nat) (v : α), l[k]? = some v → v ∈ l
  | [], _, _, h => by simp at h
  | x :: xs, 0, v, h => by
      simp at h
      subst h
      exact List.Mem.head xs
  | x :: xs, k + 1, v, h => by
      simp at h
      exact List.Mem.tail x (list_getElem?_mem xs k v h)

theorem allSeparated_getElem? {minGap : Nat} {xs : List TextSpan}
    (hsep : AllSeparated minGap xs) :
    ∀ (i j : Nat) (a b : TextSpan),
      i < j → xs[i]? = some a → xs[j]? = some b →
      a.stop + minGap ≤ b.start ∧ ¬ overlaps a b := by
  induction hsep with
  | nil =>
      intro i j a b _ ha _
      simp at ha
  | @cons x rest hall _ ih =>
      intro i j a b hij ha hb
      cases i with
      | zero =>
          simp at ha
          subst ha
          cases j with
          | zero => omega
          | succ j' =>
              simp at hb
              have hmem : b ∈ rest := list_getElem?_mem rest j' b hb
              have hgap : x.stop + minGap ≤ b.start := hall b hmem
              exact ⟨hgap, gap_implies_not_overlaps hgap⟩
      | succ i' =>
          cases j with
          | zero => omega
          | succ j' =>
              simp at ha hb
              exact ih i' j' a b (by omega) ha hb

/--
  Every ordered pair `(a, b)` in the selected output satisfies `a.stop + minGap ≤ b.start`,
  which strictly implies `¬ overlaps a b` (disjoint and strictly sorted).
-/
theorem selected_disjoint_and_sorted
    (protectedSpans : List TextSpan) (minGap cap : Nat) (candidates : List TextSpan) :
    let out := selectSpans protectedSpans minGap cap candidates
    ∀ (i j : Nat) (a b : TextSpan),
      i < j → out[i]? = some a → out[j]? = some b →
      a.stop + minGap ≤ b.start ∧ ¬ overlaps a b :=
  allSeparated_getElem? (selected_all_separated protectedSpans minGap cap candidates)

end MixReadSpec.MatcherSafety
