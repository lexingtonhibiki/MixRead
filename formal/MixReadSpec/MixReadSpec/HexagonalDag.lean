/-
  MixRead v3 Formal Specification: Hexagonal Architecture DAG & PII Redaction Gateway
  Pure Lean 4 (Init / core only, zero Mathlib, zero sorry, zero custom axioms).
-/

namespace MixReadSpec.HexagonalDag

/-- Architectural modules of MixRead v3 across core layers and platform adapters. -/
inductive Module where
  | CoreDomain
  | CoreLexicon
  | CoreFsrs
  | CoreMatcher
  | CoreExtractor
  | CorePorts
  | PlatformAndroid
  | PlatformIos
  | PlatformBrowser
  deriving DecidableEq, Repr, BEq

/-- Strict topological layer rank enforcing an acyclic hexagonal architecture. -/
def moduleRank : Module → Nat
  | .CoreDomain      => 0
  | .CoreLexicon     => 1
  | .CoreFsrs        => 1
  | .CoreMatcher     => 1
  | .CoreExtractor   => 1
  | .CorePorts       => 2
  | .PlatformAndroid => 3
  | .PlatformIos     => 3
  | .PlatformBrowser => 3

/-- Core modules (ranks 0..2) vs. platform adapters (rank 3). -/
def isCore : Module → Bool
  | .CoreDomain      => true
  | .CoreLexicon     => true
  | .CoreFsrs        => true
  | .CoreMatcher     => true
  | .CoreExtractor   => true
  | .CorePorts       => true
  | .PlatformAndroid => false
  | .PlatformIos     => false
  | .PlatformBrowser => false

/-- An allowed dependency edge `src -> dst` must strictly decrease architectural rank. -/
def allowedDep (src dst : Module) : Prop :=
  moduleRank dst < moduleRank src

/-- Explicit concrete dependency edges of the MixRead v3 hexagonal module graph. -/
inductive dep : Module → Module → Prop where
  | lexicon_domain   : dep .CoreLexicon .CoreDomain
  | fsrs_domain      : dep .CoreFsrs .CoreDomain
  | matcher_domain   : dep .CoreMatcher .CoreDomain
  | extractor_domain : dep .CoreExtractor .CoreDomain
  | ports_domain     : dep .CorePorts .CoreDomain
  | ports_lexicon    : dep .CorePorts .CoreLexicon
  | ports_fsrs       : dep .CorePorts .CoreFsrs
  | ports_matcher    : dep .CorePorts .CoreMatcher
  | ports_extractor  : dep .CorePorts .CoreExtractor
  | android_core (dst : Module) (h : isCore dst = true) : dep .PlatformAndroid dst
  | ios_core     (dst : Module) (h : isCore dst = true) : dep .PlatformIos dst
  | browser_core (dst : Module) (h : isCore dst = true) : dep .PlatformBrowser dst

theorem core_rank_le_two {m : Module} (h : isCore m = true) : moduleRank m ≤ 2 := by
  cases m <;> simp [isCore, moduleRank] at h ⊢

theorem platform_rank_eq_three {m : Module} (h : isCore m = false) : moduleRank m = 3 := by
  cases m <;> simp [isCore, moduleRank] at h ⊢

/-- Every concrete MixRead v3 module dependency satisfies `allowedDep`. -/
theorem dep_implies_allowedDep {src dst : Module} (h : dep src dst) : allowedDep src dst := by
  cases h with
  | android_core dst hc =>
      have hr : moduleRank dst ≤ 2 := core_rank_le_two hc
      change moduleRank dst < 3
      omega
  | ios_core dst hc =>
      have hr : moduleRank dst ≤ 2 := core_rank_le_two hc
      change moduleRank dst < 3
      omega
  | browser_core dst hc =>
      have hr : moduleRank dst ≤ 2 := core_rank_le_two hc
      change moduleRank dst < 3
      omega
  | _ =>
      simp [allowedDep, moduleRank]

/-- Non-empty directed path in the allowed dependency graph. -/
inductive Path : Module → Module → Prop where
  | step {a b : Module} : allowedDep a b → Path a b
  | trans {a b c : Module} : allowedDep a b → Path b c → Path a c

theorem path_rank_lt {a b : Module} (h : Path a b) : moduleRank b < moduleRank a := by
  induction h with
  | step hstep => exact hstep
  | trans hstep _ ih => exact Nat.lt_trans ih hstep

/-- Every valid dependency path is strictly acyclic: no module can transitively depend on itself. -/
theorem architecture_is_acyclic : ∀ m : Module, ¬ Path m m := by
  intro m h
  have hlt : moduleRank m < moduleRank m := path_rank_lt h
  exact Nat.lt_irrefl (moduleRank m) hlt

