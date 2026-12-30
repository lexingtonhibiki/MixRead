import Foundation
import XCTest
@testable import MixReadCore

final class MixReadCoreTests: XCTestCase {

    // MARK: - 1. FSRS-5 Memory Model (FsrsMemory.lean)

    func testFsrsRetrievabilityMonotoneDecreasing() {
        let stability = 12.0
        var prev = Fsrs5Scheduler.retrievability(stabilityDays: stability, elapsedDays: 0.0)
        XCTAssertEqual(prev, 1.0, accuracy: 1e-12)

        for day in [1.0, 3.0, 7.0, 12.0, 30.0, 90.0, 365.0] {
            let current = Fsrs5Scheduler.retrievability(stabilityDays: stability, elapsedDays: day)
            XCTAssertLessThanOrEqual(current, prev)
            XCTAssertGreaterThanOrEqual(current, 0.0)
            prev = current
        }

        // Canonical FSRS-5 fixed point: at t == S, R(S, S) == (1 + 19/81)^(-0.5) == 0.90
        let atStability = Fsrs5Scheduler.retrievability(stabilityDays: 10.0, elapsedDays: 10.0)
        XCTAssertEqual(atStability, 0.90, accuracy: 1e-9)

        // Integer-scaled Lean 4 counterpart (`retrievability_monotone_decreasing`)
        let r1 = Fsrs5Scheduler.retrievabilityPermille(stabilityDays: 15, elapsedDays: 5)
        let r2 = Fsrs5Scheduler.retrievabilityPermille(stabilityDays: 15, elapsedDays: 20)
        XCTAssertLessThanOrEqual(r2, r1)
    }

    func testFsrsEasyDeferFiniteDormancy30To365Days() {
        let now: Int64 = 1_735_000_000_000

        // Brand-new card
        let freshDormant = Fsrs5Scheduler.deferAsTooEasy(current: FsrsCardState(), nowMillis: now)
        XCTAssertEqual(freshDormant.status, .dormant)
        let freshDays = Fsrs5Scheduler.dormancyDaysRemaining(state: freshDormant, nowMillis: now)
        XCTAssertGreaterThanOrEqual(freshDays, Fsrs5Scheduler.minEasyDormancyDays)
        XCTAssertLessThanOrEqual(freshDays, Fsrs5Scheduler.maxEasyDormancyDays)

        // Very high stability card MUST still clamp strictly to <= 365 days (never permanent deletion!)
        let veteran = FsrsCardState(
            stabilityDays: 900.0,
            difficulty: 2.0,
            reps: 15,
            lapses: 0,
            lastReviewMillis: now - 30 * Fsrs5Scheduler.dayMillis,
            dueMillis: now,
            status: .active
        )
        let veteranDormant = Fsrs5Scheduler.deferAsTooEasy(current: veteran, nowMillis: now)
        XCTAssertEqual(veteranDormant.status, .dormant)
        let veteranDays = Fsrs5Scheduler.dormancyDaysRemaining(state: veteranDormant, nowMillis: now)
        XCTAssertEqual(veteranDays, Fsrs5Scheduler.maxEasyDormancyDays)
        XCTAssertEqual(veteranDormant.scheduledIntervalDays, Fsrs5Scheduler.maxEasyDormancyDays)

        // Very tiny stability card MUST still clamp strictly to >= 30 days
        let tiny = FsrsCardState(stabilityDays: 0.4, difficulty: 8.0, reps: 1, lapses: 1)
        let tinyDormant = Fsrs5Scheduler.deferAsTooEasy(current: tiny, nowMillis: now)
        XCTAssertEqual(tinyDormant.status, .dormant)
        let tinyDays = Fsrs5Scheduler.dormancyDaysRemaining(state: tinyDormant, nowMillis: now)
        XCTAssertGreaterThanOrEqual(tinyDays, Fsrs5Scheduler.minEasyDormancyDays)
        XCTAssertLessThanOrEqual(tinyDays, Fsrs5Scheduler.maxEasyDormancyDays)
    }

    func testFsrsReinforcementNeverUpgradesMastery() {
        let now: Int64 = 1_735_000_000_000
        let missed = Fsrs5Scheduler.review(
            current: FsrsCardState(stabilityDays: 6.0, difficulty: 5.5, reps: 3, lapses: 0, lastReviewMillis: now - 5 * Fsrs5Scheduler.dayMillis),
            rating: .again,
            nowMillis: now,
            isReinforcement: false
        )

        // Formal invariant `reinforcement_never_upgrades_mastery`:
        // Every rating during reinforcement leaves card state strictly identical.
        for rating in FsrsRating.allCases {
            let afterReinforcement = Fsrs5Scheduler.review(
                current: missed,
                rating: rating,
                nowMillis: now + 60_000,
                isReinforcement: true
            )
            XCTAssertEqual(afterReinforcement, missed)
        }
    }

    func testFsrsFloorExclusionReversible() {
        let original = FsrsCardState(
            stabilityDays: 14.5,
            difficulty: 4.2,
            reps: 5,
            lapses: 1,
            lastReviewMillis: 1_735_000_000_000,
            dueMillis: 1_736_200_000_000,
            status: .active
        )

        let excluded = Fsrs5Scheduler.setVisibility(current: original, status: .floorExcluded)
        XCTAssertEqual(excluded.status, .floorExcluded)

        let restored = Fsrs5Scheduler.restoreActive(current: excluded)
        XCTAssertEqual(restored.status, .active)
        XCTAssertEqual(restored.stabilityDays, original.stabilityDays)
        XCTAssertEqual(restored.difficulty, original.difficulty)
        XCTAssertEqual(restored.reps, original.reps)
        XCTAssertEqual(restored.lapses, original.lapses)
    }

