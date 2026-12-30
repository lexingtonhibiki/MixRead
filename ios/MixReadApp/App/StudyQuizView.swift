import MixReadCore
import SwiftUI

/// Calm voluntary study quiz enforcing all MixRead v3 invariants:
/// 1. 原地揭晓 (In-place reveal with zero jarring modal interrupts)
/// 2. `+1` 组末补练 (Capped `+1` end-of-round reinforcement; never upgrades mastery on re-check)
/// 3. 按需展开原句 (On-demand masked context sentence expansion)
/// 4. 独立发音开关 (Independent auto-pronunciation switch + strict `en-US` / `en-GB` isolation)
/// 5. 零惩罚跳过 (`skip_zero_penalty`) & 有限休眠「太简单 · 暂缓复现」(`30...365` days)
public struct StudyQuizView: View {
    @EnvironmentObject private var store: MixReadAppStore

    @State private var session: StudyQuizSession = StudyQuizSession(cards: [])
    @State private var revealedOutcome: QuizSubmissionOutcome?
    @State private var showContextSentence: Bool = false
    @State private var bannerNote: String?

    public init() {}

    public var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                // Independent pronunciation toggle bar (isolated from Reader night-quiet mode)
                HStack(spacing: 12) {
                    Toggle(isOn: $store.quizAutoSpeak) {
                        Label("独立自动发音", systemImage: store.quizAutoSpeak ? "speaker.wave.2.fill" : "speaker.slash")
                            .font(.caption.weight(.medium))
                    }
                    .toggleStyle(.switch)

                    Spacer()

                    Text(store.preferredAccent)
                        .font(.caption2.monospaced())
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(store.paperTheme.accentColor.opacity(0.12))
                        .foregroundStyle(store.paperTheme.accentColor)
                        .clipShape(Capsule())
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)

                if let card = session.currentCard {
                    quizCardBody(card: card)
                } else if session.initialSize > 0 {
                    completionSummaryCard
                } else {
                    emptyQuizState
                }

