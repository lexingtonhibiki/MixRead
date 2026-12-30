/-!
# MixRead v3 Formal Specification: Dual-Mode Web DOM & Immersive Translate Bridge

Machine-checked invariants for the MixRead v3 browser extension (`extensions/mixread-browser/`):
1. Protected code/interactive DOM nodes (`<code>`, `<pre>`, `<kbd>`, `<input>`, `<textarea>`,
   `<svg>`, `<math>`, `[contenteditable]`) are strictly invariant across all three web modes.
2. W3C `translate="no"` / `class="notranslate"` wrapping (`applyKeep`) is strictly idempotent,
   preventing double-wrapping under `MutationObserver` / `ImmersiveTranslateBridge` re-scans.
3. Mapping `processNode` across any DOM node list strictly preserves list length (no node
   duplication or accidental deletion).
-/

namespace MixReadSpec.DualModeWeb

/-- Semantic classification of a DOM text/element node in the browser content processor. -/
inductive DomKind where
  | codeOrInteractive
  | nativeProse
  | foreignProse
  | translatedTarget
  deriving DecidableEq, Repr

/-- Abstract DOM node processed by MixRead's web content engine. -/
structure DomNode where
  kind : DomKind
  text : String
  keepWrapped : Bool
  hasAnnotation : Bool
  deriving DecidableEq, Repr

/-- The three web immersion operating modes of MixRead v3. -/
inductive WebMode where
  | modeA_ZhToTarget
  | modeB_EnDocKeep
  | modeC_LightTranslateKeep
  deriving DecidableEq, Repr

/--
Idempotent W3C `notranslate` wrapper guard (`<span translate="no" class="notranslate">`).
- Leaves `.codeOrInteractive` nodes untouched.
- Leaves already-wrapped nodes (`keepWrapped = true`) untouched to guarantee zero double-wrapping.
- Otherwise marks `keepWrapped := true` and `hasAnnotation := true`.
-/
def applyKeep (n : DomNode) : DomNode :=
  if n.kind == .codeOrInteractive || n.keepWrapped then
    n
  else
    { n with keepWrapped := true, hasAnnotation := true }

/--
Process a single DOM node according to the active `WebMode`:
- `.codeOrInteractive` is unconditionally invariant across all modes.
- `modeA_ZhToTarget`: annotates native prose spans as sparse inline targets.
- `modeB_EnDocKeep`: wraps target foreign/translated terms via idempotent `applyKeep` for
  browser-native translate & Immersive Translate coexistence.
- `modeC_LightTranslateKeep`: translates foreign prose in-viewport while protecting kept target
  terms via idempotent `applyKeep`.
-/
def processNode (mode : WebMode) (n : DomNode) : DomNode :=
  match mode, n.kind with
  | _, .codeOrInteractive => n
  | .modeA_ZhToTarget, .nativeProse =>
    { n with kind := .translatedTarget, hasAnnotation := true }
  | .modeA_ZhToTarget, .foreignProse => n
  | .modeA_ZhToTarget, .translatedTarget => n
  | .modeB_EnDocKeep, .foreignProse => applyKeep n
  | .modeB_EnDocKeep, .translatedTarget => applyKeep n
  | .modeB_EnDocKeep, .nativeProse => n
  | .modeC_LightTranslateKeep, .foreignProse =>
    applyKeep { n with kind := .translatedTarget }
  | .modeC_LightTranslateKeep, .translatedTarget => applyKeep n
  | .modeC_LightTranslateKeep, .nativeProse => n

/--
Theorem 1: Code and interactive DOM nodes are strictly invariant under every web mode.
-/
theorem code_nodes_invariant :
    ∀ mode n, n.kind = .codeOrInteractive → processNode mode n = n := by
  intro mode n h
  cases n with
  | mk kind text keepWrapped hasAnnotation =>
    simp only at h
    subst h
    cases mode <;> rfl

/--
Theorem 2: `applyKeep` (`notranslate` wrapping) is strictly idempotent on every `DomNode`.
Repeated `MutationObserver` callbacks can never double-wrap a kept term.
-/
theorem notranslate_wrap_idempotent :
    ∀ n, applyKeep (applyKeep n) = applyKeep n := by
  intro n
  cases n with
  | mk kind text keepWrapped hasAnnotation =>
    cases kind <;> cases keepWrapped <;> rfl

/--
Bonus invariant: Full `processNode mode` is also idempotent across all three web modes.
-/
theorem process_node_idempotent (mode : WebMode) (n : DomNode) :
    processNode mode (processNode mode n) = processNode mode n := by
  cases n with
  | mk kind text keepWrapped hasAnnotation =>
    cases mode <;> cases kind <;> cases keepWrapped <;> rfl

/--
Theorem 3: Processing a list of DOM nodes strictly preserves node count.
-/
theorem process_list_preserves_length (mode : WebMode) (nodes : List DomNode) :
    (nodes.map (processNode mode)).length = nodes.length := by
  simp

/-- Corollary: `applyKeep` leaves protected code/interactive nodes strictly untouched. -/
theorem applyKeep_preserves_code (n : DomNode) (h : n.kind = .codeOrInteractive) :
    applyKeep n = n := by
  cases n with
  | mk kind text keepWrapped hasAnnotation =>
    simp only at h
    subst h
    rfl

end MixReadSpec.DualModeWeb