/-- No core module may ever depend on any platform adapter. -/
theorem core_independent_of_platforms :
    ∀ c p : Module, isCore c = true → isCore p = false → ¬ allowedDep c p := by
  intro c p hc hp hdep
  have h1 : moduleRank c ≤ 2 := core_rank_le_two hc
  have h2 : moduleRank p = 3 := platform_rank_eq_three hp
  unfold allowedDep at hdep
  omega

/-- Stronger transitive corollary: no core module can reach any platform adapter via any path. -/
theorem core_never_reaches_platform :
    ∀ c p : Module, isCore c = true → isCore p = false → ¬ Path c p := by
  intro c p hc hp hpath
  have h1 : moduleRank c ≤ 2 := core_rank_le_two hc
  have h2 : moduleRank p = 3 := platform_rank_eq_three hp
  have hlt : moduleRank p < moduleRank c := path_rank_lt hpath
  omega

/-! ### Safe Remote Translation Gateway (Mandatory PII Redaction) -/

/--
  Lifecycle states of a remote translation request.
  Each state carries `piiRedacted : Bool` tracking whether local PII masking has been applied.
-/
inductive TranslationState where
  | Raw (piiRedacted : Bool)
  | Redacted (piiRedacted : Bool)
  | DispatchedRemote (piiRedacted : Bool)
  | Restored (piiRedacted : Bool)
  deriving DecidableEq, Repr, BEq

/-- Whether PII redaction has been applied to the payload in this state. -/
def TranslationState.piiRedacted : TranslationState → Bool
  | .Raw r              => r
  | .Redacted r         => r
  | .DispatchedRemote r => r
  | .Restored r         => r

/-- Events accepted by `SafeRemoteTranslationGateway`. -/
inductive TranslationEvent where
  | RedactPii
  | SendRemote
  | RestorePii
  deriving DecidableEq, Repr, BEq

/--
  Deterministic gateway transition function.
  `SendRemote` is permitted ONLY from `Redacted true`; attempting to dispatch raw or
  unredacted text is rejected (state unchanged).
-/
def step (s : TranslationState) (ev : TranslationEvent) : TranslationState :=
  match s, ev with
  | .Raw _, .RedactPii                  => .Redacted true
  | .Redacted true, .SendRemote         => .DispatchedRemote true
  | .DispatchedRemote true, .RestorePii => .Restored true
  | st, _                               => st

/-- Reachability closure starting from an unredacted user text payload (`Raw false`). -/
inductive Reachable : TranslationState → Prop where
  | init : Reachable (.Raw false)
  | step {s : TranslationState} (ev : TranslationEvent) :
      Reachable s → Reachable (step s ev)

/-- Safety invariant preserved by every reachable state of the gateway. -/
def TranslationInvariant : TranslationState → Prop
  | .Raw false          => True
  | .Raw true           => False
  | .Redacted r         => r = true
  | .DispatchedRemote r => r = true
  | .Restored r         => r = true

theorem reachable_preserves_invariant {s : TranslationState} (h : Reachable s) :
    TranslationInvariant s := by
  induction h with
  | init => trivial
  | @step s ev _ ih =>
      cases s with
      | Raw r =>
          cases r with
          | false =>
              cases ev <;> simp [step, TranslationInvariant]
          | true =>
              cases ih
      | Redacted r =>
          simp only [TranslationInvariant] at ih
          subst ih
          cases ev <;> simp [step, TranslationInvariant]
      | DispatchedRemote r =>
          simp only [TranslationInvariant] at ih
          subst ih
          cases ev <;> simp [step, TranslationInvariant]
      | Restored r =>
          simp only [TranslationInvariant] at ih
          subst ih
          cases ev <;> simp [step, TranslationInvariant]

/--
  Core privacy theorem: every reachable `DispatchedRemote` state has `piiRedacted = true`.
  Raw unredacted text can never reach a remote LLM/translation endpoint.
-/
theorem remote_translation_requires_pii_redaction :
    ∀ (r : Bool), Reachable (.DispatchedRemote r) →
      (TranslationState.DispatchedRemote r).piiRedacted = true := by
  intro r h
  exact reachable_preserves_invariant h

/-- Direct corollary: dispatching unredacted text remotely is unreachable. -/
theorem raw_text_never_dispatched_remote :
    ¬ Reachable (.DispatchedRemote false) := by
  intro h
  have hr := remote_translation_requires_pii_redaction false h
  cases hr

/-- Non-vacuity witness: a properly redacted payload can reach `DispatchedRemote true`. -/
theorem redacted_remote_dispatch_reachable :
    Reachable (.DispatchedRemote true) := by
  have h1 : Reachable (.Redacted true) :=
    Reachable.step .RedactPii Reachable.init
  exact Reachable.step .SendRemote h1

end MixReadSpec.HexagonalDag
