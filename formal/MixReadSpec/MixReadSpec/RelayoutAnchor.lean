/-
  MixRead v3 Formal Specification: Relayout Anchor Preservation
  Pure Lean 4 (Init / core only, zero Mathlib, zero sorry, zero custom axioms).
-/

namespace MixReadSpec.RelayoutAnchor

/-- A non-empty half-open page span `[start, stop)` in chapter character offsets. -/
structure PageSpan where
  start : Nat
  stop : Nat
  nonempty : start < stop

/--
  Contiguous non-empty cover of the half-open interval `[cursor, totalLen)`:
  each page begins where the previous page ended, and the final page ends at `totalLen`.
-/
inductive ValidPaginationFrom : Nat → Nat → List PageSpan → Prop where
  | nil (cursor : Nat) : ValidPaginationFrom cursor cursor []
  | cons {cursor totalLen : Nat} {p : PageSpan} {rest : List PageSpan} :
      p.start = cursor →
      ValidPaginationFrom p.stop totalLen rest →
      ValidPaginationFrom cursor totalLen (p :: rest)

/-- A valid pagination of a chapter of length `totalLen` covers `[0, totalLen)` contiguously. -/
def ValidPagination (totalLen : Nat) (pages : List PageSpan) : Prop :=
  ValidPaginationFrom 0 totalLen pages

/-- Returns the 0-based page index containing character offset `anchor`. -/
def resolvePageForAnchor (pages : List PageSpan) (anchor : Nat) : Nat :=
  match pages with
  | [] => 0
  | p :: rest =>
      if anchor < p.stop then
        0
      else
        resolvePageForAnchor rest anchor + 1

theorem validPaginationFrom_bounds {cursor totalLen : Nat} {pages : List PageSpan}
    (h : ValidPaginationFrom cursor totalLen pages) : cursor ≤ totalLen := by
  induction h with
  | nil _ => exact Nat.le_refl _
  | @cons cursor totalLen p rest hstart _ ih =>
      have hp : p.start < p.stop := p.nonempty
      omega

theorem validPaginationFrom_getElem?_bounds {cursor totalLen : Nat} {pages : List PageSpan}
    (h : ValidPaginationFrom cursor totalLen pages) :
    ∀ (idx : Nat) (p : PageSpan),
      pages[idx]? = some p → cursor ≤ p.start ∧ p.stop ≤ totalLen := by
  induction h with
  | nil _ =>
      intro idx p hp
      simp at hp
  | @cons cursor totalLen q rest hstart hrest ih =>
      intro idx p hp
      cases idx with
      | zero =>
          simp at hp
          subst hp
          have hle := validPaginationFrom_bounds hrest
          omega
      | succ idx' =>
          simp at hp
          have ⟨h1, h2⟩ := ih idx' p hp
          have hq : q.start < q.stop := q.nonempty
          omega

theorem resolvePageForAnchor_validFrom {cursor totalLen anchor : Nat} {pages : List PageSpan}
    (hvalid : ValidPaginationFrom cursor totalLen pages)
    (hlo : cursor ≤ anchor)
    (hhi : anchor < totalLen) :
    let idx := resolvePageForAnchor pages anchor
    idx < pages.length ∧
      ∃ p, pages[idx]? = some p ∧ p.start ≤ anchor ∧ anchor < p.stop := by
  induction hvalid with
  | nil _ =>
      omega
  | @cons cursor totalLen p rest hstart hrest ih =>
      by_cases hlt : anchor < p.stop
      · simp only [resolvePageForAnchor, hlt, ↓reduceIte]
        refine ⟨by simp, p, by simp, ?_, hlt⟩
        omega
      · simp only [resolvePageForAnchor, hlt, ↓reduceIte]
        have hlo' : p.stop ≤ anchor := by omega
        have ⟨hlen, q, hq, hqlo, hqhi⟩ := ih hlo' hhi
        refine ⟨?_, q, ?_, hqlo, hqhi⟩
        · simp only [List.length_cons]
          omega
        · simpa using hq

/--
  Main relayout anchor preservation theorem:
  For any valid pagination of `[0, totalLen)` and any in-bounds character offset `anchor < totalLen`,
  `resolvePageForAnchor pages anchor` returns a valid index `idx < pages.length` whose page `p`
  contains `anchor` (`p.start ≤ anchor ∧ anchor < p.stop`).
-/
theorem relayout_preserves_anchor
    (pages : List PageSpan) (totalLen anchor : Nat)
    (hvalid : ValidPagination totalLen pages)
    (hanchor : anchor < totalLen) :
    let idx := resolvePageForAnchor pages anchor
    idx < pages.length ∧
      ∃ p, pages[idx]? = some p ∧ p.start ≤ anchor ∧ anchor < p.stop :=
  resolvePageForAnchor_validFrom hvalid (Nat.zero_le anchor) hanchor

/-- Uniqueness: at most one page in a valid pagination can contain a given character offset `anchor`. -/
theorem validPaginationFrom_page_unique {cursor totalLen anchor : Nat} {pages : List PageSpan}
    (hvalid : ValidPaginationFrom cursor totalLen pages) :
    ∀ (i j : Nat) (pi pj : PageSpan),
      pages[i]? = some pi → pages[j]? = some pj →
      pi.start ≤ anchor → anchor < pi.stop →
      pj.start ≤ anchor → anchor < pj.stop →
      i = j := by
  induction hvalid with
  | nil _ =>
      intro i _ pi _ hi
      simp at hi
  | @cons cursor totalLen q rest hstart hrest ih =>
      intro i j pi pj hi hj hpi1 hpi2 hpj1 hpj2
      cases i with
      | zero =>
          simp at hi
          subst hi
          cases j with
          | zero => rfl
          | succ j' =>
              simp at hj
              have ⟨hstart_ge, _⟩ := validPaginationFrom_getElem?_bounds hrest j' pj hj
              omega
      | succ i' =>
          simp at hi
          cases j with
          | zero =>
              simp at hj
              subst hj
              have ⟨hstart_ge, _⟩ := validPaginationFrom_getElem?_bounds hrest i' pi hi
              omega
          | succ j' =>
              simp at hj
              have heq := ih i' j' pi pj hi hj hpi1 hpi2 hpj1 hpj2
              omega

/--
  Cross-relayout corollary: given any two valid paginations `pagesBefore` and `pagesAfter` of the
  same chapter (`totalLen`), anchoring on the active page's `start` offset always resolves to the
  exact in-bounds page containing that offset in `pagesAfter` (never resetting arbitrarily to page 0).
-/
theorem relayout_between_paginations_preserves_anchor
    (totalLen oldIdx : Nat) (pagesBefore pagesAfter : List PageSpan) (pBefore : PageSpan)
    (hbefore : ValidPagination totalLen pagesBefore)
    (hafter : ValidPagination totalLen pagesAfter)
    (hold : pagesBefore[oldIdx]? = some pBefore) :
    let anchor := pBefore.start
    let newIdx := resolvePageForAnchor pagesAfter anchor
    newIdx < pagesAfter.length ∧
      ∃ pAfter, pagesAfter[newIdx]? = some pAfter ∧
        pAfter.start ≤ anchor ∧ anchor < pAfter.stop := by
  have ⟨_, hstop_le⟩ := validPaginationFrom_getElem?_bounds hbefore oldIdx pBefore hold
  have hnonempty : pBefore.start < pBefore.stop := pBefore.nonempty
  have hanchor : pBefore.start < totalLen := by omega
  exact relayout_preserves_anchor pagesAfter totalLen pBefore.start hafter hanchor

end MixReadSpec.RelayoutAnchor