                Spacer()
            }
            .background(store.paperTheme.canvasColor.ignoresSafeArea())
            .navigationTitle("轻测复盘")
            .onAppear {
                if session.initialSize == 0 {
                    startNewRound()
                }
            }
        }
    }

    // MARK: - Active Quiz Card

    @ViewBuilder
    private func quizCardBody(card: QuizCard) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            // Progress & reinforcement badge
            HStack {
                Text("第 \(min(session.currentIndex + 1, session.queue.count)) / \(session.queue.count) 题")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)

                if card.isReinforcement {
                    Text("+1 组末轻复核 · 不覆盖首答")
                        .font(.caption2.weight(.medium))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.orange.opacity(0.15))
                        .foregroundStyle(.orange)
                        .clipShape(Capsule())
                }

                Spacer()

                Text(card.tier.shortCode)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(store.paperTheme.accentColor)
            }

            // Word headline + manual pronunciation button
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(card.target)
                        .font(.largeTitle.weight(.semibold))
                        .foregroundStyle(store.paperTheme.textColor)
                    if let rule = store.rule(for: card.wordId) {
                        Text(store.displayIPA(for: rule))
                            .font(.subheadline)
                            .foregroundStyle(store.paperTheme.textColor.opacity(0.65))
                    } else {
                        Text(card.ipaUs)
                            .font(.subheadline)
                            .foregroundStyle(store.paperTheme.textColor.opacity(0.65))
                    }
                }
                Spacer()
                Button {
                    store.tts.speak(
                        text: card.target,
                        locale: store.preferredAccent,
                        quietMode: false,
                        userInitiated: true
                    )
                } label: {
                    Image(systemName: "speaker.wave.2.circle.fill")
                        .font(.system(size: 34))
                        .foregroundStyle(store.paperTheme.accentColor)
                }
                .accessibilityLabel("朗读 \(card.target)")
            }

            // On-demand context sentence expansion (按需展开原句)
            if !card.maskedSnippet.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Button {
                        withAnimation(.easeInOut(duration: 0.18)) {
                            showContextSentence.toggle()
                        }
                    } label: {
                        Label(
                            showContextSentence ? "收起原句语境" : "按需展开原句",
                            systemImage: showContextSentence ? "chevron.up" : "text.quote"
                        )
                        .font(.caption.weight(.medium))
                        .foregroundStyle(store.paperTheme.accentColor)
                    }
                    .buttonStyle(.plain)

                    if showContextSentence || revealedOutcome != nil {
                        Text(revealedOutcome == nil ? card.maskedSnippet : card.novelSnippet)
                            .font(.footnote)
                            .foregroundStyle(store.paperTheme.textColor.opacity(0.82))
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(store.paperTheme.canvasColor)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }
            }

            // 4 choices with in-place reveal (原地揭晓)
            VStack(spacing: 10) {
                ForEach(card.options) { option in
                    optionRow(option: option, card: card)
                }
            }

            // In-place reveal feedback panel
            if let outcome = revealedOutcome {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Image(systemName: outcome.isCorrect ? "checkmark.circle.fill" : "info.circle.fill")
                            .foregroundStyle(outcome.isCorrect ? store.paperTheme.accentColor : .orange)
                        Text(revealHeadline(for: outcome, card: card))
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(store.paperTheme.textColor)
                    }

                    Button {
                        advanceToNextCard()
                    } label: {
                        Text("下一题")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(store.paperTheme.accentColor)
                            .foregroundStyle(.white)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
                .padding(.top, 4)
            } else {
                // Zero-penalty skip & finite dormancy easy-defer actions
                HStack {
                    Button("先跳过（零惩罚）") {
                        _ = session.skipCurrent()
                        showContextSentence = false
                        bannerNote = nil
                        speakCurrentIfAutoEnabled()
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)

                    Spacer()

                    Button("太简单 · 暂缓复现") {
                        let now = store.currentMillis()
                        if let dormant = session.deferCurrentAsTooEasy(nowMillis: now) {
                            store.syncWordStates(session.wordStates)
                            let days = Fsrs5Scheduler.dormancyDaysRemaining(state: dormant, nowMillis: now)
                            bannerNote = "已暂缓 \(days) 天，遗忘前再轻检"
                        }
                        showContextSentence = false
                        speakCurrentIfAutoEnabled()
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(store.paperTheme.accentColor)
                }
                .padding(.top, 4)
            }

            if let bannerNote {
                Text(bannerNote)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(18)
        .background(store.paperTheme.cardColor)
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .padding(.horizontal, 16)
    }

    private func optionRow(option: QuizOption, card: QuizCard) -> some View {
        let isRevealed = revealedOutcome != nil
        let isSelected = revealedOutcome?.selectedOptionId == option.id

        let bgColor: Color
        let borderColor: Color
        if !isRevealed {
            bgColor = store.paperTheme.canvasColor
            borderColor = store.paperTheme.borderColor.opacity(0.55)
        } else if option.isCorrect {
            bgColor = store.paperTheme.accentColor.opacity(0.16)
            borderColor = store.paperTheme.accentColor
        } else if isSelected {
            bgColor = Color.orange.opacity(0.16)
            borderColor = Color.orange
        } else {
            bgColor = store.paperTheme.canvasColor.opacity(0.5)
            borderColor = store.paperTheme.borderColor.opacity(0.25)
        }

        return Button {
            guard revealedOutcome == nil else { return }
            let outcome = session.submitChoice(optionId: option.id, nowMillis: store.currentMillis())
            revealedOutcome = outcome
            store.syncWordStates(session.wordStates)
        } label: {
            HStack {
                Text(option.label)
                    .font(.subheadline)
                    .foregroundStyle(store.paperTheme.textColor)
                    .multilineTextAlignment(.leading)
                Spacer()
                if isRevealed && option.isCorrect {
                    Image(systemName: "checkmark")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(store.paperTheme.accentColor)
                } else if isRevealed && isSelected && !option.isCorrect {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.orange)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .background(bgColor)
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .stroke(borderColor, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(.plain)
        .disabled(isRevealed)
    }

    private func revealHeadline(for outcome: QuizSubmissionOutcome, card: QuizCard) -> String {
        if outcome.wasReinforcement {
            return outcome.isCorrect
                ? "复核已想起 · 首答记录保持不变（不洗白）"
                : "正确释义：\(card.correctMeaning)（组末复核已封顶 +1）"
        }
        if outcome.isCorrect {
            let days = max(1, outcome.updatedCardState.scheduledIntervalDays)
            return "回答正确 · FSRS-5 安排约 \(days) 天后再轻检"
        }
        return outcome.enqueuedReinforcement
            ? "正确释义：\(card.correctMeaning) · 已加入组末 +1 轻复核"
            : "正确释义：\(card.correctMeaning)"
    }

    // MARK: - Summary & Empty States

    private var completionSummaryCard: some View {
        VStack(spacing: 12) {
            Image(systemName: "checkmark.seal")
                .font(.largeTitle)
                .foregroundStyle(store.paperTheme.accentColor)
            Text("本组轻测已完成")
                .font(.headline)
            Text("首答命中 \(session.firstAttemptHits) 词 · 组末 +1 轻复核 \(session.reinforcedCount) 词 · 零惩罚跳过 \(session.skippedCount) 词")
                .font(.caption)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button("再来一组") {
                startNewRound()
            }
            .buttonStyle(.borderedProminent)
            .tint(store.paperTheme.accentColor)
        }
        .padding(24)
        .frame(maxWidth: .infinity)
        .background(store.paperTheme.cardColor)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .padding(.horizontal, 16)
    }

    private var emptyQuizState: some View {
        VStack(spacing: 10) {
            Text("当前暂无待测词条")
                .font(.headline)
            Text("可在词库页恢复已暂缓词条，或开始阅读积累新邂逅词。")
                .font(.caption)
                .foregroundStyle(.secondary)
            Button("刷新题组") {
                startNewRound()
            }
            .buttonStyle(.bordered)
        }
        .padding(24)
    }

    // MARK: - Round Control

    private func startNewRound() {
        session = StudyQuizSession.buildDeck(
            from: store.lexiconRules,
            wordStates: store.wordStates,
            deckSize: 8
        )
        revealedOutcome = nil
        showContextSentence = false
        bannerNote = nil
        speakCurrentIfAutoEnabled()
    }

    private func advanceToNextCard() {
        _ = session.advanceAfterReveal()
        revealedOutcome = nil
        showContextSentence = false
        bannerNote = nil
        speakCurrentIfAutoEnabled()
    }

    private func speakCurrentIfAutoEnabled() {
        guard store.quizAutoSpeak, let card = session.currentCard else { return }
        store.tts.speak(
            text: card.target,
            locale: store.preferredAccent,
            quietMode: false,
            userInitiated: false
        )
    }
}
