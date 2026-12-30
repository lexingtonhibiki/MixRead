import MixReadSpec.HexagonalDag
import MixReadSpec.MatcherSafety
import MixReadSpec.RelayoutAnchor
import MixReadSpec.FsrsMemory
import MixReadSpec.ReviewSessionFsm
import MixReadSpec.DualModeWeb
import MixReadSpec.ReaderOverlayFsm
import MixReadSpec.AiGatewaySafety
import MixReadSpec.VocabAssessment
import MixReadSpec.PortContracts
import MixReadSpec.EyeRestFsm
import MixReadSpec.FeedSubscriptionSafety

/-!
# MixRead v3.3 Formal Specification Root (`MixReadSpec`)

Imports all twelve pure Lean 4 specification modules and prints the exact kernel axiom
footprint of every core safety theorem during `lake build`.

Expected result: ZERO `sorryAx`, ZERO custom axioms (only standard Lean 4 kernel axioms
such as `propext`, `Quot.sound`, or none at all).
-/

-- 1. Hexagonal Architecture DAG & PII Redaction Gateway
#print axioms MixReadSpec.HexagonalDag.architecture_is_acyclic
#print axioms MixReadSpec.HexagonalDag.core_independent_of_platforms
#print axioms MixReadSpec.HexagonalDag.remote_translation_requires_pii_redaction

-- 2. Sparse Inline Matcher Safety
#print axioms MixReadSpec.MatcherSafety.selected_respects_cap
#print axioms MixReadSpec.MatcherSafety.selected_never_intersects_protected
#print axioms MixReadSpec.MatcherSafety.selected_disjoint_and_sorted

-- 3. Relayout Anchor Preservation
#print axioms MixReadSpec.RelayoutAnchor.relayout_preserves_anchor

-- 4. FSRS-5 Memory & Finite Dormancy
#print axioms MixReadSpec.FsrsMemory.easy_defer_finite_dormancy
#print axioms MixReadSpec.FsrsMemory.reinforcement_never_upgrades_mastery
#print axioms MixReadSpec.FsrsMemory.floor_exclusion_reversible
#print axioms MixReadSpec.FsrsMemory.retrievability_monotone_decreasing
#print axioms MixReadSpec.FsrsMemory.dormant_word_wakes_on_expiry

-- 5. Review Session FSM & Bounded Reinforcement Queue
#print axioms MixReadSpec.ReviewSessionFsm.receipt_non_blocking_universal
#print axioms MixReadSpec.ReviewSessionFsm.hud_back_exits_to_bookshelf
#print axioms MixReadSpec.ReviewSessionFsm.reinforcement_queue_bounded
#print axioms MixReadSpec.ReviewSessionFsm.skip_zero_penalty

-- 6. Dual-Mode Web DOM & Immersive Translate Bridge
#print axioms MixReadSpec.DualModeWeb.code_nodes_invariant
#print axioms MixReadSpec.DualModeWeb.notranslate_wrap_idempotent
#print axioms MixReadSpec.DualModeWeb.process_list_preserves_length

-- 7. Reader Overlay Exclusive FSM
#print axioms MixReadSpec.ReaderOverlayFsm.overlay_mutual_exclusion
#print axioms MixReadSpec.ReaderOverlayFsm.receipt_never_blocks_any_reading_event
#print axioms MixReadSpec.ReaderOverlayFsm.hud_back_always_exits_to_bookshelf
#print axioms MixReadSpec.ReaderOverlayFsm.system_back_from_clean_exits
#print axioms MixReadSpec.ReaderOverlayFsm.invitation_banner_only_in_clean_reading

-- 8. AI Gateway Safety & Bounded LRU Cache
#print axioms MixReadSpec.AiGatewaySafety.remote_ai_dispatch_always_redacts_pii
#print axioms MixReadSpec.AiGatewaySafety.ai_failure_never_blocks_reading
#print axioms MixReadSpec.AiGatewaySafety.bounded_lru_cache_invariant

-- 9. Vocabulary Assessment (Yes/No + Pseudoword Guess-Correction)
#print axioms MixReadSpec.VocabAssessment.guess_corrected_rate_bounded
#print axioms MixReadSpec.VocabAssessment.high_false_alarm_invalidates
#print axioms MixReadSpec.VocabAssessment.estimate_bounded_by_corpus
#print axioms MixReadSpec.VocabAssessment.recommended_window_valid

-- 10. Port Contracts (Local TTS 50ms Budget Router & Contextual Vetter)
#print axioms MixReadSpec.PortContracts.tts_never_blocks_on_slow_plugin
#print axioms MixReadSpec.PortContracts.tts_routing_is_total
#print axioms MixReadSpec.PortContracts.tts_fast_plugin_selected_within_budget
#print axioms MixReadSpec.PortContracts.vetter_preserves_cap
#print axioms MixReadSpec.PortContracts.vetter_preserves_protected_invariance
#print axioms MixReadSpec.PortContracts.vetter_offline_fallback_exact

-- 11. Eye-Rest Boundary-Deferred FSM
#print axioms MixReadSpec.EyeRestFsm.timer_expiry_never_interrupts_mid_page
#print axioms MixReadSpec.EyeRestFsm.encouragement_only_after_countdown_zero
#print axioms MixReadSpec.EyeRestFsm.rest_tick_completes_iff_final
#print axioms MixReadSpec.EyeRestFsm.skip_increments_counter_and_resets_non_blocking
#print axioms MixReadSpec.EyeRestFsm.page_boundary_triggers_rest_only_when_pending

-- 12. Feed Subscription Safety (Scheme Allowlist, Bounded LRU Cache, Dedup, Discovery)
#print axioms MixReadSpec.FeedSubscriptionSafety.safe_feed_url_requires_http
#print axioms MixReadSpec.FeedSubscriptionSafety.bounded_body_cache_invariant
#print axioms MixReadSpec.FeedSubscriptionSafety.bounded_body_cache_contains_latest
#print axioms MixReadSpec.FeedSubscriptionSafety.dedup_merge_preserves_nodup
#print axioms MixReadSpec.FeedSubscriptionSafety.discover_returns_safe_feed_only
