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

        let allStates: [ReaderOverlayState] = [
            .cleanReading,
            .hudVisible,
            .wordLookup(payload: payload, aiState: .idle),
            .lightReview,
            .readingReceipt(receipt),
            .styleSheet,
            .tocSheet,
            .mixReadSheet,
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
