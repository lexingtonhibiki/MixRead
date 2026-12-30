#if canImport(SwiftUI)
import MixReadCore
import SwiftUI

private enum VocabTestPhase {
    case intro
    case testing
    case result
}

/// Built-in Yes/No + Pseudoword Guess-Correction vocabulary size assessment view.
///
/// Mirrors Android `VocabSizeTestScreen.kt`:
/// - Intro: explains the guess-corrected method and offers Quick (36) / Standard (75) modes.
/// - Testing: distraction-free editorial card showing ONLY the English headword (no IPA,
///   no tier badge, no speaker, no Chinese meaning) to prevent real-vs-pseudoword leakage.
/// - Result: reliability guard (`fa >= 0.40`), estimated vocabulary size + CEFR badge,
///   6-band G1–G6 mastery chart, one-tap reading window application, and unknown words review.
public struct VocabSizeTestView: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    @State private var phase: VocabTestPhase = .intro
    @State private var selectedMode: VocabTestMode = .quick
    @State private var session: [VocabAssessmentItem] = []
    @State private var currentIndex: Int = 0
    @State private var answers: [String: Bool] = [:]
    @State private var assessmentResult: VocabAssessmentResult?
    @State private var unknownWordsExpanded: Bool = false
    @State private var appliedRecommendation: Bool = false

    public init() {}

    public var body: some View {
        NavigationStack {
            Group {
                switch phase {
                case .intro:
                    introView
                case .testing:
                    testingView
                case .result:
                    if let result = assessmentResult {
                        resultView(result: result)
                    } else {
                        introView
                    }
                }
            }
            .background(store.paperTheme.canvasColor.ignoresSafeArea())
            .navigationTitle("词汇量测算")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }

    // MARK: - Intro Phase

    private var introView: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 8) {
                    Label("Yes/No + 伪词猜词校正", systemImage: "chart.bar.doc.horizontal")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(store.paperTheme.accentColor)

                    Text("题目按 G1–G6 词频梯度抽样，并混入与英语拼读高度相似的「伪词」用于校准猜词偏差。仅对你确信认识的词点击「认识」，测算结果更贴近真实阅读词汇量。")
                        .font(.footnote)
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.80))

                    if store.lastVocabEstimate > 0 {
                        HStack(spacing: 8) {
                            Text("上次估算：约 \(store.lastVocabEstimate) 词")
                                .font(.caption.weight(.semibold))
                            if !store.lastVocabCefr.isEmpty {
                                Text("CEFR \(store.lastVocabCefr)")
                                    .font(.caption2.weight(.semibold))
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 2)
                                    .background(store.paperTheme.accentColor.opacity(0.14))
                                    .foregroundStyle(store.paperTheme.accentColor)
                                    .clipShape(Capsule())
                            }
                        }
                        .padding(.top, 4)
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(store.paperTheme.cardColor)
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                ForEach(VocabTestMode.allCases) { mode in
                    Button {
                        startSession(mode: mode)
                    } label: {
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack(spacing: 8) {
                                    Text(mode.label)
                                        .font(.headline)
                                        .foregroundStyle(store.paperTheme.textColor)
                                    Text(mode.estimatedMinutesText)
                                        .font(.caption2.weight(.medium))
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 3)
                                        .background(store.paperTheme.accentColor.opacity(0.12))
                                        .foregroundStyle(store.paperTheme.accentColor)
                                        .clipShape(Capsule())
                                }
                                Text("共 \(mode.totalCount) 题（每级 \(mode.realPerTier) 真词 + \(mode.fakeCount) 伪词校准）")
                                    .font(.caption)
                                    .foregroundStyle(store.paperTheme.textColor.opacity(0.68))
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(store.paperTheme.accentColor)
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(store.paperTheme.cardColor)
                        .overlay(
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(16)
        }
    }

    // MARK: - Distraction-Free Testing Phase

    private var testingView: some View {
        let total = max(1, session.count)
        let currentItem = currentIndex < session.count ? session[currentIndex] : nil

        return VStack(spacing: 20) {
            VStack(spacing: 8) {
                HStack {
                    Text("\(selectedMode.label) · 第 \(min(currentIndex + 1, total)) / \(total) 题")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.70))
                    Spacer()
                    if currentIndex > 0 {
                        Button {
                            undoPrevious()
                        } label: {
                            Label("撤回上一题", systemImage: "arrow.uturn.backward")
                                .font(.caption.weight(.medium))
                        }
                        .foregroundStyle(store.paperTheme.accentColor)
                    }
                }

                ProgressView(value: Double(currentIndex), total: Double(total))
                    .tint(store.paperTheme.accentColor)
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)

            Spacer()

            // Strictly show ONLY the English word to prevent real-vs-pseudoword leakage.
            VStack(spacing: 12) {
                Text("你认识这个英文单词吗？")
                    .font(.caption)
                    .foregroundStyle(store.paperTheme.textColor.opacity(0.55))

                Text(currentItem?.word ?? "")
                    .font(.system(size: 36, weight: .semibold, design: .serif))
                    .foregroundStyle(store.paperTheme.textColor)
                    .multilineTextAlignment(.center)
                    .padding(.vertical, 12)
            }
            .frame(maxWidth: .infinity, minHeight: 200)
            .padding(24)
            .background(store.paperTheme.cardColor)
            .overlay(
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .stroke(store.paperTheme.borderColor.opacity(0.7), lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .padding(.horizontal, 20)

            Spacer()

            HStack(spacing: 14) {
                Button {
                    recordAnswer(known: false)
                } label: {
                    Text("不认识")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                        .background(store.paperTheme.cardColor)
                        .foregroundStyle(store.paperTheme.textColor)
                        .overlay(
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .stroke(store.paperTheme.borderColor, lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)

                Button {
                    recordAnswer(known: true)
                } label: {
                    Text("认识")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                        .background(store.paperTheme.accentColor)
                        .foregroundStyle(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 24)
        }
    }

    // MARK: - Result Phase

    private func resultView(result: VocabAssessmentResult) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                // Reliability notice
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: result.isReliable ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                        .foregroundStyle(result.isReliable ? store.paperTheme.accentColor : .orange)
                    Text(result.reliabilityNote)
                        .font(.caption)
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.85))
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background((result.isReliable ? store.paperTheme.accentColor : Color.orange).opacity(0.10))
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                // Hero estimate + CEFR card
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .firstTextBaseline) {
                        Text("\(result.estimatedVocabSize)")
                            .font(.system(size: 40, weight: .bold, design: .rounded))
                            .foregroundStyle(store.paperTheme.textColor)
                        Text("± \(result.marginOfError) 词")
                            .font(.subheadline)
                            .foregroundStyle(store.paperTheme.textColor.opacity(0.65))
                        Spacer()
                        Text("\(result.cefrGrade.code) · \(result.cefrGrade.zhLabel)")
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(store.paperTheme.accentColor.opacity(0.16))
                            .foregroundStyle(store.paperTheme.accentColor)
                            .clipShape(Capsule())
                    }
                    Text(result.cefrGrade.summary)
                        .font(.footnote)
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.78))
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(store.paperTheme.cardColor)
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                // 6-band G1-G6 mastery breakdown
                VStack(alignment: .leading, spacing: 10) {
                    Text("G1–G6 校正掌握度")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(store.paperTheme.textColor)

                    ForEach(result.tierStats) { stat in
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(stat.tierLabel)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(store.paperTheme.textColor)
                                Spacer()
                                Text("\(Int((stat.correctedRate * 100.0).rounded()))% (\(stat.knownCount)/\(stat.totalCount))")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(store.paperTheme.textColor.opacity(0.68))
                            }
                            ProgressView(value: stat.correctedRate)
                                .tint(
                                    stat.correctedRate >= VocabSizeAssessmentEngine.frontierThreshold
                                        ? store.paperTheme.accentColor
                                        : store.paperTheme.textColor.opacity(0.35)
                                )
                        }
                    }
                }
                .padding(16)
                .background(store.paperTheme.cardColor)
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                // One-tap reading window application
                Button {
                    store.applyVocabAssessment(result)
                    appliedRecommendation = true
                } label: {
                    HStack {
                        Image(systemName: appliedRecommendation ? "checkmark.circle.fill" : "slider.horizontal.3")
                        Text(
                            appliedRecommendation
                                ? "已应用阅读区间 G\(result.recommendedFloorTier)–G\(result.recommendedCeilingTier)"
                                : "一键应用推荐区间 G\(result.recommendedFloorTier)–G\(result.recommendedCeilingTier)"
                        )
                        .fontWeight(.semibold)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                    .background(store.paperTheme.accentColor)
                    .foregroundStyle(.white)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)

                // Collapsible unknown real words list
                if !result.unknownRealWords.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Button {
                            withAnimation(.easeInOut(duration: 0.2)) {
                                unknownWordsExpanded.toggle()
                            }
                        } label: {
                            HStack {
                                Text("本次未认识的真词（\(result.unknownRealWords.count)）")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(store.paperTheme.textColor)
                                Spacer()
                                Image(systemName: unknownWordsExpanded ? "chevron.up" : "chevron.down")
                                    .font(.caption)
                                    .foregroundStyle(store.paperTheme.accentColor)
                            }
                        }
                        .buttonStyle(.plain)

                        let visibleItems = unknownWordsExpanded
                            ? result.unknownRealWords
                            : Array(result.unknownRealWords.prefix(5))

                        ForEach(visibleItems) { item in
                            HStack(alignment: .center, spacing: 10) {
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        Text(item.word)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(store.paperTheme.textColor)
                                        Text("G\(item.tier)")
                                            .font(.caption2)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 1)
                                            .background(store.paperTheme.accentColor.opacity(0.12))
                                            .foregroundStyle(store.paperTheme.accentColor)
                                            .clipShape(Capsule())
                                    }
                                    Text("\(item.reading) · \(item.pos) \(item.meaning)")
                                        .font(.caption)
                                        .foregroundStyle(store.paperTheme.textColor.opacity(0.68))
                                }
                                Spacer()
                                Button {
                                    store.tts.speak(
                                        text: item.word,
                                        locale: store.preferredAccent,
                                        quietMode: false,
                                        userInitiated: true
                                    )
                                } label: {
                                    Image(systemName: "speaker.wave.2")
                                        .foregroundStyle(store.paperTheme.accentColor)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.vertical, 4)
                        }
                    }
                    .padding(16)
                    .background(store.paperTheme.cardColor)
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                }

                Button("重新测算") {
                    resetToIntro()
                }
                .font(.subheadline.weight(.medium))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .foregroundStyle(store.paperTheme.accentColor)
            }
            .padding(16)
        }
    }

    // MARK: - Session Actions

    private func startSession(mode: VocabTestMode) {
        selectedMode = mode
        session = VocabSizeAssessmentEngine.buildSession(mode: mode)
        currentIndex = 0
        answers = [:]
        assessmentResult = nil
        unknownWordsExpanded = false
        appliedRecommendation = false
        phase = .testing
    }

    private func resetToIntro() {
        session = []
        currentIndex = 0
        answers = [:]
        assessmentResult = nil
        unknownWordsExpanded = false
        appliedRecommendation = false
        phase = .intro
    }

    private func recordAnswer(known: Bool) {
        guard phase == .testing, currentIndex < session.count else { return }
        let item = session[currentIndex]
        answers[item.id] = known
        if currentIndex + 1 >= session.count {
            let evaluated = VocabSizeAssessmentEngine.evaluate(
                mode: selectedMode,
                items: session,
                answers: answers
            )
            assessmentResult = evaluated
            unknownWordsExpanded = evaluated.unknownRealWords.count <= 5
            phase = .result
        } else {
            currentIndex += 1
        }
    }

    private func undoPrevious() {
        guard phase == .testing, currentIndex > 0 else { return }
        let prevIndex = currentIndex - 1
        let prevItem = session[prevIndex]
        answers.removeValue(forKey: prevItem.id)
        currentIndex = prevIndex
    }
}
#endif
