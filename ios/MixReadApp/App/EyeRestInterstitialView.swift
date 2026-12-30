#if canImport(SwiftUI)
import MixReadCore
import SwiftUI

/// Calm, sage-tinted boundary-deferred eye-rest interleaf card aligned 1:1 with
/// `EyeRestFsm.lean` and Android `EyeRestOverlayCard.kt`.
///
/// Guarantees:
/// - Shown strictly at natural page boundaries (never interrupting mid-page).
/// - Encouragement content renders strictly when `EyeRestReminderFsm.canShowEncouragement` is `true`
///   (i.e. countdown reached zero).
/// - Skipping is always non-blocking and displays `skipsToday`.
public struct EyeRestInterstitialView: View {
    public let eyeRestState: EyeRestState
    public let theme: PaperTheme
    public let todayReadMinutes: Int
    public let encounteredWords: Int
    public let onStartRest: () -> Void
    public let onSkip: () -> Void
    public let onResume: () -> Void

    public init(
        eyeRestState: EyeRestState,
        theme: PaperTheme,
        todayReadMinutes: Int,
        encounteredWords: Int,
        onStartRest: @escaping () -> Void,
        onSkip: @escaping () -> Void,
        onResume: @escaping () -> Void
    ) {
        self.eyeRestState = eyeRestState
        self.theme = theme
        self.todayReadMinutes = max(0, todayReadMinutes)
        self.encounteredWords = max(0, encounteredWords)
        self.onStartRest = onStartRest
        self.onSkip = onSkip
        self.onResume = onResume
    }

    private var showEncouragement: Bool {
        EyeRestReminderFsm.canShowEncouragement(eyeRestState)
    }

    private var currentTip: EyeRestTip {
        EyeRestReminderFsm.currentTip(for: eyeRestState)
    }

    private var countdownValues: (remaining: Int, total: Int, isCountingDown: Bool) {
        switch eyeRestState.phase {
        case .resting(let remaining, let total):
            return (max(0, remaining), max(1, total), true)
        case .idle, .pendingAtBoundary:
            let total = max(1, eyeRestState.restDurationSeconds)
            return (total, total, false)
        case .encouragement:
            return (0, max(1, eyeRestState.restDurationSeconds), false)
        }
    }

    private var backdropColor: Color {
        theme.isDark
            ? Color(red: 0.027, green: 0.047, blue: 0.035).opacity(0.94)
            : Color(red: 0.929, green: 0.953, blue: 0.925).opacity(0.95)
    }

    public var body: some View {
        ZStack {
            backdropColor
                .ignoresSafeArea()

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 18) {
                    if showEncouragement {
                        encouragementContent
                    } else {
                        countdownContent
                    }
                }
                .padding(.horizontal, 24)
                .padding(.vertical, 26)
                .frame(maxWidth: 420)
                .background(theme.cardColor)
                .overlay(
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .stroke(theme.borderColor, lineWidth: 1)
                )
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                .padding(.horizontal, 22)
                .padding(.vertical, 28)
            }
        }
    }

    // MARK: - Countdown / Pending Phase

    private var countdownContent: some View {
        let state = countdownValues
        let progress = Double(state.remaining) / Double(state.total)

        return VStack(spacing: 16) {
            Label("护眼小憩间页", systemImage: "eye")
                .font(.caption.weight(.medium))
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(theme.accentColor.opacity(0.14))
                .foregroundStyle(theme.accentColor)
                .clipShape(Capsule())

            VStack(spacing: 8) {
                Text(currentTip.title)
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(theme.textColor)
                    .multilineTextAlignment(.center)

                Text(currentTip.guidance)
                    .font(.subheadline)
                    .foregroundStyle(theme.textColor.opacity(0.75))
                    .multilineTextAlignment(.center)
            }

            // Calm circular countdown ring
            ZStack {
                Circle()
                    .fill(theme.accentColor.opacity(state.isCountingDown ? 0.12 : 0.06))
                    .frame(width: 152, height: 152)

                Circle()
                    .stroke(theme.textColor.opacity(0.14), lineWidth: 6)
                    .frame(width: 132, height: 132)

                Circle()
                    .trim(from: 0.0, to: CGFloat(min(1.0, max(0.0, progress))))
                    .stroke(
                        theme.accentColor,
                        style: StrokeStyle(lineWidth: 6, lineCap: .round)
                    )
                    .rotationEffect(.degrees(-90))
                    .frame(width: 132, height: 132)
                    .animation(.easeInOut(duration: 0.35), value: progress)

                VStack(spacing: 2) {
                    Text("\(state.remaining)s")
                        .font(.title.weight(.semibold).monospacedDigit())
                        .foregroundStyle(theme.textColor)
                    Text(state.isCountingDown ? "柔和呼吸" : "翻页间歇")
                        .font(.caption2)
                        .foregroundStyle(theme.textColor.opacity(0.62))
                }
            }
            .padding(.vertical, 4)

            if state.isCountingDown {
                Text("远眺放松中…")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(theme.accentColor)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 13)
                    .background(theme.accentColor.opacity(0.12))
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            } else {
                Button(action: onStartRest) {
                    Text("开始 \(state.total) 秒小憩")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 13)
                        .background(theme.accentColor)
                        .foregroundStyle(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)
            }

            Button(action: onSkip) {
                Text("跳过这一次（今日已跳过 \(eyeRestState.skipsToday) 次）")
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(theme.textColor.opacity(0.68))
                    .padding(.vertical, 6)
            }
            .buttonStyle(.plain)
        }
    }

    // MARK: - Post-Countdown Encouragement Phase (Strictly when countdown reaches 0)

    private var encouragementContent: some View {
        VStack(spacing: 16) {
            Label("小憩完成", systemImage: "sparkles")
                .font(.caption.weight(.medium))
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(theme.accentColor.opacity(0.14))
                .foregroundStyle(theme.accentColor)
                .clipShape(Capsule())

            VStack(spacing: 6) {
                Text("双眼已稍作舒缓")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(theme.textColor)
                Text("稳稳当当读好每一页，视野更清透。")
                    .font(.footnote)
                    .foregroundStyle(theme.textColor.opacity(0.72))
            }

            VStack(alignment: .leading, spacing: 10) {
                statRow(prefix: "本次累计静读", value: "\(max(1, todayReadMinutes))", suffix: "分钟")
                Divider()
                statRow(prefix: "本次邂逅生词", value: "\(encounteredWords)", suffix: "词")
                Divider()
                statRow(prefix: "今日跳过小憩", value: "\(eyeRestState.skipsToday)", suffix: "次")
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.canvasColor)
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(theme.borderColor.opacity(0.7), lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

            Button(action: onResume) {
                Text("继续阅读")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 13)
                    .background(theme.accentColor)
                    .foregroundStyle(.white)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            .buttonStyle(.plain)
        }
    }

    private func statRow(prefix: String, value: String, suffix: String) -> some View {
        HStack(spacing: 6) {
            Circle()
                .fill(theme.accentColor.opacity(0.75))
                .frame(width: 6, height: 6)
            Text(prefix)
                .font(.subheadline)
                .foregroundStyle(theme.textColor.opacity(0.82))
            Text(value)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(theme.accentColor)
            Text(suffix)
                .font(.subheadline)
                .foregroundStyle(theme.textColor.opacity(0.82))
        }
    }
}
#endif