    func testFsrsShouldWakeDormantAndUserSuppressedNeverAutoWakes() {
        let startMillis: Int64 = 1_735_000_000_000
        let baseCard = FsrsCardState(
            stabilityDays: 12.0,
            difficulty: 4.5,
            reps: 4,
            lapses: 1,
            lastReviewMillis: startMillis - 5 * Fsrs5Scheduler.dayMillis,
            dueMillis: startMillis,
            status: .active
        )

        // 1. Finite dormancy from `deferAsTooEasy` does NOT wake before `dueMillis`,
        //    and MUST wake once `nowMillis >= dueMillis` while preserving learned FSRS history.
        let dormant = Fsrs5Scheduler.deferAsTooEasy(current: baseCard, nowMillis: startMillis)
        XCTAssertEqual(dormant.status, .dormant)
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: dormant, nowMillis: startMillis))
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: dormant, nowMillis: dormant.dueMillis - 1))
        XCTAssertEqual(
            Fsrs5Scheduler.wakeIfDormancyExpired(state: dormant, nowMillis: dormant.dueMillis - 1),
            dormant
        )

        XCTAssertTrue(Fsrs5Scheduler.shouldWakeDormant(state: dormant, nowMillis: dormant.dueMillis))
        let woken = Fsrs5Scheduler.wakeIfDormancyExpired(state: dormant, nowMillis: dormant.dueMillis)
        XCTAssertEqual(woken.status, .active)
        XCTAssertEqual(woken.stabilityDays, dormant.stabilityDays)
        XCTAssertEqual(woken.difficulty, dormant.difficulty)
        XCTAssertEqual(woken.reps, dormant.reps)
        XCTAssertEqual(woken.lapses, dormant.lapses)

        // Guaranteed wake after 365 days (`easy_defer_eventually_wakes`)
        let after365Days = startMillis + Int64(Fsrs5Scheduler.maxEasyDormancyDays) * Fsrs5Scheduler.dayMillis
        XCTAssertTrue(Fsrs5Scheduler.shouldWakeDormant(state: dormant, nowMillis: after365Days))

        // 2. Explicit permanent `.userSuppressed` NEVER auto-wakes for any timestamp!
        let suppressed = Fsrs5Scheduler.setVisibility(current: baseCard, status: .userSuppressed)
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: suppressed, nowMillis: startMillis))
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: suppressed, nowMillis: after365Days))
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: suppressed, nowMillis: Int64.max - 1))
        XCTAssertEqual(
            Fsrs5Scheduler.wakeIfDormancyExpired(state: suppressed, nowMillis: after365Days),
            suppressed
        )

        // 3. `.active`, `.floorExcluded`, and non-finite `Int64.max` sentinel do not wake
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: baseCard, nowMillis: after365Days))
        let floorExcluded = Fsrs5Scheduler.setVisibility(current: baseCard, status: .floorExcluded)
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: floorExcluded, nowMillis: after365Days))
        let infiniteSentinel = FsrsCardState(dueMillis: Int64.max, status: .dormant)
        XCTAssertFalse(Fsrs5Scheduler.shouldWakeDormant(state: infiniteSentinel, nowMillis: Int64.max))
    }

    // MARK: - 2. Hexagonal DAG, PII Redaction & Strict Accent Isolation (HexagonalDag.lean)

    func testHexagonalArchitectureAcyclicAndCoreIndependent() {
        // Strict irreflexivity & core independence (`core_independent_of_platforms`)
        for module in HexagonalModule.allCases {
            XCTAssertFalse(HexagonalModule.allowedDependency(from: module, to: module))
        }
        let cores = HexagonalModule.allCases.filter(\.isCore)
        let platforms = HexagonalModule.allCases.filter { !$0.isCore }
        for core in cores {
            for platform in platforms {
                XCTAssertFalse(HexagonalModule.allowedDependency(from: core, to: platform))
                XCTAssertTrue(HexagonalModule.allowedDependency(from: platform, to: core))
            }
        }
    }

    func testPiiRedactorRoundtripAndGatewayNeverLeaksRawPii() async throws {
        let rawEmail = "reader.alice@example.com"
        let rawPhone = "13812345678"
        let rawCard = "4111-2222-3333-4444"
        let rawApiKey = "sk-liveSecretToken1234567890"
        let rawGitHubToken = "ghp_AbCdEfGhIjKlMnOpQrStUvWxYz1234"
        let sample = "联系 \(rawEmail) 或 \(rawPhone)，卡号 \(rawCard)，密钥 \(rawApiKey) / \(rawGitHubToken)。"

        let redactor = PiiRedactor()
        let redacted = redactor.redact(sample)
        XCTAssertTrue(redacted.containsRedactions)
        XCTAssertFalse(redacted.masked.contains(rawEmail))
        XCTAssertFalse(redacted.masked.contains(rawPhone))
        XCTAssertFalse(redacted.masked.contains(rawCard))
        XCTAssertFalse(redacted.masked.contains(rawApiKey))
        XCTAssertFalse(redacted.masked.contains(rawGitHubToken))
        XCTAssertTrue(redacted.masked.contains("[[MIXREAD_PII_0]]"))
        XCTAssertEqual(redactor.restore(redacted.masked, tokens: redacted.tokens), sample)

        // Formal invariant `remote_translation_requires_pii_redaction`:
        // Verify a mock remote port NEVER receives any raw PII.
        let mockRemote = SpyRemoteTranslationPort()
        let gateway = SafeRemoteTranslationGateway(port: mockRemote, redactor: redactor)
        let result = try await gateway.translate(TranslationRequest(text: sample, pair: .zhToEn))

        let captured = await mockRemote.lastCapturedText
        XCTAssertFalse(captured.contains(rawEmail))
        XCTAssertFalse(captured.contains(rawPhone))
        XCTAssertFalse(captured.contains(rawCard))
        XCTAssertFalse(captured.contains(rawApiKey))
        XCTAssertFalse(captured.contains(rawGitHubToken))
        XCTAssertTrue(result.piiRedacted)
        XCTAssertTrue(result.translatedText.contains(rawEmail))
        XCTAssertTrue(result.translatedText.contains(rawPhone))

        // Transition FSM forbids direct .raw -> .sendRemote
        XCTAssertNil(TranslationPipelineFsm.step(.raw, event: .sendRemote))
        XCTAssertEqual(TranslationPipelineFsm.step(.raw, event: .redactPii), .redacted)
        XCTAssertEqual(
            TranslationPipelineFsm.step(.redacted, event: .sendRemote),
            .dispatchedRemote(piiRedacted: true)
        )
    }

    func testSpeechLocaleStrictIsolationAndNightQuietGate() {
        XCTAssertTrue(SpeechLocaleIsolation.matchesStrictAccent(candidateLocale: "en-GB", requestedLocale: "en-GB"))
        XCTAssertTrue(SpeechLocaleIsolation.matchesStrictAccent(candidateLocale: "en_gb", requestedLocale: "en-GB"))
        XCTAssertFalse(SpeechLocaleIsolation.matchesStrictAccent(candidateLocale: "en-US", requestedLocale: "en-GB"))
        XCTAssertFalse(SpeechLocaleIsolation.matchesStrictAccent(candidateLocale: "en-GB", requestedLocale: "en-US"))

        XCTAssertTrue(SpeechLocaleIsolation.shouldSuppressSpeech(quietMode: true, userInitiated: false))
        XCTAssertFalse(SpeechLocaleIsolation.shouldSuppressSpeech(quietMode: true, userInitiated: true))
        XCTAssertFalse(SpeechLocaleIsolation.shouldSuppressSpeech(quietMode: false, userInitiated: false))
    }

    // MARK: - 3. SparseMatcher Disjointness & Compound/Courtesy Shields (MatcherSafety.lean)

    func testSelectSpansDisjointSortedCapAndProtected() throws {
        let protectedSpan = try XCTUnwrap(TextSpan(start: 10, stop: 16))
        let candidates = try [
            XCTUnwrap(TextSpan(start: 0, stop: 2)),
            XCTUnwrap(TextSpan(start: 1, stop: 4)),  // overlaps first
            XCTUnwrap(TextSpan(start: 5, stop: 7)),  // respects minGap=2 (2 + 2 <= 5)
            XCTUnwrap(TextSpan(start: 12, stop: 14)), // intersects protected [10, 16)
            XCTUnwrap(TextSpan(start: 18, stop: 20)),
            XCTUnwrap(TextSpan(start: 24, stop: 26)),
        ]

        let selected = SparseMatcher.selectSpans(
            protectedSpans: [protectedSpan],
            minGap: 2,
            cap: 3,
            candidates: candidates
        )

        // 1. Respects cap
        XCTAssertLessThanOrEqual(selected.count, 3)
        XCTAssertEqual(selected.count, 3)

        // 2. Never intersects protected span
        for span in selected {
            XCTAssertFalse(span.overlaps(protectedSpan))
        }

        // 3. Strictly sorted, disjoint, and respects minGap
        for idx in 1..<selected.count {
            XCTAssertLessThanOrEqual(selected[idx - 1].stop + 2, selected[idx].start)
            XCTAssertFalse(selected[idx - 1].overlaps(selected[idx]))
        }
    }

    func testSparseMatcherCompoundCourtesyAndCodeShields() {
        let rules: [LexiconRule] = [
            LexiconRule(id: "r:water", source: "水", target: "water", ipaUs: "/ˈwɔːtər/", meaning: "水", tier: .tier1),
            LexiconRule(id: "r:mouth", source: "口", target: "mouth", ipaUs: "/maʊθ/", meaning: "口", tier: .tier1),
            LexiconRule(id: "r:longevity", source: "长生", target: "immortality", ipaUs: "/ˌɪmɔːrˈtæləti/", meaning: "长生", tier: .tier4),
            LexiconRule(id: "r:hard_to_say", source: "说不出口", target: "hard to say", ipaUs: "/hɑːrd/", meaning: "说不出口", tier: .tier3),
            LexiconRule(id: "r:memory", source: "记忆", target: "memory", ipaUs: "/ˈmeməri/", meaning: "记忆", tier: .tier2),
            LexiconRule(id: "r:neat", source: "工整", target: "neat", ipaUs: "/niːt/", meaning: "工整", tier: .tier3),
        ]
        let matcher = SparseMatcher(rules: rules)
        let config = SparseMatcherConfig(minGap: 0, cap: 20)

        // 1. `水平` blocks `水`; `出口` blocks `口`
        let compoundMatches = matcher.match(in: "他的技术水平很高，从出口离开后留下一段记忆。", config: config)
        XCTAssertFalse(compoundMatches.contains(where: { $0.rule.id == "r:water" }))
        XCTAssertFalse(compoundMatches.contains(where: { $0.rule.id == "r:mouth" }))
        XCTAssertTrue(compoundMatches.contains(where: { $0.rule.id == "r:memory" }))

        // 2. Classical courtesy name `字长生` blocks `长生`, while ordinary `字迹工整` is NOT falsely blocked
        let courtesyMatches = matcher.match(in: "此人姓陈，字长生，生平字迹工整，留下珍贵记忆。", config: config)
        XCTAssertFalse(courtesyMatches.contains(where: { $0.rule.id == "r:longevity" }))
        XCTAssertTrue(courtesyMatches.contains(where: { $0.rule.id == "r:neat" }))
        XCTAssertTrue(courtesyMatches.contains(where: { $0.rule.id == "r:memory" }))

        // 3. Whole-phrase rule `说不出口` still matches even though `口` inside it is blocked
        let idiomMatches = matcher.match(in: "这句话实在说不出口。", config: config)
        XCTAssertEqual(idiomMatches.map(\.rule.id), ["r:hard_to_say"])

        // 4. Inline backtick code & URLs are strictly protected
        let codeMatches = matcher.match(in: "请查看 `记忆` 变量和 https://example.com/记忆 链接，但正文记忆应匹配。", config: config)
        XCTAssertEqual(codeMatches.count, 1)
        XCTAssertGreaterThan(codeMatches[0].span.start, 30)
    }

    // MARK: - 4. ReviewSessionFsm (ReviewSessionFsm.lean)

    func testReceiptNonBlockingUniversalAndHudBackDirectExit() {
        // `receipt_non_blocking_universal`: all 5 nav/reading events leave `.receipt` immediately
        let navEvents: [SessionEvent] = [.pageTurn, .blankTap, .tokenTap, .swipe, .volumeKey]
        for event in navEvents {
            XCTAssertTrue(ReviewSessionFsm.isNavOrReadingEvent(event))
            let next = ReviewSessionFsm.stepState(.receipt, event: event)
            XCTAssertNotEqual(next, .receipt)
            XCTAssertEqual(next, .reading)
        }

        // `hud_back_exits_to_bookshelf`: direct exit from reading, invited, quietPending, reviewing, receipt
        let activeStates: [SessionState] = [.reading, .invited, .quietPending, .reviewing, .receipt]
        for state in activeStates {
            XCTAssertEqual(ReviewSessionFsm.stepState(state, event: .hudBack), .exitedToBookshelf)
        }
    }

    func testReinforcementQueueBoundedAndSkipZeroPenalty() throws {
        let now: Int64 = 1_735_000_000_000
        let sampleRules = Array(StarterLexicon.rules.prefix(4))
        var session = StudyQuizSession.buildDeck(from: sampleRules, wordStates: [:], deckSize: 4)
        XCTAssertEqual(session.initialSize, 4)

        // 1. Skip card 0 -> zero penalty (`skip_zero_penalty`: wordStates strictly unchanged!)
        let statesBeforeSkip = session.wordStates
        XCTAssertTrue(session.skipCurrent())
        XCTAssertEqual(session.wordStates, statesBeforeSkip)
        XCTAssertEqual(session.skippedCount, 1)

        // 2. Miss card 1 -> enqueues AT MOST ONE +1 reinforcement card at end of queue
        let card1 = try XCTUnwrap(session.currentCard)
        let wrongOpt1 = try XCTUnwrap(card1.options.first(where: { !$0.isCorrect }))
        let missOutcome = try XCTUnwrap(session.submitChoice(optionId: wrongOpt1.id, nowMillis: now))
        XCTAssertFalse(missOutcome.isCorrect)
        XCTAssertTrue(missOutcome.enqueuedReinforcement)
        XCTAssertEqual(session.reinforcedCount, 1)
        XCTAssertTrue(session.respectsQueueBound)

        let stateAfterFirstMiss = try XCTUnwrap(session.wordStates[card1.wordId])
        XCTAssertEqual(stateAfterFirstMiss.lapses, 1)

        // Advance through remaining initial cards (2 and 3) via skip
        XCTAssertTrue(session.advanceAfterReveal())
        XCTAssertTrue(session.skipCurrent())
        XCTAssertTrue(session.skipCurrent())

        // Now at the +1 reinforcement card for card1!
        let recheckCard = try XCTUnwrap(session.currentCard)
        XCTAssertTrue(recheckCard.isReinforcement)
        XCTAssertEqual(recheckCard.wordId, card1.wordId)

        // Answering right on reinforcement MUST NOT upgrade mastery or erase lapse!
        let rightOpt = try XCTUnwrap(recheckCard.options.first(where: { $0.isCorrect }))
        let recheckOutcome = try XCTUnwrap(session.submitChoice(optionId: rightOpt.id, nowMillis: now + 30_000))
        XCTAssertTrue(recheckOutcome.wasReinforcement)
        XCTAssertFalse(recheckOutcome.enqueuedReinforcement)
        XCTAssertEqual(session.wordStates[card1.wordId], stateAfterFirstMiss)
        XCTAssertLessThanOrEqual(session.initialSize + session.reinforcedCount, 2 * session.initialSize)
    }

    // MARK: - 5. RelayoutAnchorPreservation (RelayoutAnchor.lean)

    func testRelayoutPreservesAnchorAcrossFontAndDormancyChanges() {
        let chapter = String(repeating: "这是用于验证重排锚点不回跳的中文长段落测试文本，确保每一页都有连续覆盖。\n", count: 40)
        let totalLen = chapter.count

        // Initial layout (e.g. font 18pt -> ~140 chars/page)
        let initialPages = RelayoutPaginator.paginate(text: chapter, maxCharsPerPage: 140)
        XCTAssertTrue(RelayoutPaginator.isValidPagination(totalLength: totalLen, pages: initialPages))
        XCTAssertGreaterThan(initialPages.count, 8)

        // Reader is on page 7
        let anchor = initialPages[6].start + 15
        XCTAssertLessThan(anchor, totalLen)

        // Relayout after larger font (e.g. 24pt -> ~90 chars/page) or word deferral
        let biggerFontPages = RelayoutPaginator.paginate(text: chapter, maxCharsPerPage: 90)
        XCTAssertTrue(RelayoutPaginator.isValidPagination(totalLength: totalLen, pages: biggerFontPages))
        let resolvedBigger = RelayoutPaginator.resolvePageForAnchor(pages: biggerFontPages, anchorCharOffset: anchor)
        XCTAssertGreaterThan(resolvedBigger, 0)
        XCTAssertLessThan(resolvedBigger, biggerFontPages.count)
        XCTAssertTrue(biggerFontPages[resolvedBigger].contains(anchor))

        // Relayout after smaller font (e.g. 15pt -> ~220 chars/page)
        let smallerFontPages = RelayoutPaginator.paginate(text: chapter, maxCharsPerPage: 220)
        XCTAssertTrue(RelayoutPaginator.isValidPagination(totalLength: totalLen, pages: smallerFontPages))
        let resolvedSmaller = RelayoutPaginator.resolvePageForAnchor(pages: smallerFontPages, anchorCharOffset: anchor)
        XCTAssertGreaterThan(resolvedSmaller, 0)
        XCTAssertTrue(smallerFontPages[resolvedSmaller].contains(anchor))
    }

    // MARK: - 6. UrlArticleExtractor (WeChat Official Account + Generic HTML)

    func testWeChatOfficialAccountExtraction() throws {
        let url = "https://mp.weixin.qq.com/s/mixread-v3-demo"
        XCTAssertTrue(UrlArticleExtractor.isWeChatOfficialURL(url))

        let wechatHTML = """
        <!DOCTYPE html>
        <html>
        <head><title>fallback title</title></head>
        <body>
          <h1 class="rich_media_title" id="activity-name">
            用 Lean 4 证明阅读器不变量 &amp; 排印之美
          </h1>
          <a id="js_name" href="javascript:void(0);">MixRead 实验室</a>
          <div class="rich_media_content" id="js_content" style="visibility: hidden;">
            <section><p>第一段正文：稀疏行内沉浸阅读让中文长篇小说保持自然节奏。</p></section>
            <div>
              <div><p>第二段正文：嵌套 div 与 <strong>行内强调</strong> 应完整保留。</p></div>
            </div>
            <script>window.__wx_noise = true;</script>
            <p>长按识别二维码关注我们</p>
          </div>
        </body>
        </html>
        """

        let doc = try UrlArticleExtractor.extractFromHTML(urlString: url, html: wechatHTML)
        XCTAssertTrue(doc.isWeChatOfficial)
        XCTAssertEqual(doc.siteName, "微信公众号")
        XCTAssertEqual(doc.title, "用 Lean 4 证明阅读器不变量 & 排印之美")
        XCTAssertEqual(doc.author, "MixRead 实验室")
        XCTAssertTrue(doc.content.contains("第一段正文"))
        XCTAssertTrue(doc.content.contains("嵌套 div 与 行内强调 应完整保留"))
        XCTAssertFalse(doc.content.contains("__wx_noise"))
        XCTAssertFalse(doc.content.contains("长按识别二维码"))
    }

    func testGenericArticleExtractionAndInvalidSchemeRejection() throws {
        let blogURL = "https://engineering.example.org/posts/mixread-swift"
        XCTAssertFalse(UrlArticleExtractor.isWeChatOfficialURL(blogURL))

        let blogHTML = """
        <html>
        <head>
          <meta property="og:title" content="Deterministic Sparse Reading on iOS" />
          <meta name="author" content="MixRead Team" />
          <meta property="og:site_name" content="Engineering Notes" />
        </head>
        <body>
          <nav><a href="/a">Home</a><a href="/b">Docs</a><a href="/c">Pricing</a></nav>
          <div class="sidebar">
            <a href="/1">Link One</a><a href="/2">Link Two</a><a href="/3">Link Three</a>
          </div>
          <article>
            <p>First paragraph explains why deterministic O(N) trie matching keeps CPU usage minimal during continuous reading.</p>
            <p>Second paragraph verifies pure color-temperature eye care preserves OLED true black without washing out contrast.</p>
          </article>
          <footer>Copyright 2026</footer>
        </body>
        </html>
        """

        let doc = try UrlArticleExtractor.extractFromHTML(urlString: blogURL, html: blogHTML)
        XCTAssertFalse(doc.isWeChatOfficial)
        XCTAssertEqual(doc.title, "Deterministic Sparse Reading on iOS")
        XCTAssertEqual(doc.author, "MixRead Team")
        XCTAssertEqual(doc.siteName, "Engineering Notes")
        XCTAssertTrue(doc.content.contains("deterministic O(N) trie matching"))
        XCTAssertTrue(doc.content.contains("preserves OLED true black"))
        XCTAssertFalse(doc.content.contains("Copyright 2026"))

        XCTAssertThrowsError(
            try UrlArticleExtractor.extractFromHTML(urlString: "file:///etc/passwd", html: "<p>x</p>")
        )
        XCTAssertThrowsError(
            try UrlArticleExtractor.extractFromHTML(urlString: "javascript:alert(1)", html: "<p>x</p>")
        )
    }

    // MARK: - 7. EyeCareColorTemp & WCAG HintStylePolicy

    func testEyeCare6500KIdentityAndOledTrueBlackPreserved() {
        XCTAssertEqual(EyeCareColorTemp.rgbGains(forKelvin: 6500), .identity)

        let g5000 = EyeCareColorTemp.rgbGains(forKelvin: 5000)
        let g3000 = EyeCareColorTemp.rgbGains(forKelvin: 3000)
        let g2700 = EyeCareColorTemp.rgbGains(forKelvin: 2700)
        XCTAssertGreaterThan(g5000.b, g3000.b)
        XCTAssertGreaterThan(g3000.b, g2700.b)

        // OLED true black (0, 0, 0) stays strictly (0, 0, 0) across all Kelvin values
        for kelvin in [6500, 5000, 4000, 3000, 2700] {
            let out = EyeCareColorTemp.applyMultiply(rgb: (0.0, 0.0, 0.0), kelvin: kelvin)
            XCTAssertEqual(out.r, 0.0)
            XCTAssertEqual(out.g, 0.0)
            XCTAssertEqual(out.b, 0.0)
        }

        XCTAssertTrue(EyeCareColorTemp.isNightQuiet(kelvin: 3500))
        XCTAssertTrue(EyeCareColorTemp.isNightQuiet(kelvin: 3000))
        XCTAssertFalse(EyeCareColorTemp.isNightQuiet(kelvin: 4000))

        // Direct dark-mode Stage 1 alpha is 0.55 (never doubly multiplied by 0.76!)
        let darkStage1 = HintStylePolicy.resolve(stage: 1, isDarkBackground: true)
        XCTAssertEqual(darkStage1.hintAlpha, 0.55, accuracy: 1e-9)
    }

    // MARK: - 8. ReaderOverlayFsm (ReaderOverlayFsm.lean)

    func testReaderOverlayFsmMutualExclusionNonBlockingReceiptAndHudBack() throws {
        let sampleSpan = try XCTUnwrap(TextSpan(start: 0, stop: 2))
        let sampleRule = try XCTUnwrap(StarterLexicon.rules.first)
        let payload = WordLookupPayload(
            tokenId: "tok-1",
            match: SparseMatch(span: sampleSpan, rule: sampleRule),
            sentence: sampleRule.sampleSentence
        )
        let receipt = ReadingReceipt(
            id: "rcpt-1",
            bookTitle: "故乡",
            chapterTitle: "第 1 页",
            effectiveMinutes: 12,
            hanziCount: 1500,
            encounteredTargets: ["memory"],
            newFamiliarCount: 2,
            isNightQuiet: false,
            createdAtMillis: 1_735_000_000_000
        )

        let eyeRestSeed = EyeRestState(
            phase: .resting(remainingSeconds: 20, totalSeconds: 20),
            elapsedReadSeconds: 0,
            intervalSeconds: 1500,
            restDurationSeconds: 20,
            skipsToday: 0,
            tipIndex: 0
        )

        let allStates: [ReaderOverlayState] = [
            .cleanReading,
            .hudVisible,
            .wordLookup(payload: payload, aiState: .idle),
            .lightReview,
            .readingReceipt(receipt),
            .styleSheet,
            .tocSheet,
            .mixReadSheet,
            .eyeRestInterstitial(eyeRestSeed),
        ]

        let allEvents: [ReaderOverlayEvent] = [
            .tapCenter,
            .pageTurn,
            .swipeAction,
            .volumeKey,
            .tapToken(payload),
            .updateLookupAi(tokenId: "tok-1", state: .loading),
            .openReview,
            .showReceipt(receipt),
            .openStyle,
            .openToc,
            .openMixRead,
            .openEyeRest(eyeRestSeed),
            .updateEyeRest(eyeRestSeed),
            .hudBack,
            .systemBack,
            .dismiss,
        ]

        // Theorem 1 & 5: Mutual exclusion + invitation banner strictly in `.cleanReading`
        for state in allStates {
            let count = ReaderOverlayFsm.activeCount(state)
            XCTAssertLessThanOrEqual(count, 1)
            XCTAssertEqual(count == 0, state == .cleanReading)
            XCTAssertEqual(ReaderOverlayFsm.canShowInvitationBanner(state), state == .cleanReading)

            // Every transition preserves mutual exclusion
            for event in allEvents {
                let next = ReaderOverlayFsm.reduce(state, event)
                XCTAssertLessThanOrEqual(ReaderOverlayFsm.activeCount(next.state), 1)
            }
        }

        // Theorem 2: Non-blocking reading receipt exits immediately on EVERY reading/nav event
        for event in allEvents where ReaderOverlayFsm.isReadingOrNavEvent(event) {
            let next = ReaderOverlayFsm.reduce(.readingReceipt(receipt), event)
            XCTAssertNil(next.state.activeReceipt)
            XCTAssertEqual(next.effect, .dismissReceiptTracker)
        }

        // Theorem 3: `hudVisible + hudBack -> (.cleanReading, .exitToBookshelf)`
        XCTAssertEqual(
            ReaderOverlayFsm.reduce(.hudVisible, .hudBack),
            OverlayTransition(state: .cleanReading, effect: .exitToBookshelf)
        )

        // Theorem 4: `systemBack` exits from `.cleanReading`, collapses every active overlay to `.cleanReading`
        XCTAssertEqual(
            ReaderOverlayFsm.reduce(.cleanReading, .systemBack),
            OverlayTransition(state: .cleanReading, effect: .exitToBookshelf)
        )
        for state in allStates where state != .cleanReading {
            XCTAssertEqual(ReaderOverlayFsm.reduce(state, .systemBack).state, .cleanReading)
        }
    }

    func testReaderOverlayFsmStaleTokenIdGuardForAsyncAiUpdate() throws {
        let spanA = try XCTUnwrap(TextSpan(start: 0, stop: 2))
        let spanB = try XCTUnwrap(TextSpan(start: 5, stop: 7))
        let ruleA = StarterLexicon.rules[0]
        let ruleB = StarterLexicon.rules[1]
        let payloadA = WordLookupPayload(
            tokenId: "page0:tokA",
            match: SparseMatch(span: spanA, rule: ruleA),
            sentence: ruleA.sampleSentence
        )
        let payloadB = WordLookupPayload(
            tokenId: "page0:tokB",
            match: SparseMatch(span: spanB, rule: ruleB),
            sentence: ruleB.sampleSentence
        )
        let readyExplain = AiWordExplain(
            contextMeaning: "本句语境含义",
            nuance: "克制语感",
            etymology: "词源提示",
            fromCache: false,
            redactedCount: 0,
            route: .remoteByokLlm
        )

        // Open lookup for token A and mark loading
        let openedA = ReaderOverlayFsm.reduce(.cleanReading, .tapToken(payloadA))
        let loadingA = ReaderOverlayFsm.reduce(
            openedA.state,
            .updateLookupAi(tokenId: payloadA.tokenId, state: .loading)
        )
        XCTAssertEqual(loadingA.state, .wordLookup(payload: payloadA, aiState: .loading))

        // Stale/wrong tokenId MUST be ignored without mutating current lookup state
        let staleIgnored = ReaderOverlayFsm.reduce(
            loadingA.state,
            .updateLookupAi(tokenId: "stale:other", state: .ready(readyExplain))
        )
        XCTAssertEqual(staleIgnored.state, loadingA.state)
        XCTAssertEqual(staleIgnored.effect, .none)

        // Switching to token B resets AI state to `.idle`; late response for token A is ignored
        let switchedB = ReaderOverlayFsm.reduce(loadingA.state, .tapToken(payloadB))
        XCTAssertEqual(switchedB.state, .wordLookup(payload: payloadB, aiState: .idle))
        let lateForA = ReaderOverlayFsm.reduce(
            switchedB.state,
            .updateLookupAi(tokenId: payloadA.tokenId, state: .ready(readyExplain))
        )
        XCTAssertEqual(lateForA.state, switchedB.state)

        // Dismissing lookup to `.cleanReading`: late response MUST NEVER re-open closed card
        let dismissed = ReaderOverlayFsm.reduce(switchedB.state, .dismiss)
        XCTAssertEqual(dismissed.state, .cleanReading)
        XCTAssertEqual(dismissed.effect, .clearTokenSelection)
        let lateAfterDismiss = ReaderOverlayFsm.reduce(
            dismissed.state,
            .updateLookupAi(tokenId: payloadB.tokenId, state: .ready(readyExplain))
        )
        XCTAssertEqual(lateAfterDismiss.state, .cleanReading)
        XCTAssertEqual(lateAfterDismiss.effect, .none)
    }

    // MARK: - 9. MixReadAiGateway (AiGatewaySafety.lean)

    func testAiGatewayPiiRedactionBeforeRemoteDispatchForOpenAiAndGemini() async {
        let rawEmail = "reader.chen@example.com"
        let rawPhone = "13912345678"
        let rawCard = "4111-2222-3333-4444"
        let rawSecret = "sk-liveSecretToken1234567890"
        let sensitiveSentence = "联系 \(rawEmail) 或 \(rawPhone)，卡号 \(rawCard)，密钥 \(rawSecret) 里的 memory。"

        // 1. OpenAI-compatible remote dispatch MUST redact PII before reaching transport
        let openAiTransport = SpyAiHttpTransport { request in
            let body = request.bodyUTF8 ?? ""
            XCTAssertFalse(body.contains(rawEmail))
            XCTAssertFalse(body.contains(rawPhone))
            XCTAssertFalse(body.contains(rawCard))
            XCTAssertFalse(body.contains(rawSecret))
            XCTAssertTrue(body.contains("[[MIXREAD_PII_0]]"))
            let responseJSON = """
            {"choices":[{"message":{"content":"{\\"contextMeaning\\":\\"与 [[MIXREAD_PII_1]] 相关的记忆\\",\\"nuance\\":\\"怀旧语感\\",\\"etymology\\":\\"源自拉丁语 memoria\\"}"}}]}
            """
            return AiHttpResponse(statusCode: 200, bodyString: responseJSON)
        }
        let openAiGateway = MixReadAiGateway(transport: openAiTransport)
        let openAiConfig = MixReadAiConfig(
            enabled: true,
            provider: .openAI,
            apiKey: "test-key-not-in-body"
        )
        let openAiResult = await openAiGateway.explainWordInContext(
            word: "memory",
            source: "记忆",
            sentence: sensitiveSentence,
            config: openAiConfig
        )
        if case .ready(let explain) = openAiResult {
            XCTAssertEqual(explain.route, .remoteByokLlm)
            XCTAssertFalse(explain.fromCache)
            XCTAssertGreaterThanOrEqual(explain.redactedCount, 4)
            XCTAssertTrue(explain.contextMeaning.contains(rawEmail))
            XCTAssertEqual(explain.nuance, "怀旧语感")
            XCTAssertEqual(explain.etymology, "源自拉丁语 memoria")
        } else {
            XCTFail("Expected .ready from OpenAI mock transport, got \(openAiResult)")
        }

        // 2. Gemini remote dispatch MUST ALSO redact PII and pass API key via header
        let geminiTransport = SpyAiHttpTransport { request in
            XCTAssertTrue(request.url.absoluteString.contains(":generateContent"))
            XCTAssertEqual(request.headers["x-goog-api-key"], "gem-test-key")
            let body = request.bodyUTF8 ?? ""
            XCTAssertFalse(body.contains(rawEmail))
            XCTAssertFalse(body.contains(rawPhone))
            let responseJSON = """
            {"candidates":[{"content":{"parts":[{"text":"```json\\n{\\"contextMeaning\\":\\"深沉的回忆\\",\\"nuance\\":\\"文学色彩\\",\\"etymology\\":\\"memor\\"}\\n```"}]}}]}
            """
            return AiHttpResponse(statusCode: 200, bodyString: responseJSON)
        }
        let geminiGateway = MixReadAiGateway(transport: geminiTransport)
        let geminiConfig = MixReadAiConfig(
            enabled: true,
            provider: .gemini,
            apiKey: "gem-test-key"
        )
        let geminiResult = await geminiGateway.explainWordInContext(
            word: "memory",
            source: "记忆",
            sentence: sensitiveSentence,
            config: geminiConfig
        )
        if case .ready(let explain) = geminiResult {
            XCTAssertEqual(explain.route, .remoteByokLlm)
            XCTAssertEqual(explain.contextMeaning, "深沉的回忆")
            XCTAssertGreaterThanOrEqual(explain.redactedCount, 4)
        } else {
            XCTFail("Expected .ready from Gemini mock transport, got \(geminiResult)")
        }

        // 3. Formal model `dispatchAi` invariant (`remote_ai_dispatch_always_redacts_pii`)
        let remotePlan = MixReadAiGateway.dispatchAi(
            AiDispatchRequest(piiRedacted: false, isLocalEndpoint: false, hasCacheHit: false, aiEnabled: true),
            networkOk: true
        )
        XCTAssertEqual(remotePlan.route, .remoteByokLlm)
        XCTAssertTrue(remotePlan.effectiveRequest.piiRedacted)
        XCTAssertTrue(remotePlan.readingUnblocked)
    }

    func testAiGatewayLoopbackCheckAndOllamaLocalRouting() async {
        // Valid loopback URLs
        XCTAssertTrue(MixReadAiGateway.isLoopbackURL("http://127.0.0.1:11434/v1"))
        XCTAssertTrue(MixReadAiGateway.isLoopbackURL("http://localhost:11434/v1"))
        XCTAssertTrue(MixReadAiGateway.isLoopbackURL("https://localhost:8443"))
        XCTAssertTrue(MixReadAiGateway.isLoopbackURL("http://[::1]:11434/v1"))

        // Non-loopback / spoofed / invalid URLs strictly rejected
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL("https://127.0.0.1.evil.com/v1"))
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL("http://localhost.evil.com/v1"))
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL("http://localhost@evil.com/v1"))
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL("http://192.168.1.5:11434/v1"))
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL("http://0.0.0.0:11434/v1"))
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL("file:///etc/passwd"))
        XCTAssertFalse(MixReadAiGateway.isLoopbackURL(""))

        // Local Ollama loopback dispatches on `.localLoopbackLlm`
        let localTransport = SpyAiHttpTransport { _ in
            AiHttpResponse(
                statusCode: 200,
                bodyString: #"{"choices":[{"message":{"content":"本地模型简洁释义"}}]}"#
            )
        }
        let gateway = MixReadAiGateway(transport: localTransport)
        let localConfig = MixReadAiConfig(
            enabled: true,
            provider: .ollama,
            baseURL: "http://127.0.0.1:11434/v1"
        )
        let localState = await gateway.explainWordInContext(
            word: "latency",
            source: "延迟",
            sentence: "本地推理延迟极低。",
            config: localConfig
        )
        if case .ready(let explain) = localState {
            XCTAssertEqual(explain.route, .localLoopbackLlm)
            XCTAssertEqual(explain.contextMeaning, "本地模型简洁释义")
            XCTAssertEqual(explain.redactedCount, 0)
        } else {
            XCTFail("Expected .ready for local Ollama loopback, got \(localState)")
        }

        // Non-loopback Ollama URL is rejected cleanly with zero network calls
        let blockedTransport = SpyAiHttpTransport { _ in
            XCTFail("Transport must never be called for non-loopback Ollama URL")
            return AiHttpResponse(statusCode: 200, bodyString: "{}")
        }
        let blockedGateway = MixReadAiGateway(transport: blockedTransport)
        let nonLoopbackOllama = MixReadAiConfig(
            enabled: true,
            provider: .ollama,
            baseURL: "http://192.168.1.5:11434/v1"
        )
        let blockedResult = await blockedGateway.explainWordInContext(
            word: "latency",
            source: "延迟",
            sentence: "测试非回环拒绝",
            config: nonLoopbackOllama
        )
        if case .offlineFallback = blockedResult {
            let calls = await blockedTransport.callCount
            XCTAssertEqual(calls, 0)
        } else {
            XCTFail("Expected .offlineFallback for non-loopback Ollama")
        }
    }

    func testAiGatewayBoundedLruCacheAndOfflineFallback() async {
        // 1. Pure bounded LRU invariant (`bounded_lru_cache_invariant`: count <= maxEntries)
        var lru = BoundedLruCache<Int, String>(maxEntries: MixReadAiGateway.maxCacheEntries)
        for i in 0..<200 {
            lru.insert(i, value: "v\(i)")
            XCTAssertLessThanOrEqual(lru.count, MixReadAiGateway.maxCacheEntries)
        }
        XCTAssertEqual(lru.count, 128)
        XCTAssertNil(lru.get(0))
        XCTAssertEqual(lru.get(199), "v199")

        XCTAssertTrue(MixReadAiGateway.lruInsert(maxEntries: 0, cache: ["a", "b"], element: "c").isEmpty)

        // 2. Gateway cache hit avoids second transport call and respects small bound
        let transport = SpyAiHttpTransport { _ in
            AiHttpResponse(
                statusCode: 200,
                bodyString: #"{"choices":[{"message":{"content":"{\"contextMeaning\":\"释义\",\"nuance\":\"\",\"etymology\":\"\"}"}}]}"#
            )
        }
        let smallGateway = MixReadAiGateway(maxCacheEntries: 3, transport: transport)
        let config = MixReadAiConfig(enabled: true, provider: .openAI, apiKey: "k")

        let first = await smallGateway.explainWordInContext(word: "w0", source: "词0", sentence: "句0", config: config)
        let second = await smallGateway.explainWordInContext(word: "w0", source: "词0", sentence: "句0", config: config)
        let callsAfterHit = await transport.callCount
        XCTAssertEqual(callsAfterHit, 1)
        if case .ready(let explain1) = first, case .ready(let explain2) = second {
            XCTAssertFalse(explain1.fromCache)
            XCTAssertTrue(explain2.fromCache)
            XCTAssertEqual(explain2.route, .cacheHit)
        } else {
            XCTFail("Expected cache hit on repeat lookup")
        }

        for idx in 1...6 {
            _ = await smallGateway.explainWordInContext(
                word: "w\(idx)",
                source: "词\(idx)",
                sentence: "句\(idx)",
                config: config
            )
            let count = await smallGateway.cacheCount()
            XCTAssertLessThanOrEqual(count, 3)
        }

        // 3. Total offline fallback: default disabled config, HTTP 500, and thrown transport error
        let neverCalled = SpyAiHttpTransport { _ in
            XCTFail("Disabled config must make ZERO network requests")
            return AiHttpResponse(statusCode: 200, bodyString: "{}")
        }
        let offlineGateway = MixReadAiGateway(transport: neverCalled)
        XCTAssertFalse(MixReadAiConfig.disabled.enabled)
        XCTAssertFalse(MixReadAiConfig.disabled.isConfigured)
        let disabledResult = await offlineGateway.explainWordInContext(
            word: "vivid",
            source: "鲜明",
            sentence: "画面鲜明。",
            config: .disabled
        )
        if case .offlineFallback = disabledResult {
            let calls = await neverCalled.callCount
            XCTAssertEqual(calls, 0)
        } else {
            XCTFail("Expected .offlineFallback when disabled")
        }

        let http500Gateway = MixReadAiGateway(transport: SpyAiHttpTransport { _ in
            AiHttpResponse(statusCode: 500, bodyString: "Internal Server Error")
        })
        let err500 = await http500Gateway.explainWordInContext(
            word: "vivid",
            source: "鲜明",
            sentence: "测试 500",
            config: config
        )
        if case .offlineFallback = err500 {
            // Expected non-blocking fallback
        } else {
            XCTFail("Expected .offlineFallback on HTTP 500")
        }

        let throwingGateway = MixReadAiGateway(transport: SpyAiHttpTransport { _ in
            throw SimulatedNetworkOfflineError()
        })
        let errThrown = await throwingGateway.explainWordInContext(
            word: "vivid",
            source: "鲜明",
            sentence: "测试断网",
            config: config
        )
        if case .offlineFallback = errThrown {
            // Expected non-blocking fallback
        } else {
            XCTFail("Expected .offlineFallback when transport throws")
        }

        // Formal model outage theorem (`ai_failure_never_blocks_reading`)
        let outagePlan = MixReadAiGateway.dispatchAi(
            AiDispatchRequest(piiRedacted: false, isLocalEndpoint: false, hasCacheHit: false, aiEnabled: true),
            networkOk: false
        )
        XCTAssertEqual(outagePlan.outcome, .offlineFallback)
        XCTAssertTrue(outagePlan.readingUnblocked)
    }

    // MARK: - 10. VocabSizeAssessmentEngine (VocabAssessment.lean)

    func testVocabAssessmentBankIntegrityAndDeterministicSession() {
        XCTAssertEqual(VocabAssessmentBank.realItems.count, 180)
        XCTAssertEqual(VocabAssessmentBank.pseudowords.count, 45)

        let byTier = Dictionary(grouping: VocabAssessmentBank.realItems, by: \.tier)
        for tier in 1...6 {
            XCTAssertEqual(byTier[tier]?.count, 30, "Expected 30 real words in G\(tier)")
        }
        XCTAssertTrue(VocabAssessmentBank.pseudowords.allSatisfy { !$0.isReal && $0.tier == 0 })

        let allIds = (VocabAssessmentBank.realItems + VocabAssessmentBank.pseudowords).map(\.id)
        XCTAssertEqual(Set(allIds).count, allIds.count)

        let quickA = VocabSizeAssessmentEngine.buildSession(mode: .quick, seed: 42)
        let quickB = VocabSizeAssessmentEngine.buildSession(mode: .quick, seed: 42)
        XCTAssertEqual(quickA, quickB)
        XCTAssertEqual(quickA.count, VocabTestMode.quick.totalCount)
        XCTAssertEqual(quickA.count, 36)
        XCTAssertTrue(quickA[0].isReal)
        XCTAssertEqual(quickA[0].tier, 1)

        // No two pseudowords may appear back-to-back
        for idx in 1..<quickA.count {
            XCTAssertFalse(!quickA[idx - 1].isReal && !quickA[idx].isReal)
        }

        let standard = VocabSizeAssessmentEngine.buildSession(mode: .standard, seed: 99)
        XCTAssertEqual(standard.count, 75)
        XCTAssertEqual(standard.filter { !$0.isReal }.count, 15)
        XCTAssertEqual(standard.filter(\.isReal).count, 60)
    }

    func testVocabAssessmentPerfectAndNoisyGuessCorrection() {
        let items = VocabSizeAssessmentEngine.buildSession(mode: .standard, seed: 101)

        // 1. Perfect score: all real known, zero fake known -> 20,000, C2, reliable, window [5...6]
        var perfectAnswers: [String: Bool] = [:]
        for item in items {
            perfectAnswers[item.id] = item.isReal
        }
        let perfect = VocabSizeAssessmentEngine.evaluate(
            mode: .standard,
            items: items,
            answers: perfectAnswers
        )
        XCTAssertTrue(perfect.isReliable)
        XCTAssertEqual(perfect.falseAlarmCount, 0)
        XCTAssertEqual(perfect.estimatedVocabSize, 20_000)
        XCTAssertEqual(perfect.cefrGrade, .c2)
        XCTAssertEqual(perfect.recommendedFloorTier, 5)
        XCTAssertEqual(perfect.recommendedCeilingTier, 6)
        XCTAssertTrue(perfect.unknownRealWords.isEmpty)

        // 2. High-Threshold guess correction formula: correctedRate = max(0, (h - fa) / (1 - fa))
        //    With h = 0.80, fa = 0.20 -> (0.80 - 0.20) / (1 - 0.20) = 0.60 / 0.80 = 0.75
        XCTAssertEqual(
            VocabSizeAssessmentEngine.guessCorrectedRate(rawHitRate: 0.80, falseAlarmRate: 0.20),
            0.75,
            accuracy: 1e-9
        )
        XCTAssertEqual(
            VocabSizeAssessmentEngine.guessCorrectedRate(rawHitRate: 0.15, falseAlarmRate: 0.20),
            0.0,
            accuracy: 1e-9
        )

        // 3. Noisy session (3/15 fake = 20% false alarms, 8/10 real per band = 80% raw hit rate)
        var noisyAnswers: [String: Bool] = [:]
        var fakeYesRemaining = 3
        var tierYesRemaining: [Int: Int] = [1: 8, 2: 8, 3: 8, 4: 8, 5: 8, 6: 8]
        for item in items {
            if item.isReal {
                let rem = tierYesRemaining[item.tier] ?? 0
                if rem > 0 {
                    noisyAnswers[item.id] = true
                    tierYesRemaining[item.tier] = rem - 1
                } else {
                    noisyAnswers[item.id] = false
                }
            } else {
                if fakeYesRemaining > 0 {
                    noisyAnswers[item.id] = true
                    fakeYesRemaining -= 1
                } else {
                    noisyAnswers[item.id] = false
                }
            }
        }
        let noisy = VocabSizeAssessmentEngine.evaluate(
            mode: .standard,
            items: items,
            answers: noisyAnswers
        )
        XCTAssertTrue(noisy.isReliable)
        XCTAssertEqual(noisy.falseAlarmCount, 3)
        XCTAssertEqual(noisy.falseAlarmRate, 0.20, accuracy: 1e-9)
        for stat in noisy.tierStats {
            XCTAssertEqual(stat.rawHitRate, 0.80, accuracy: 1e-9)
            XCTAssertEqual(stat.correctedRate, 0.75, accuracy: 1e-9)
        }
        // 20,000 * 0.75 = 15,000 (strictly lower than naive 16,000 without guess correction)
        XCTAssertEqual(noisy.estimatedVocabSize, 15_000)
    }

    func testVocabAssessmentHighFalseAlarmInvalidatesAtFortyPercent() {
        // Exact boundary checks: fa >= 0.40 invalidates, fa < 0.40 remains reliable
        XCTAssertTrue(VocabSizeAssessmentEngine.isReliable(falseAlarmCount: 0, fakeTotalCount: 15))
        XCTAssertTrue(VocabSizeAssessmentEngine.isReliable(falseAlarmCount: 5, fakeTotalCount: 15))
        XCTAssertFalse(VocabSizeAssessmentEngine.isReliable(falseAlarmCount: 6, fakeTotalCount: 15)) // 0.40
        XCTAssertFalse(VocabSizeAssessmentEngine.isReliable(falseAlarmCount: 8, fakeTotalCount: 15)) // > 0.50
        XCTAssertTrue(VocabSizeAssessmentEngine.isReliable(falseAlarmCount: 3, fakeTotalCount: 10))
        XCTAssertFalse(VocabSizeAssessmentEngine.isReliable(falseAlarmCount: 4, fakeTotalCount: 10)) // 0.40

        // End-to-end evaluation with 6/15 fake selected (fa == 0.40) -> unreliable -> full window [1...6]
        let items = VocabSizeAssessmentEngine.buildSession(mode: .standard, seed: 202)
        var answers: [String: Bool] = [:]
        var fakesClaimed = 0
        for item in items {
            if item.isReal {
                answers[item.id] = true
            } else {
                if fakesClaimed < 6 {
                    answers[item.id] = true
                    fakesClaimed += 1
                } else {
                    answers[item.id] = false
                }
            }
        }
        let result = VocabSizeAssessmentEngine.evaluate(mode: .standard, items: items, answers: answers)
        XCTAssertFalse(result.isReliable)
        XCTAssertEqual(result.falseAlarmRate, 0.40, accuracy: 1e-9)
        XCTAssertEqual(result.recommendedFloorTier, 1)
        XCTAssertEqual(result.recommendedCeilingTier, 6)
    }

    func testVocabAssessmentCorpusBoundsAndRecommendedWindowInvariants() {
        // Theorem 1 (`guess_corrected_rate_bounded`)
        for h in stride(from: 0, through: 1200, by: 100) {
            for f in stride(from: 0, through: 1200, by: 100) {
                let permille = VocabSizeAssessmentEngine.guessCorrectedRatePermille(
                    hitRatePermille: h,
                    fakeRatePermille: f
                )
                XCTAssertGreaterThanOrEqual(permille, 0)
                XCTAssertLessThanOrEqual(permille, 1000)
            }
        }

        // Theorem 3 (`estimate_bounded_by_corpus`: <= 20,000 even for out-of-range inputs)
        XCTAssertEqual(
            VocabSizeAssessmentEngine.estimateVocabPermille(bandRatesPermille: [1000, 1000, 1000, 1000, 1000, 1000]),
            20_000
        )
        XCTAssertLessThanOrEqual(
            VocabSizeAssessmentEngine.estimateVocabPermille(bandRatesPermille: [5000, 5000, 5000, 5000, 5000, 5000]),
            VocabSizeAssessmentEngine.maxEstimatedVocabSize
        )

        // Theorem 4 (`recommended_window_valid`: 1 <= floor <= ceil <= 6)
        for reliable in [false, true] {
            for mastered in -2...10 {
                let win = VocabSizeAssessmentEngine.recommendWindow(
                    isReliable: reliable,
                    consecutiveMastered: mastered
                )
                XCTAssertGreaterThanOrEqual(win.floorTier, 1)
                XCTAssertLessThanOrEqual(win.floorTier, win.ceilingTier)
                XCTAssertLessThanOrEqual(win.ceilingTier, 6)
            }
        }
    }

    // MARK: - 11. PortContracts: 50ms TtsRouter & ContextualReplacementVetter (PortContracts.lean)

    func testTtsRouterSelectsFastReadyPluginWithinBudget() async {
        let fastPlugin = MockLocalTtsPlugin(
            pluginId: "piper-en-us-fast",
            estimatedColdStartMs: 28,
            isReady: true,
            supportedLocales: ["en-US", "en-GB"],
            speakSucceeds: true
        )
        let decision = TtsRouter.decide(
            preferred: .localNeuralPlugin,
            plugin: fastPlugin,
            requestedLocale: "en-US"
        )
        XCTAssertEqual(decision.provider, .localNeuralPlugin)
        XCTAssertTrue(decision.spoke)
        XCTAssertFalse(decision.fellBackToSystem)

        // Exact 50ms ceiling boundary is accepted (`coldStartMs <= maxBudgetMs`)
        let boundaryPlugin = MockLocalTtsPlugin(
            pluginId: "kokoro-50ms",
            estimatedColdStartMs: TtsRouter.maxColdStartMs,
            isReady: true,
            supportedLocales: ["en-GB"],
            speakSucceeds: true
        )
        let boundaryDecision = TtsRouter.decide(
            preferred: .localNeuralPlugin,
            plugin: boundaryPlugin,
            requestedLocale: "en-GB"
        )
        XCTAssertEqual(boundaryDecision.provider, .localNeuralPlugin)
        XCTAssertFalse(boundaryDecision.fellBackToSystem)

        let fallbackRecorder = FallbackCallRecorder()
        let runDecision = await TtsRouter.speakWithFallback(
            text: "ephemeral",
            locale: "en-US",
            preferred: .localNeuralPlugin,
            plugin: fastPlugin
        ) { _, _, _ in
            await fallbackRecorder.markCalled()
        }
        XCTAssertEqual(runDecision.provider, .localNeuralPlugin)
        let fallbackWasCalled = await fallbackRecorder.called
        XCTAssertFalse(fallbackWasCalled)
    }

    func testTtsRouterRejectsSlowNotReadyOrUnsupportedLocalePluginAndNeverBlocks() async {
        // 1. Slow plugin (> 50ms) strictly rejected -> instant `.systemOs` fallback
        let slowPlugin = MockLocalTtsPlugin(
            pluginId: "slow-neural-85ms",
            estimatedColdStartMs: 85,
            isReady: true,
            supportedLocales: ["en-US"],
            speakSucceeds: true
        )
        let slowDecision = TtsRouter.decide(preferred: .localNeuralPlugin, plugin: slowPlugin)
        XCTAssertEqual(slowDecision.provider, .systemOs)
        XCTAssertTrue(slowDecision.spoke)
        XCTAssertTrue(slowDecision.fellBackToSystem)

        // 2. Not-ready plugin strictly rejected -> instant `.systemOs` fallback
        let unreadyPlugin = MockLocalTtsPlugin(
            pluginId: "warming-plugin",
            estimatedColdStartMs: 12,
            isReady: false,
            supportedLocales: ["en-US"],
            speakSucceeds: true
        )
        let unreadyDecision = TtsRouter.decide(preferred: .localNeuralPlugin, plugin: unreadyPlugin)
        XCTAssertEqual(unreadyDecision.provider, .systemOs)
        XCTAssertTrue(unreadyDecision.spoke)
        XCTAssertTrue(unreadyDecision.fellBackToSystem)

        // 3. Unsupported strict accent (`en-GB` requested on `en-US`-only plugin) -> fallback
        let usOnlyPlugin = MockLocalTtsPlugin(
            pluginId: "us-only",
            estimatedColdStartMs: 15,
            isReady: true,
            supportedLocales: ["en-US"],
            speakSucceeds: true
        )
        let accentDecision = TtsRouter.decide(
            preferred: .localNeuralPlugin,
            plugin: usOnlyPlugin,
            requestedLocale: "en-GB"
        )
        XCTAssertEqual(accentDecision.provider, .systemOs)
        XCTAssertTrue(accentDecision.fellBackToSystem)

        // 4. Nil plugin & `.byokCloud` always route immediately with `spoke == true`
        for provider in TtsProviderKind.allCases {
            let d = TtsRouter.decide(preferred: provider, plugin: nil)
            XCTAssertEqual(d.provider, .systemOs)
            XCTAssertTrue(d.spoke)
        }

        // 5. Runtime speak failure falls back immediately to system synthesizer
        let failingPlugin = MockLocalTtsPlugin(
            pluginId: "failing-runtime",
            estimatedColdStartMs: 10,
            isReady: true,
            supportedLocales: ["en-US"],
            speakSucceeds: false
        )
        let fallbackRecorder = FallbackCallRecorder()
        let runtimeDecision = await TtsRouter.speakWithFallback(
            text: "resilient",
            locale: "en-US",
            preferred: .localNeuralPlugin,
            plugin: failingPlugin
        ) { _, _, _ in
            await fallbackRecorder.markCalled()
        }
        XCTAssertEqual(runtimeDecision.provider, .systemOs)
        XCTAssertTrue(runtimeDecision.spoke)
        XCTAssertTrue(runtimeDecision.fellBackToSystem)
        let fallbackCalled = await fallbackRecorder.called
        XCTAssertTrue(fallbackCalled)
    }

    func testContextualVetterPreservesCapProtectedSpansAndRefinesGloss() async throws {
        let paragraph = "他的记忆非常鲜明，但也有转瞬即逝的寂静。"
        let rules = Array(StarterLexicon.rules.prefix(4))
        let candidates = try [
            SparseMatch(span: XCTUnwrap(TextSpan(start: 2, stop: 4)), rule: rules[0]),
            SparseMatch(span: XCTUnwrap(TextSpan(start: 6, stop: 8)), rule: rules[1]),
            SparseMatch(span: XCTUnwrap(TextSpan(start: 12, stop: 16)), rule: rules[2]),
            SparseMatch(span: XCTUnwrap(TextSpan(start: 17, stop: 19)), rule: rules[3]),
        ]
        let protectedSpan = ProtectedSpan(
            span: try XCTUnwrap(TextSpan(start: 12, stop: 16)),
            reason: .custom,
            strictSubmatchOnly: false
        )

        let vetter = MockContextualVetter(
            vetterId: "local-slm-vetter",
            isAvailable: true,
            verdicts: [
                ContextualVettingGateway.candidateKey(candidates[0]): .refineGloss(contextualMeaning: "本段语境：珍贵回忆"),
                ContextualVettingGateway.candidateKey(candidates[1]): .drop,
                ContextualVettingGateway.candidateKey(candidates[2]): .keep,
                ContextualVettingGateway.candidateKey(candidates[3]): .keep,
            ]
        )

        let vetted = await ContextualVettingGateway.vetWithFallback(
            paragraph: paragraph,
            candidates: candidates,
            vetter: vetter,
            maxPerPage: 2,
            protectedSpans: [protectedSpan]
        )

        // Respects cap <= 2, dropped candidate[1], shielded candidate[2], kept refined[0] and kept[3]
        XCTAssertLessThanOrEqual(vetted.count, 2)
        XCTAssertLessThanOrEqual(vetted.count, candidates.count)
        XCTAssertEqual(vetted.count, 2)
        XCTAssertEqual(vetted[0].span, candidates[0].span)
        XCTAssertEqual(vetted[0].rule.id, candidates[0].rule.id)
        XCTAssertEqual(vetted[0].rule.target, candidates[0].rule.target)
        XCTAssertEqual(vetted[0].rule.meaning, "本段语境：珍贵回忆")
        XCTAssertEqual(vetted[1], candidates[3])
        XCTAssertFalse(vetted.contains(where: { protectedSpan.blocks($0.span) }))
    }

    func testContextualVetterExactOfflineFallbackOnNilUnavailableOrError() async throws {
        let candidates = try [
            SparseMatch(span: XCTUnwrap(TextSpan(start: 0, stop: 2)), rule: StarterLexicon.rules[0]),
            SparseMatch(span: XCTUnwrap(TextSpan(start: 5, stop: 7)), rule: StarterLexicon.rules[1]),
        ]

        // 1. Nil vetter -> exact unmodified candidates
        let nilResult = await ContextualVettingGateway.vetWithFallback(
            paragraph: "测试段落",
            candidates: candidates,
            vetter: nil
        )
        XCTAssertEqual(nilResult, candidates)

        // 2. Unavailable vetter -> exact unmodified candidates
        let offlineVetter = MockContextualVetter(
            vetterId: "offline-slm",
            isAvailable: false,
            verdicts: [candidates[0].rule.id: .drop]
        )
        let offlineResult = await ContextualVettingGateway.vetWithFallback(
            paragraph: "测试段落",
            candidates: candidates,
            vetter: offlineVetter
        )
        XCTAssertEqual(offlineResult, candidates)

        // 3. Throwing vetter -> exact unmodified candidates (never blocks reading)
        let throwingVetter = MockContextualVetter(
            vetterId: "error-slm",
            isAvailable: true,
            shouldThrow: true
        )
        let errorResult = await ContextualVettingGateway.vetWithFallback(
            paragraph: "测试段落",
            candidates: candidates,
            vetter: throwingVetter
        )
        XCTAssertEqual(errorResult, candidates)

        // 4. Formal span-level `vetter_offline_fallback_exact`
        let rawSpans = candidates.map(\.span)
        XCTAssertEqual(
            ContextualVettingGateway.vetSpansWithFallback(slmAvailable: false, candidates: rawSpans) { _ in .drop },
            rawSpans
        )
    }

    // MARK: - 12. EyeRestReminderFsm (EyeRestFsm.lean)

    func testEyeRestNeverInterruptsMidPageAndTriggersStrictlyAtBoundary() {
        var state = EyeRestState(
            phase: .idle,
            elapsedReadSeconds: 0,
            intervalSeconds: 60,
            restDurationSeconds: 20
        )

        // Ticking below interval stays `.idle` and boundary does NOT trigger rest
        state = EyeRestReminderFsm.onReadTick(state, deltaSeconds: 30, enabled: true)
        XCTAssertEqual(state.phase, .idle)
        XCTAssertEqual(EyeRestReminderFsm.onPageBoundary(state).phase, .idle)

        // Crossing interval strictly arms `.pendingAtBoundary` — NEVER jumps to `.resting` mid-page!
        state = EyeRestReminderFsm.onReadTick(state, deltaSeconds: 35, enabled: true)
        XCTAssertEqual(state.phase, .pendingAtBoundary)
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(state))

        // Disabled reminder never arms
        let disabled = EyeRestReminderFsm.onReadTick(
            EyeRestState(phase: .idle, elapsedReadSeconds: 0, intervalSeconds: 10),
            deltaSeconds: 100,
            enabled: false
        )
        XCTAssertEqual(disabled.phase, .idle)

        // Natural page boundary triggers `.resting(remainingSeconds: 20, totalSeconds: 20)` and resets elapsed
        let resting = EyeRestReminderFsm.onPageBoundary(state)
        XCTAssertEqual(resting.phase, .resting(remainingSeconds: 20, totalSeconds: 20))
        XCTAssertEqual(resting.elapsedReadSeconds, 0)
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(resting))
    }

    func testEyeRestEncouragementStrictlyAtCountdownZero() {
        var state = EyeRestState(
            phase: .resting(remainingSeconds: 3, totalSeconds: 3),
            elapsedReadSeconds: 0,
            intervalSeconds: 1500,
            restDurationSeconds: 3
        )
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(state))

        // 3 -> 2
        state = EyeRestReminderFsm.onRestTick(state)
        XCTAssertEqual(state.phase, .resting(remainingSeconds: 2, totalSeconds: 3))
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(state))

        // 2 -> 1
        state = EyeRestReminderFsm.onRestTick(state)
        XCTAssertEqual(state.phase, .resting(remainingSeconds: 1, totalSeconds: 3))
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(state))

        // 1 -> 0 => strictly enters `.encouragement`!
        state = EyeRestReminderFsm.onRestTick(state)
        XCTAssertEqual(state.phase, .encouragement)
        XCTAssertTrue(EyeRestReminderFsm.canShowEncouragement(state))

        // Resuming cleanly returns to `.idle` and rotates tip
        let tipBefore = EyeRestReminderFsm.currentTip(for: state)
        let resumed = EyeRestReminderFsm.onResumeAfterEncouragement(state)
        XCTAssertEqual(resumed.phase, .idle)
        XCTAssertEqual(resumed.elapsedReadSeconds, 0)
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(resumed))
        XCTAssertNotEqual(EyeRestReminderFsm.currentTip(for: resumed), tipBefore)
    }

    func testEyeRestSkipIncrementsCounterAndResetsNonBlocking() {
        let resting = EyeRestState(
            phase: .resting(remainingSeconds: 14, totalSeconds: 20),
            elapsedReadSeconds: 120,
            intervalSeconds: 1500,
            restDurationSeconds: 20,
            skipsToday: 1,
            tipIndex: 0
        )
        let skipped = EyeRestReminderFsm.onSkip(resting)
        XCTAssertEqual(skipped.phase, .idle)
        XCTAssertEqual(skipped.elapsedReadSeconds, 0)
        XCTAssertEqual(skipped.skipsToday, 2)
        XCTAssertEqual(skipped.tipIndex, 1)
        XCTAssertFalse(EyeRestReminderFsm.canShowEncouragement(skipped))
    }

    // MARK: - 13. 9-State ReaderOverlayFsm Eye-Rest Transitions (ReaderOverlayFsm.lean)

    func testReaderOverlayFsmNineStateEyeRestTransitionsAndRaceSafety() {
        let restStart = EyeRestState(
            phase: .resting(remainingSeconds: 20, totalSeconds: 20),
            intervalSeconds: 1500,
            restDurationSeconds: 20
        )
        let restTicked = EyeRestReminderFsm.onRestTick(restStart)

        // Open from clean reading -> `.eyeRestInterstitial`
        let opened = ReaderOverlayFsm.reduce(.cleanReading, .openEyeRest(restStart))
        XCTAssertEqual(opened.state, .eyeRestInterstitial(restStart))
        XCTAssertEqual(opened.effect, .none)
        XCTAssertEqual(ReaderOverlayFsm.activeCount(opened.state), 1)
        XCTAssertFalse(ReaderOverlayFsm.canShowInvitationBanner(opened.state))

        // Live countdown update while active
        let updated = ReaderOverlayFsm.reduce(opened.state, .updateEyeRest(restTicked))
        XCTAssertEqual(updated.state, .eyeRestInterstitial(restTicked))
        XCTAssertEqual(updated.state.activeEyeRest?.phase, .resting(remainingSeconds: 19, totalSeconds: 20))

        // `systemBack` & `dismiss` return cleanly to `.cleanReading`
        XCTAssertEqual(
            ReaderOverlayFsm.reduce(updated.state, .systemBack),
            OverlayTransition(state: .cleanReading, effect: .none)
        )
        XCTAssertEqual(
            ReaderOverlayFsm.reduce(updated.state, .dismiss),
            OverlayTransition(state: .cleanReading, effect: .none)
        )

        // Race-safety: late `.updateEyeRest` after returning to `.cleanReading` NEVER reopens overlay
        XCTAssertEqual(
            ReaderOverlayFsm.reduce(.cleanReading, .updateEyeRest(restTicked)),
            OverlayTransition(state: .cleanReading, effect: .none)
        )

        // Opening eye rest from `.hudVisible` hides system bars
        let fromHud = ReaderOverlayFsm.reduce(.hudVisible, .openEyeRest(restStart))
        XCTAssertEqual(fromHud.state, .eyeRestInterstitial(restStart))
        XCTAssertEqual(fromHud.effect, .hideSystemBars)
    }

    // MARK: - 14. FeedSubscriptionEngine (FeedSubscriptionSafety.lean)

    func testFeedSubscriptionParsersRss2Atom1AndJsonFeed11() throws {
        // 1. RSS 2.0 XML
        let rssXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
          <channel>
            <title>MixRead 工程周刊</title>
            <link>https://blog.example.org/</link>
            <image><title>Logo Should Not Overwrite Channel Title</title></image>
            <item>
              <title><![CDATA[形式化验证与离线阅读]]></title>
              <link>https://blog.example.org/posts/formal-reading/?utm_source=rss#top</link>
              <dc:creator>Alice</dc:creator>
              <pubDate>Tue, 29 Dec 2026 12:00:00 +0000</pubDate>
              <description><![CDATA[<p>用 Lean 4 证明阅读器核心不变量。</p>]]></description>
              <content:encoded><![CDATA[<p>第一段完整正文。</p><p>第二段补充说明。</p>]]></content:encoded>
            </item>
          </channel>
        </rss>
        """
        let rss = try FeedSubscriptionEngine.parseFeed(
            text: rssXml,
            feedUrl: "https://blog.example.org/rss.xml"
        )
        XCTAssertEqual(rss.format, .rss2)
        XCTAssertEqual(rss.title, "MixRead 工程周刊")
        XCTAssertEqual(rss.siteUrl, "https://blog.example.org/")
        XCTAssertEqual(rss.items.count, 1)
        XCTAssertEqual(rss.items[0].title, "形式化验证与离线阅读")
        XCTAssertEqual(rss.items[0].url, "https://blog.example.org/posts/formal-reading")
        XCTAssertEqual(rss.items[0].author, "Alice")
        XCTAssertTrue(rss.items[0].contentText.contains("第一段完整正文"))
        XCTAssertGreaterThan(rss.items[0].publishedAtMillis, 0)

        // 2. Atom 1.0 XML
        let atomXml = """
        <?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>Swift &amp; Systems Notes</title>
          <link rel="self" href="https://notes.example.com/atom.xml"/>
          <link rel="alternate" href="https://notes.example.com/"/>
          <entry>
            <id>tag:notes.example.com,2026:entry-1</id>
            <title>Pure Foundation Parsing</title>
            <link rel="alternate" href="/articles/pure-foundation?fbclid=abc#section"/>
            <author><name>Bob</name></author>
            <published>2026-12-28T08:30:00Z</published>
            <summary>Zero third-party dependencies for RSS and Atom.</summary>
          </entry>
        </feed>
        """
        let atom = try FeedSubscriptionEngine.parseFeed(
            text: atomXml,
            feedUrl: "https://notes.example.com/atom.xml"
        )
        XCTAssertEqual(atom.format, .atom1)
        XCTAssertEqual(atom.title, "Swift & Systems Notes")
        XCTAssertEqual(atom.siteUrl, "https://notes.example.com/")
        XCTAssertEqual(atom.items.count, 1)
        XCTAssertEqual(atom.items[0].title, "Pure Foundation Parsing")
        XCTAssertEqual(atom.items[0].url, "https://notes.example.com/articles/pure-foundation")
        XCTAssertEqual(atom.items[0].author, "Bob")
        XCTAssertGreaterThan(atom.items[0].publishedAtMillis, 0)

        // 3. JSON Feed 1.1
        let jsonFeed = """
        {
          "version": "https://jsonfeed.org/version/1.1",
          "title": "JSON Feed Dispatch",
          "home_page_url": "https://dispatch.example.dev/",
          "items": [
            {
              "id": "jf-1",
              "url": "https://dispatch.example.dev/issues/42/?utm_medium=feed#frag",
              "title": "Bounded LRU Caches in Practice",
              "authors": [{ "name": "Carol" }],
              "date_published": "2026-12-29T10:15:00Z",
              "content_html": "<p>Keeping article cache capped at 15 entries.</p>"
            }
          ]
        }
        """
        let parsedJson = try FeedSubscriptionEngine.parseFeed(
            text: jsonFeed,
            feedUrl: "https://dispatch.example.dev/feed.json"
        )
        XCTAssertEqual(parsedJson.format, .jsonFeed)
        XCTAssertEqual(parsedJson.title, "JSON Feed Dispatch")
        XCTAssertEqual(parsedJson.items.count, 1)
        XCTAssertEqual(parsedJson.items[0].url, "https://dispatch.example.dev/issues/42")
        XCTAssertEqual(parsedJson.items[0].author, "Carol")
        XCTAssertTrue(parsedJson.items[0].contentText.contains("capped at 15 entries"))
        XCTAssertGreaterThan(parsedJson.items[0].publishedAtMillis, 0)
    }

    func testFeedUpstreamAlternateAutoDiscoveryRelativeAndSafeOnly() {
        let html = """
        <!DOCTYPE html>
        <html>
        <head>
          <link rel="stylesheet" href="/style.css" />
          <link rel="alternate" type="application/rss+xml" title="Evil JS" href="javascript:alert(1)" />
          <link rel="alternate" type="application/atom+xml" title="Evil File" href="file:///etc/passwd" />
          <link rel="alternate" type="application/atom+xml; charset=utf-8" title="Main Atom" href="/feeds/atom.xml" />
          <link rel="alternate" type="application/feed+json" title="JSON Feed" href="feed.json" />
          <link rel="alternate" type="application/rss+xml" title="Mirror RSS" href="https://cdn.example.org/rss.xml" />
        </head>
        <body><p>Blog homepage</p></body>
        </html>
        """

        let links = FeedSubscriptionEngine.discoverUpstreamFeeds(
            pageUrl: "https://blog.example.org/writing/index.html",
            html: html
        )
        XCTAssertEqual(links.count, 3)
        XCTAssertEqual(links[0].url, "https://blog.example.org/feeds/atom.xml")
        XCTAssertEqual(links[0].format, .atom1)
        XCTAssertEqual(links[0].title, "Main Atom")

        XCTAssertEqual(links[1].url, "https://blog.example.org/writing/feed.json")
        XCTAssertEqual(links[1].format, .jsonFeed)

        XCTAssertEqual(links[2].url, "https://cdn.example.org/rss.xml")
        XCTAssertEqual(links[2].format, .rss2)

        // Formal invariant `discover_returns_safe_feed_only`
        for link in links {
            XCTAssertTrue(FeedSubscriptionEngine.isSafeFeedUrl(link.url))
        }
    }

    func testFeedSafeUrlCanonicalizationAndWeChatBoundary() {
        // 1. Safe scheme allowlist (`safe_feed_url_requires_http`)
        XCTAssertTrue(FeedSubscriptionEngine.isSafeFeedUrl("https://example.com/feed.xml"))
        XCTAssertTrue(FeedSubscriptionEngine.isSafeFeedUrl("http://example.com/rss"))
        XCTAssertFalse(FeedSubscriptionEngine.isSafeFeedUrl("file:///etc/passwd"))
        XCTAssertFalse(FeedSubscriptionEngine.isSafeFeedUrl("javascript:alert(1)"))
        XCTAssertFalse(FeedSubscriptionEngine.isSafeFeedUrl("data:text/xml,<rss/>"))
        XCTAssertFalse(FeedSubscriptionEngine.isSafeFeedUrl("ftp://example.com/rss.xml"))
        XCTAssertFalse(FeedSubscriptionEngine.isSafeFeedUrl("https://"))
        XCTAssertFalse(FeedSubscriptionEngine.isSafeFeedUrl(""))

        XCTAssertThrowsError(
            try FeedSubscriptionEngine.parseFeed(text: "<rss/>", feedUrl: "file:///tmp/evil.xml")
        )

        // 2. Canonicalization strips tracking params, fragment, default port, trailing slash, sorts query
        let rawA = "HTTPS://Example.COM:443/posts/hello/?utm_source=x&b=2&fbclid=zzz&a=1&spm=123#comments"
        let rawB = "https://example.com/posts/hello?a=1&b=2"
        XCTAssertEqual(
            FeedSubscriptionEngine.canonicalizeItemUrl(rawA),
            FeedSubscriptionEngine.canonicalizeItemUrl(rawB)
        )
        XCTAssertEqual(FeedSubscriptionEngine.canonicalizeItemUrl(rawA), rawB)

        // 3. Honest WeChat Official Account boundary
        let wxUrl = "https://mp.weixin.qq.com/s/mixread-article-id"
        XCTAssertTrue(FeedSubscriptionEngine.isWeChatOfficialUrl(wxUrl))
        XCTAssertFalse(FeedSubscriptionEngine.isWeChatOfficialUrl("https://example.com/mp.weixin.qq.com"))

        let hint = WeChatBridgeHint.hint(for: wxUrl)
        XCTAssertNotNil(hint)
        XCTAssertFalse(hint?.alternatives.isEmpty ?? true)
        XCTAssertNil(WeChatBridgeHint.hint(for: "https://blog.example.org/atom.xml"))
    }

    func testFeedMergeItemsDeduplicatesAndPreservesIsRead() {
        let existing: [FeedArticleItem] = [
            FeedArticleItem(
                id: "https://blog.example.org/post-1",
                feedId: "f1",
                title: "Post 1",
                url: "https://blog.example.org/post-1",
                isRead: true
            ),
            FeedArticleItem(
                id: "https://blog.example.org/post-2",
                feedId: "f1",
                title: "Post 2",
                url: "https://blog.example.org/post-2",
                isRead: false
            ),
        ]

        let incoming: [FeedArticleItem] = [
            FeedArticleItem(
                id: "new-3",
                feedId: "f1",
                title: "Post 3",
                url: "https://blog.example.org/post-3/?utm_source=newsletter",
                isRead: false
            ),
            // Duplicate of existing post-1 with tracking params and `isRead: false`
            FeedArticleItem(
                id: "dup-1",
                feedId: "f1",
                title: "Post 1 Reloaded",
                url: "https://blog.example.org/post-1?fbclid=123#top",
                isRead: false
            ),
            // Duplicate within the same incoming batch
            FeedArticleItem(
                id: "dup-3",
                feedId: "f1",
                title: "Post 3 Dup",
                url: "https://blog.example.org/post-3",
                isRead: false
            ),
        ]

        let merged = FeedSubscriptionEngine.mergeFeedItems(existing: existing, incoming: incoming)
        XCTAssertEqual(merged.count, 3)
        XCTAssertEqual(merged.map(\.title), ["Post 3", "Post 1", "Post 2"])

        // Existing `isRead == true` MUST be preserved!
        let post1 = merged.first(where: { FeedSubscriptionEngine.canonicalizeItemUrl($0.url) == "https://blog.example.org/post-1" })
        XCTAssertEqual(post1?.isRead, true)

        // All canonical keys strictly unique (`dedup_merge_preserves_nodup`)
        let keys = merged.map { FeedSubscriptionEngine.itemDedupKey($0) }
        XCTAssertEqual(Set(keys).count, keys.count)
    }

    func testBoundedBodyCacheOrderEnforcesCap15After50Inserts() {
        var cache = BoundedBodyCacheOrder(maxCap: BoundedBodyCacheOrder.defaultMaxCap)
        XCTAssertEqual(cache.maxCap, 15)

        for idx in 1...50 {
            let key = "https://example.com/article-\(idx)"
            cache.put(key: key, body: "Body \(idx)")
            // Invariant 2 (`bounded_body_cache_invariant`): count <= 15 after EVERY insert
            XCTAssertLessThanOrEqual(cache.count, 15)
            XCTAssertEqual(cache.bodies.count, cache.count)
            // Invariant 3 (`bounded_body_cache_contains_latest`): latest key always present at head
            XCTAssertEqual(cache.keys.first, key)
            XCTAssertTrue(cache.contains(key: key))
        }

        XCTAssertEqual(cache.count, 15)
        XCTAssertFalse(cache.contains(key: "https://example.com/article-1"))
        XCTAssertFalse(cache.contains(key: "https://example.com/article-35"))
        XCTAssertTrue(cache.contains(key: "https://example.com/article-36"))
        XCTAssertTrue(cache.contains(key: "https://example.com/article-50"))

        // Reading article-36 promotes it to MRU head so inserting article-51 evicts article-37 instead
        XCTAssertEqual(cache.get(key: "https://example.com/article-36"), "Body 36")
        XCTAssertEqual(cache.keys.first, "https://example.com/article-36")
        cache.put(key: "https://example.com/article-51", body: "Body 51")
        XCTAssertEqual(cache.count, 15)
        XCTAssertTrue(cache.contains(key: "https://example.com/article-36"))
        XCTAssertFalse(cache.contains(key: "https://example.com/article-37"))
    }

    // MARK: - 15. AppUpdateChecker (docs/update/official.json)

    func testAppUpdateCheckerDecodesOfficialJsonSchema() throws {
        let officialJson = """
        {
          "schemaVersion": 1,
          "channel": "official",
          "tagName": "v1.0.5-v2",
          "versionName": "1.0.5-v2",
          "versionCode": 32666,
          "publishedAt": "2026-12-29T12:06:34Z",
          "minAndroidSdk": 26,
          "signingCertSha256": [
            "c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a"
          ],
          "notes": "MixRead Android 1.0.5-v2：开放公开更新清单接口；修复 HUD 返回书架；非阻塞阅读微收据。",
          "assets": [
            {
              "abi": "arm64-v8a",
              "fileName": "MixRead-Android-1.0.5-v2-arm64-v8a.apk",
              "downloadUrl": "https://github.com/lexingtonhibiki/MixRead/releases/download/v1.0.5-v2/MixRead-Android-1.0.5-v2-arm64-v8a.apk",
              "sizeBytes": 6823837,
              "sha256": "c4a1b9d16fbe2aa653fd8919a59bf0ec7c66611163b0aac9b484ce9d9a7acb2e"
            }
          ],
          "futureUnknownField": "ignored-safely"
        }
        """

        let manifest = try AppUpdateChecker.decodeManifest(from: officialJson)
        XCTAssertEqual(manifest.schemaVersion, 1)
        XCTAssertEqual(manifest.channel, "official")
        XCTAssertEqual(manifest.tagName, "v1.0.5-v2")
        XCTAssertEqual(manifest.versionName, "1.0.5-v2")
        XCTAssertEqual(manifest.versionCode, 32666)
        XCTAssertEqual(manifest.minAndroidSdk, 26)
        XCTAssertEqual(manifest.signingCertSha256.count, 1)
        XCTAssertEqual(manifest.assets.count, 1)
        XCTAssertEqual(manifest.assets[0].abi, "arm64-v8a")
        XCTAssertEqual(manifest.assets[0].sizeBytes, 6_823_837)
    }

    func testAppUpdateCheckerVersionComparisonAndDowngradeRejection() {
        let manifestNewer = UpdateManifest(
            tagName: "v1.1.4-v3",
            versionName: "1.1.4-v3",
            versionCode: 32674
        )
        let manifestDowngrade = UpdateManifest(
            tagName: "v9.9.9-fake",
            versionName: "9.9.9-fake",
            versionCode: 32666
        )

        // Monotonic `versionCode` authority
        XCTAssertTrue(AppUpdateChecker.isNewerVersion(candidate: manifestNewer, currentVersionCode: 32666))
        XCTAssertFalse(AppUpdateChecker.isNewerVersion(candidate: manifestNewer, currentVersionCode: 32674))
        // Strictly rejects downgrade even if tagName looks higher!
        XCTAssertFalse(
            AppUpdateChecker.isNewerVersion(
                candidate: manifestDowngrade,
                currentVersionCode: 32674,
                currentVersionName: "1.1.4-v3"
            )
        )
        XCTAssertFalse(AppUpdateChecker.isNewerVersion(candidateVersionCode: 32666, currentVersionCode: 32674))
        XCTAssertTrue(AppUpdateChecker.isNewerVersion(candidateVersionCode: 32675, currentVersionCode: 32674))

        // Fallback numeric tag compare when versionCode == 0
        let tagOnly = UpdateManifest(tagName: "v1.2.0", versionName: "1.2.0", versionCode: 0)
        XCTAssertTrue(
            AppUpdateChecker.isNewerVersion(
                candidate: tagOnly,
                currentVersionCode: 32674,
                currentVersionName: "1.1.4-v3"
            )
        )
    }

    func testAppUpdateCheckerFormatByteSizeReleaseNotesAndOneTapCheck() async {
        XCTAssertEqual(AppUpdateChecker.formatByteSize(0), "0 B")
        XCTAssertEqual(AppUpdateChecker.formatByteSize(512), "512 B")
        XCTAssertEqual(AppUpdateChecker.formatByteSize(2048), "2.0 KB")
        XCTAssertEqual(AppUpdateChecker.formatByteSize(6_823_837), "6.51 MB")
        XCTAssertEqual(AppUpdateChecker.formatByteSize(1_073_741_824), "1.00 GB")

        XCTAssertEqual(AppUpdateChecker.summarizeReleaseNotes("   "), "暂无更新说明。")
        let longNotes = String(repeating: "更新亮点内容", count: 100)
        let summarized = AppUpdateChecker.summarizeReleaseNotes(longNotes, maxChars: 40)
        XCTAssertLessThanOrEqual(summarized.count, 40)
        XCTAssertTrue(summarized.hasSuffix("…"))

        let bullets = AppUpdateChecker.releaseNotesBullets("- 订阅上一级；\n- 护眼小憩\n* 一键更新")
        XCTAssertEqual(bullets.count, 3)
        XCTAssertEqual(bullets[1], "护眼小憩")

        // One-tap official feed check via mock transport (zero manual URL box)
        let manifestBody = """
        {"schemaVersion":1,"channel":"official","tagName":"v1.1.4-v3","versionName":"1.1.4-v3","versionCode":32674,"notes":"v3.3 正式发布"}
        """
        let transport = SpyAiHttpTransport { request in
            XCTAssertEqual(request.url.absoluteString, AppUpdateChecker.officialManifestUrl)
            return AiHttpResponse(statusCode: 200, bodyString: manifestBody)
        }
        let available = await AppUpdateChecker.checkOfficialFeed(
            currentVersionCode: 32666,
            transport: transport
        )
        if case .updateAvailable(let manifest) = available {
            XCTAssertEqual(manifest.versionCode, 32674)
        } else {
            XCTFail("Expected .updateAvailable, got \(available)")
        }

        let upToDate = await AppUpdateChecker.checkOfficialFeed(
            currentVersionCode: 32674,
            transport: transport
        )
        if case .upToDate(let code, let manifest) = upToDate {
            XCTAssertEqual(code, 32674)
            XCTAssertEqual(manifest.versionCode, 32674)
        } else {
            XCTFail("Expected .upToDate, got \(upToDate)")
        }

        let failingTransport = SpyAiHttpTransport { _ in
            throw SimulatedNetworkOfflineError()
        }
        let failed = await AppUpdateChecker.checkOfficialFeed(
            currentVersionCode: 32674,
            transport: failingTransport
        )
        if case .failed = failed {
            // Expected non-throwing failure
        } else {
            XCTFail("Expected .failed on network error, got \(failed)")
        }
    }
}

// MARK: - Test Doubles

private actor SpyRemoteTranslationPort: TranslationPort {
    nonisolated let providerId: String = "spy-remote-llm"
    nonisolated let isLocal: Bool = false

    private(set) var lastCapturedText: String = ""

    func translate(_ request: TranslationRequest) async throws -> TranslationResult {
        lastCapturedText = request.text
        return TranslationResult(
            translatedText: "[EN] \(request.text)",
            providerId: providerId,
            piiRedacted: false
        )
    }
}

private struct SimulatedNetworkOfflineError: Error {}

private struct MockLocalTtsPlugin: LocalTtsPlugin {
    let pluginId: String
    let estimatedColdStartMs: Int
    let isReady: Bool
    let supportedLocales: [String]
    let speakSucceeds: Bool

    func speak(text: String, locale: String, rate: Float) async -> Bool {
        speakSucceeds
    }
}

private actor FallbackCallRecorder {
    private(set) var called: Bool = false
    func markCalled() { called = true }
}

private struct MockContextualVetter: ContextualReplacementVetter {
    let vetterId: String
    let isAvailable: Bool
    let verdicts: [String: CandidateVerdict]
    let shouldThrow: Bool

    init(
        vetterId: String,
        isAvailable: Bool,
        verdicts: [String: CandidateVerdict] = [:],
        shouldThrow: Bool = false
    ) {
        self.vetterId = vetterId
        self.isAvailable = isAvailable
        self.verdicts = verdicts
        self.shouldThrow = shouldThrow
    }

    func vetParagraph(
        _ paragraph: String,
        candidates: [SparseMatch]
    ) async throws -> [String: CandidateVerdict] {
        if shouldThrow {
            throw SimulatedNetworkOfflineError()
        }
        return verdicts
    }
}

private actor SpyAiHttpTransport: AiHttpTransport {
    private let handler: @Sendable (AiHttpRequest) async throws -> AiHttpResponse
    private(set) var callCount: Int = 0

    init(handler: @escaping @Sendable (AiHttpRequest) async throws -> AiHttpResponse) {
        self.handler = handler
    }

    func execute(_ request: AiHttpRequest) async throws -> AiHttpResponse {
        callCount += 1
        return try await handler(request)
    }
}
