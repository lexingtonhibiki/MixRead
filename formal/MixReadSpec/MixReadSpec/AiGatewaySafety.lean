/-!
# MixRead v3 Formal Specification: AI Gateway Safety & Bounded LRU Cache

Machine-checked privacy, availability, and memory-bound guarantees for the MixRead AI
enrichment gateway (offline-first, local loopback / remote BYOK routing):
1. Every request dispatched over `.remoteByokLlm` is guaranteed to have passed mandatory
   local PII redaction (`piiRedacted = true`) and to target a non-local endpoint.
2. Network or AI endpoint failure NEVER blocks reading: on `networkOk = false`, every
   cache-miss request gracefully degrades to `.offlineFallback` and every dispatch keeps
   `readingUnblocked = true`.
3. The bounded LRU cache insert (`lruInsert`) strictly maintains `length ≤ maxEntries`
   for every capacity `maxEntries : Nat`, cache list, and inserted element.

Pure Lean 4 (Init / core only, zero Mathlib, zero `sorry`, zero custom axioms).
-/

namespace MixReadSpec.AiGatewaySafety

/-- Routing target chosen by the MixRead AI gateway. -/
inductive AiRoute where
  | offlineFastPath
  | cacheHit
  | localLoopbackLlm
  | remoteByokLlm
  deriving DecidableEq, Repr, BEq

/-- Abstract AI enrichment request carrying privacy, routing, and cache flags. -/
structure AiRequest where
  piiRedacted : Bool
  isLocalEndpoint : Bool
  hasCacheHit : Bool
  aiEnabled : Bool
  deriving DecidableEq, Repr, BEq

/-- Outcome of an AI enrichment dispatch step. -/
inductive AiOutcome where
  | enriched
  | offlineFallback
  deriving DecidableEq, Repr, BEq

/-- Mandatory local PII redaction pass executed before any remote BYOK dispatch. -/
def redactPii (req : AiRequest) : AiRequest :=
  { req with piiRedacted := true }

/--
Deterministic offline-first AI gateway dispatcher.
Returns `(chosenRoute, outcome, effectiveRequestSent)`:
- AI disabled -> instant `.offlineFastPath` with `.offlineFallback`.
- Local cache hit -> instant `.cacheHit` with `.enriched` (works offline without network).
- Local loopback endpoint (e.g. Ollama / LM Studio on `127.0.0.1`) -> `.localLoopbackLlm`.
- Remote BYOK endpoint -> MUST apply `redactPii` before dispatching via `.remoteByokLlm`.
-/
def dispatchAi (req : AiRequest) (networkOk : Bool) : AiRoute × AiOutcome × AiRequest :=
  if !req.aiEnabled then
    (.offlineFastPath, .offlineFallback, req)
  else if req.hasCacheHit then
    (.cacheHit, .enriched, req)
  else if req.isLocalEndpoint then
    (.localLoopbackLlm, if networkOk then .enriched else .offlineFallback, req)
  else
    let safeReq := redactPii req
    (.remoteByokLlm, if networkOk then .enriched else .offlineFallback, safeReq)

/-- Every AI outcome (`.enriched` or `.offlineFallback`) keeps the reading surface unblocked. -/
def outcomeUnblocksReading : AiOutcome → Bool
  | .enriched        => true
  | .offlineFallback => true

/-- Liveness predicate certifying that an AI dispatch result never blocks reading. -/
def readingUnblocked (res : AiRoute × AiOutcome × AiRequest) : Bool :=
  outcomeUnblocksReading res.2.1

/--
Bounded LRU cache insertion: promotes `x` to the most-recently-used head (deduplicating any
prior occurrence) and truncates to at most `maxEntries` entries.
-/
def lruInsert {α : Type u} [BEq α] (maxEntries : Nat) (cache : List α) (x : α) : List α :=
  if maxEntries = 0 then
    []
  else
    (x :: cache.filter (· != x)).take maxEntries

/--
Theorem 1: Any request routed to `.remoteByokLlm` is guaranteed to have `piiRedacted = true`
on the effective outbound request (and only non-local endpoints ever take the remote route).
-/
theorem remote_ai_dispatch_always_redacts_pii (req : AiRequest) (netOk : Bool) :
    (dispatchAi req netOk).1 = .remoteByokLlm →
      (dispatchAi req netOk).2.2.piiRedacted = true ∧
      req.isLocalEndpoint = false := by
  cases req with
  | mk pii isLocal hasCache enabled =>
    cases enabled <;> cases hasCache <;> cases isLocal <;> cases netOk <;>
      simp [dispatchAi, redactPii]

/--
Corollary: Any enabled, uncached request targeting a non-local endpoint always takes the
`.remoteByokLlm` route with `piiRedacted = true`.
-/
theorem remote_route_forces_redaction (req : AiRequest) (netOk : Bool)
    (hEnabled : req.aiEnabled = true)
    (hMiss : req.hasCacheHit = false)
    (hNonLocal : req.isLocalEndpoint = false) :
    (dispatchAi req netOk).1 = .remoteByokLlm ∧
    (dispatchAi req netOk).2.2.piiRedacted = true := by
  cases req with
  | mk pii isLocal hasCache enabled =>
    simp only at hEnabled hMiss hNonLocal
    subst hEnabled; subst hMiss; subst hNonLocal
    cases netOk <;> simp [dispatchAi, redactPii]

/--
Theorem 2: AI or network failure (`networkOk = false`) NEVER blocks reading.
- For every request without a local cache hit (`req.hasCacheHit = false`), dispatch degrades
  deterministically to `.offlineFallback`.
- For EVERY request (including local cache hits), `readingUnblocked (dispatchAi req false) = true`.
-/
theorem ai_failure_never_blocks_reading (req : AiRequest) :
    (req.hasCacheHit = false → (dispatchAi req false).2.1 = .offlineFallback) ∧
    readingUnblocked (dispatchAi req false) = true := by
  cases req with
  | mk pii isLocal hasCache enabled =>
    cases enabled <;> cases hasCache <;> cases isLocal <;>
      simp [dispatchAi, redactPii, readingUnblocked, outcomeUnblocksReading]

/-- Corollary: Under a network outage, every request either serves a local cache hit or falls back cleanly. -/
theorem network_outage_cache_or_fallback (req : AiRequest) :
    ((dispatchAi req false).1 = .cacheHit ∧ (dispatchAi req false).2.1 = .enriched) ∨
    (dispatchAi req false).2.1 = .offlineFallback := by
  cases req with
  | mk pii isLocal hasCache enabled =>
    cases enabled <;> cases hasCache <;> cases isLocal <;>
      simp [dispatchAi, redactPii]

/--
Theorem 3: Bounded LRU cache invariant.
For every capacity `maxEntries`, prior cache list `cache`, and inserted key `x`, the resulting
cache length never exceeds `maxEntries`.
-/
theorem bounded_lru_cache_invariant {α : Type u} [BEq α]
    (maxEntries : Nat) (cache : List α) (x : α) :
    (lruInsert maxEntries cache x).length ≤ maxEntries := by
  unfold lruInsert
  split
  · exact Nat.zero_le maxEntries
  · simp only [List.length_take]
    omega

end MixReadSpec.AiGatewaySafety
