/-!
# MixRead v3.3 Formal Specification: Feed Subscription Safety

Machine-checked safety, bounded-memory, deduplication, and upstream discovery guarantees
for the MixRead RSS/Atom feed subscription subsystem:
1. `safe_feed_url_requires_http`: Only `http` and `https` URL schemes satisfy
   `isSafeFeedUrl`; every `unsafeScheme` (e.g. `file:`, `javascript:`, `data:`) is rejected.
2. `bounded_body_cache_invariant` & `bounded_body_cache_contains_latest`: The bounded LRU
   article-body cache `cachePut` never exceeds `maxCap` entries and always retains the
   most recently inserted key whenever `0 < maxCap`.
3. `dedup_merge_preserves_nodup`: Canonical-URL feed item deduplication (`mergeFeedItems`)
   preserves `List.Nodup` for every incoming batch while keeping first-occurrence order
   ahead of existing items.
4. `discover_returns_safe_feed_only`: Upstream `<link rel="alternate">` auto-discovery
   (`discoverUpstreamFeed`) only ever returns a scheme satisfying `isSafeFeedUrl s = true`.

Pure Lean 4 (Init / core only, zero Mathlib, zero `sorry`, zero custom axioms).
-/

namespace MixReadSpec.FeedSubscriptionSafety

/-- URL scheme classification for candidate feed subscription URLs. -/
inductive SubscriptionUrlScheme where
  | http
  | https
  | unsafeScheme
  deriving DecidableEq, Repr

/-- Allowlist predicate accepting strictly `http` and `https` subscription URLs. -/
def isSafeFeedUrl : SubscriptionUrlScheme → Bool
  | .http         => true
  | .https        => true
  | .unsafeScheme => false

/--
Theorem 1: Any URL scheme accepted by `isSafeFeedUrl` is strictly `.http` or `.https`.
-/
theorem safe_feed_url_requires_http :
    ∀ s, isSafeFeedUrl s = true → s = .http ∨ s = .https := by
  intro s h
  cases s with
  | http => exact Or.inl rfl
  | https => exact Or.inr rfl
  | unsafeScheme => cases h

/--
Bounded LRU article-body cache insertion: promotes `key` to the head, removes any prior
occurrence of `key`, and truncates to at most `maxCap` entries.
-/
def cachePut {α : Type} [DecidableEq α] (maxCap : Nat) (cache : List α) (key : α) : List α :=
  (key :: cache.filter (fun x => x != key)).take maxCap

/--
Theorem 2: Bounded LRU article-body cache length invariant.
For every capacity `maxCap`, cache list `cache`, and inserted key `key`,
`(cachePut maxCap cache key).length ≤ maxCap`.
-/
theorem bounded_body_cache_invariant :
    ∀ {α : Type} [DecidableEq α] (maxCap : Nat) (cache : List α) (key : α),
      (cachePut maxCap cache key).length ≤ maxCap := by
  intro α _ maxCap cache key
  unfold cachePut
  simp only [List.length_take]
  exact Nat.min_le_left _ _

/--
Theorem 3: Freshness invariant for positive-capacity LRU article-body caches.
Whenever `0 < maxCap`, the most recently inserted `key` is guaranteed to be present in
`cachePut maxCap cache key`.
-/
theorem bounded_body_cache_contains_latest :
    ∀ {α : Type} [DecidableEq α] (maxCap : Nat) (cache : List α) (key : α),
      0 < maxCap → key ∈ cachePut maxCap cache key := by
  intro α _ maxCap cache key hPos
  cases maxCap with
  | zero => exact absurd hPos (Nat.lt_irrefl 0)
  | succ n =>
    simp [cachePut]

/--
Helper for canonical-URL feed item deduplication: keeps each element of `incoming` in
first-occurrence order strictly when it has not already appeared in `seen`.
-/
def filterNewUnique (seen : List Nat) : List Nat → List Nat
  | [] => []
  | x :: xs =>
      if seen.contains x then
        filterNewUnique seen xs
      else
        x :: filterNewUnique (x :: seen) xs

/--
Canonical-URL feed item merge: prepends deduplicated new items from `incoming` (those not
already present in `existing`, preserving first-occurrence order) onto `existing`.
-/
def mergeFeedItems (existing incoming : List Nat) : List Nat :=
  filterNewUnique existing incoming ++ existing

