/-!
# MixRead v3.2 Formal Specification: Port Contracts (TTS Budget Router & Contextual Vetter)

Machine-checked invariants for two hexagonal port contracts in MixRead v3.2:
1. **Local TTS 50ms Latency-Budget Router**:
   - `tts_never_blocks_on_slow_plugin`: Whenever a local neural TTS plugin's cold-start
     latency strictly exceeds `maxBudgetMs`, routing falls back immediately to `.systemOs`.
   - `tts_routing_is_total`: Every routing call always speaks (`spoke = true`), regardless
     of provider preference, readiness, or latency budget.
   - `tts_fast_plugin_selected_within_budget`: When the local neural plugin is preferred,
     ready, and within budget (`coldStartMs ≤ maxBudgetMs`), it is selected directly.
2. **Whole-Paragraph Contextual Vetter Port**:
   - `vetter_preserves_cap`: Vetting (whether online via local SLM or via offline fallback)
     never increases candidate count (`length ≤ candidates.length`).
   - `vetter_preserves_protected_invariance`: Any safety/shielding predicate holding for
     every input candidate continues to hold for every output candidate after vetting.
   - `vetter_offline_fallback_exact`: When the local SLM is unavailable (`false`), the
     vetter returns the exact candidate list unchanged.

Pure Lean 4 (Init / core only, zero Mathlib, zero `sorry`, zero custom axioms).
-/

namespace MixReadSpec.PortContracts

/-! ## Part 1: Local TTS 50ms Latency-Budget Router -/

/-- Available speech synthesis providers behind the TTS port. -/
inductive TtsProviderKind where
  | systemOs
  | localNeuralPlugin
  | byokCloud
  deriving DecidableEq, Repr, BEq

/-- Deterministic result returned by the TTS latency-budget router. -/
structure TtsRouteResult where
  provider : TtsProviderKind
  spoke : Bool
  fellBack : Bool
  deriving DecidableEq, Repr

/-- Default cold-start latency ceiling (in milliseconds) for the local neural TTS plugin. -/
def maxLocalNeuralColdStartMs : Nat := 50

/--
Deterministic TTS provider router enforcing the local neural latency budget.
Selects `.localNeuralPlugin` iff it is preferred, ready, and within `maxBudgetMs`;
otherwise immediately falls back to `.systemOs` so speech is never blocked.
-/
def routeTts (preferred : TtsProviderKind) (pluginReady : Bool)
    (coldStartMs maxBudgetMs : Nat) : TtsRouteResult :=
  if preferred == .localNeuralPlugin && pluginReady && decide (coldStartMs ≤ maxBudgetMs) then
    { provider := .localNeuralPlugin, spoke := true, fellBack := false }
  else
    { provider := .systemOs, spoke := true, fellBack := (preferred != .systemOs) }

/--
Theorem 1: A slow local neural TTS plugin (`coldStartMs > maxBudgetMs`) never blocks
speech; the router deterministically falls back to `.systemOs`.
-/
theorem tts_never_blocks_on_slow_plugin :
    ∀ (ready : Bool) (coldStartMs maxBudgetMs : Nat),
      coldStartMs > maxBudgetMs →
        (routeTts .localNeuralPlugin ready coldStartMs maxBudgetMs).provider = .systemOs := by
  intro ready coldStartMs maxBudgetMs hSlow
  unfold routeTts
  have hNotLe : decide (coldStartMs ≤ maxBudgetMs) = false := by
    simp only [decide_eq_false_iff_not]
    omega
  simp [hNotLe]

/--
Theorem 2: TTS routing is total — every preference, readiness flag, and latency value
produces an immediate spoken result (`spoke = true`).
-/
theorem tts_routing_is_total :
    ∀ (p : TtsProviderKind) (r : Bool) (c m : Nat),
      (routeTts p r c m).spoke = true := by
  intro p r c m
  unfold routeTts
  split <;> rfl

