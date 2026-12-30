import MixReadCore
import SwiftUI

/// Sort modes aligned 1:1 with Android `MixReadPackPreviewSheet`:
/// 默认 / 按分级 / 按词长 / 按字母 A–Z / 已暂缓.
public enum WordpackSortMode: String, CaseIterable, Identifiable, Sendable {
    case defaultOrder = "默认"
    case byTier = "按分级"
    case byLength = "按词长"
    case alphabetical = "按字母 A–Z"
    case dormantOnly = "已暂缓"

    public var id: String { rawValue }
}

/// Calm wordpack manager letting readers sort by tier / length / A–Z / dormant,
/// adjust the reversible `vocabFloorTier` (preserving FSRS history), and restore deferred words.
public struct WordpackManagerView: View {
    @EnvironmentObject private var store: MixReadAppStore

    @State private var sortMode: WordpackSortMode = .defaultOrder
    @State private var selectedPackId: String? = nil
    @State private var searchQuery: String = ""

    public init() {}

    private var filteredAndSortedRules: [LexiconRule] {
        let now = store.currentMillis()
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()

        var list = store.lexiconRules.filter { rule in
            if let packId = selectedPackId, rule.packId != packId {
                return false
            }
            if !query.isEmpty {
                let hit = rule.target.lowercased().contains(query)
                    || rule.source.contains(query)
                    || rule.meaning.contains(query)
                if !hit { return false }
            }
            if sortMode == .dormantOnly {
                guard let state = store.wordStates[rule.id] else { return false }
                return state.status == .dormant && state.dueMillis > now
            }
            return true
        }

        switch sortMode {
        case .defaultOrder:
            break
        case .byTier:
            list.sort { lhs, rhs in
                if lhs.tier != rhs.tier { return lhs.tier < rhs.tier }
                return lhs.target.lowercased() < rhs.target.lowercased()
            }
        case .byLength:
            list.sort { lhs, rhs in
                if lhs.target.count != rhs.target.count {
                    return lhs.target.count < rhs.target.count
                }
                return lhs.target.lowercased() < rhs.target.lowercased()
            }
        case .alphabetical:
            list.sort { $0.target.lowercased() < $1.target.lowercased() }
        case .dormantOnly:
            list.sort { lhs, rhs in
                let d1 = store.wordStates[lhs.id]?.dueMillis ?? 0
                let d2 = store.wordStates[rhs.id]?.dueMillis ?? 0
                return d1 < d2
            }
        }
        return list
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                // Sort chips: 默认 / 按分级 / 按词长 / 按字母 A–Z / 已暂缓
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(WordpackSortMode.allCases) { mode in
                            Button {
                                sortMode = mode
                            } label: {
                                Text(mode.rawValue)
                                    .font(.caption.weight(.medium))
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .background(
                                        sortMode == mode
                                            ? store.paperTheme.accentColor
                                            : store.paperTheme.accentColor.opacity(0.10)
                                    )
                                    .foregroundStyle(
                                        sortMode == mode ? Color.white : store.paperTheme.accentColor
                                    )
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                }

                // Pack selector chips
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        packChip(title: "全部词包", packId: nil)
                        ForEach(StarterLexicon.packs) { pack in
                            packChip(title: pack.title, packId: pack.id)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
                }

                // Reversible vocab floor tier bar (`floor_exclusion_reversible`)
                HStack {
                    Text("起点分级（可逆过滤）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                    Picker("起点分级", selection: $store.vocabFloorTier) {
                        ForEach(LexicalTier.allCases, id: \.self) { tier in
                            Text(tier.shortCode).tag(tier)
                        }
                    }
                    .pickerStyle(.segmented)
                    .frame(maxWidth: 230)
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 8)

                Divider()

                if filteredAndSortedRules.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: sortMode == .dormantOnly ? "moon.zzz" : "magnifyingglass")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text(sortMode == .dormantOnly ? "暂无已暂缓的词条" : "没有匹配的词条")
                            .font(.headline)
                        Text(
                            sortMode == .dormantOnly
                                ? "阅读中点选「太简单 · 暂缓复现」的词条会在此展示剩余休眠天数，随时可一键恢复。"
                                : "试试切换排序、词包筛选或降低起点分级。"
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 32)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List(filteredAndSortedRules) { rule in
                        WordpackRowView(
                            rule: rule,
                            cardState: store.wordStates[rule.id] ?? FsrsCardState(),
                            nowMillis: store.currentMillis(),
                            ipaText: store.displayIPA(for: rule),
                            isFloorFiltered: rule.tier < store.vocabFloorTier,
                            accentColor: store.paperTheme.accentColor,
                            onSpeak: {
                                store.tts.speak(
                                    text: rule.target,
                                    locale: store.preferredAccent,
                                    quietMode: false,
                                    userInitiated: true
                                )
                            },
                            onToggleDormant: {
                                let state = store.wordStates[rule.id]
                                if state?.status == .dormant {
                                    store.restoreWordActive(wordId: rule.id)
                                } else {
                                    store.deferWordAsTooEasy(wordId: rule.id)
                                }
                            }
                        )
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("词库管理")
            .searchable(text: $searchQuery, prompt: "搜索英文、中文或释义")
        }
    }

    private func packChip(title: String, packId: String?) -> some View {
        let isSelected = (selectedPackId == packId)
        return Button {
            selectedPackId = packId
        } label: {
            Text(title)
                .font(.caption2.weight(.medium))
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(isSelected ? Color.primary.opacity(0.12) : Color.clear)
                .overlay(
                    Capsule()
                        .stroke(Color.secondary.opacity(0.35), lineWidth: 1)
                )
                .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

private struct WordpackRowView: View {
    let rule: LexiconRule
    let cardState: FsrsCardState
    let nowMillis: Int64
    let ipaText: String
    let isFloorFiltered: Bool
    let accentColor: Color
    let onSpeak: () -> Void
    let onToggleDormant: () -> Void

    private var dormancyDays: Int {
        Fsrs5Scheduler.dormancyDaysRemaining(state: cardState, nowMillis: nowMillis)
    }

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(rule.target)
                        .font(.headline)
                    Text(rule.tier.shortCode)
                        .font(.caption2.weight(.medium))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(accentColor.opacity(0.12))
                        .foregroundStyle(accentColor)
                        .clipShape(Capsule())
                    if dormancyDays > 0 {
                        Text("休眠余 \(dormancyDays) 天")
                            .font(.caption2)
                            .foregroundStyle(.orange)
                    } else if isFloorFiltered {
                        Text("低于起点分级")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }

                Text("\(ipaText) · \(rule.pos) \(rule.meaning)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            Spacer()

            Button(action: onSpeak) {
                Image(systemName: "speaker.wave.2")
                    .font(.subheadline)
            }
            .buttonStyle(.borderless)
            .foregroundStyle(accentColor)

            Button(dormancyDays > 0 ? "恢复出现" : "暂缓") {
                onToggleDormant()
            }
            .font(.caption.weight(.medium))
            .buttonStyle(.bordered)
            .tint(dormancyDays > 0 ? accentColor : .secondary)
        }
        .padding(.vertical, 4)
    }
}