private theorem mem_filterNewUnique_not_mem_seen :
    ∀ (incoming seen : List Nat) (y : Nat),
      y ∈ filterNewUnique seen incoming → y ∉ seen := by
  intro incoming
  induction incoming with
  | nil =>
    intro seen y hMem
    cases hMem
  | cons x xs ih =>
    intro seen y hMem
    unfold filterNewUnique at hMem
    split at hMem
    · exact ih seen y hMem
    · rename_i hNotContains
      simp only [List.mem_cons] at hMem
      cases hMem with
      | inl hEq =>
        subst hEq
        intro hInSeen
        exact hNotContains (List.elem_eq_true_of_mem hInSeen)
      | inr hTail =>
        have hNotInCons : y ∉ x :: seen := ih (x :: seen) y hTail
        intro hInSeen
        exact hNotInCons (List.mem_cons_of_mem x hInSeen)

private theorem filterNewUnique_nodup :
    ∀ (incoming seen : List Nat),
      (filterNewUnique seen incoming).Nodup := by
  intro incoming
  induction incoming with
  | nil =>
    intro seen
    exact List.nodup_nil
  | cons x xs ih =>
    intro seen
    unfold filterNewUnique
    split
    · exact ih seen
    · rw [List.nodup_cons]
      constructor
      · intro hMem
        have hNotInCons := mem_filterNewUnique_not_mem_seen xs (x :: seen) x hMem
        exact hNotInCons (List.mem_cons_self x seen)
      · exact ih (x :: seen)

private theorem nodup_append_of_disjoint {α : Type} :
    ∀ {l₁ l₂ : List α}, l₁.Nodup → l₂.Nodup → (∀ a ∈ l₁, a ∉ l₂) → (l₁ ++ l₂).Nodup
  | [], _, _, h₂, _ => h₂
  | a :: t, l₂, h₁, h₂, hDisj => by
    rw [List.nodup_cons] at h₁
    rw [List.cons_append, List.nodup_cons]
    refine ⟨?_, nodup_append_of_disjoint h₁.2 h₂ (fun x hx => hDisj x (List.mem_cons_of_mem a hx))⟩
    intro hMem
    cases List.mem_append.mp hMem with
    | inl hInT => exact h₁.1 hInT
    | inr hInL2 => exact hDisj a (List.mem_cons_self a t) hInL2

/--
Theorem 4: Canonical-URL feed item deduplication preserves `List.Nodup`.
If `existing` has no duplicate canonical IDs, then `mergeFeedItems existing incoming`
also has no duplicates.
-/
theorem dedup_merge_preserves_nodup :
    ∀ (existing incoming : List Nat),
      existing.Nodup → (mergeFeedItems existing incoming).Nodup := by
  intro existing incoming hExisting
  unfold mergeFeedItems
  exact nodup_append_of_disjoint
    (filterNewUnique_nodup incoming existing)
    hExisting
    (fun a hInNew => mem_filterNewUnique_not_mem_seen incoming existing a hInNew)

/--
Auto-discover the first upstream `<link rel="alternate">` candidate whose URL scheme is safe
(`http` or `https`) and whose MIME type matches a recognized feed format (`isFeedMime = true`).
-/
def discoverUpstreamFeed : List (SubscriptionUrlScheme × Bool) → Option SubscriptionUrlScheme
  | [] => none
  | (scheme, isFeedMime) :: rest =>
      if isSafeFeedUrl scheme && isFeedMime then
        some scheme
      else
        discoverUpstreamFeed rest

/--
Theorem 5: Upstream `<link rel="alternate">` auto-discovery never returns an unsafe scheme.
Whenever `discoverUpstreamFeed links = some s`, `isSafeFeedUrl s = true`.
-/
theorem discover_returns_safe_feed_only :
    ∀ links s, discoverUpstreamFeed links = some s → isSafeFeedUrl s = true := by
  intro links
  induction links with
  | nil =>
    intro s h
    cases h
  | cons head tail ih =>
    rcases head with ⟨scheme, isFeedMime⟩
    intro s h
    unfold discoverUpstreamFeed at h
    split at h
    · rename_i hCond
      injection h with hEq
      subst hEq
      exact ((Bool.and_eq_true (isSafeFeedUrl scheme) isFeedMime).mp hCond).1
    · exact ih s h

end MixReadSpec.FeedSubscriptionSafety