/--
Theorem 3: When the local neural TTS plugin is ready and within the latency budget
(`coldStartMs ≤ maxBudgetMs`), the router selects `.localNeuralPlugin`.
-/
theorem tts_fast_plugin_selected_within_budget :
    ∀ (ready : Bool) (coldStartMs maxBudgetMs : Nat),
      ready = true → coldStartMs ≤ maxBudgetMs →
        (routeTts .localNeuralPlugin ready coldStartMs maxBudgetMs).provider = .localNeuralPlugin := by
  intro ready coldStartMs maxBudgetMs hReady hLe
  subst hReady
  unfold routeTts
  have hDec : decide (coldStartMs ≤ maxBudgetMs) = true := by
    simp only [decide_eq_true_eq]
    exact hLe
  have hEq : (TtsProviderKind.localNeuralPlugin == .localNeuralPlugin) = true := rfl
  simp [hDec, hEq]

/-! ## Part 2: Whole-Paragraph Contextual Vetter Port -/

/-- Half-open character span `[start, finish)` of a paragraph annotation candidate. -/
structure Span where
  start : Nat
  finish : Nat
  deriving DecidableEq, Repr

/-- Per-candidate verdict emitted by the whole-paragraph contextual vetter. -/
inductive CandidateVerdict where
  | keep
  | drop
  | refineGloss
  deriving DecidableEq, Repr, BEq

/--
Filters all paragraph candidates through the contextual vetter verdict function,
retaining `.keep` and `.refineGloss` spans while removing `.drop` spans.
-/
def applyVetter (candidates : List Span) (verdict : Span → CandidateVerdict) : List Span :=
  candidates.filter (fun s => verdict s != .drop)

/--
Contextual vetter port with guaranteed offline fallback: applies `applyVetter` when
the local SLM is available, and passes `candidates` through unmodified when offline.
-/
def vetWithFallback (slmAvailable : Bool) (candidates : List Span)
    (verdict : Span → CandidateVerdict) : List Span :=
  if slmAvailable then applyVetter candidates verdict else candidates

/--
Theorem 4: Vetting never introduces new spans and always preserves the candidate density cap
(`(vetWithFallback avail candidates verdict).length ≤ candidates.length`).
-/
theorem vetter_preserves_cap :
    ∀ (avail : Bool) (candidates : List Span) (verdict : Span → CandidateVerdict),
      (vetWithFallback avail candidates verdict).length ≤ candidates.length := by
  intro avail candidates verdict
  cases avail
  · simp [vetWithFallback]
  · simp only [vetWithFallback, ↓reduceIte, applyVetter]
    exact List.length_filter_le _ candidates

/--
Theorem 5: Vetting preserves every upstream protection/safety invariant (`safe : Span → Prop`),
such as protected-span shielding or non-overlap guarantees.
-/
theorem vetter_preserves_protected_invariance :
    ∀ (avail : Bool) (candidates : List Span) (verdict : Span → CandidateVerdict)
      (safe : Span → Prop),
      (∀ s ∈ candidates, safe s) →
        (∀ s ∈ vetWithFallback avail candidates verdict, safe s) := by
  intro avail candidates verdict safe hSafe s hs
  cases avail
  · simp only [vetWithFallback, Bool.false_eq_true, ↓reduceIte] at hs
    exact hSafe s hs
  · simp only [vetWithFallback, ↓reduceIte, applyVetter, List.mem_filter] at hs
    exact hSafe s hs.1

/--
Theorem 6: When the local SLM is unavailable (`false`), `vetWithFallback` returns the
exact input candidate list with zero mutation.
-/
theorem vetter_offline_fallback_exact :
    ∀ (candidates : List Span) (verdict : Span → CandidateVerdict),
      vetWithFallback false candidates verdict = candidates := by
  intro candidates verdict
  rfl

end MixReadSpec.PortContracts
