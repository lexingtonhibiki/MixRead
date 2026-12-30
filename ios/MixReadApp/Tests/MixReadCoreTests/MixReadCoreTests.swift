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
}

// MARK: - Test Double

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
