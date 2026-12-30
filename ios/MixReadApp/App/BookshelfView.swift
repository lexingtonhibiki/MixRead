import MixReadCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// Clean bookshelf grid with a one-tap「粘贴网址」dialog for WeChat Official Account
/// (`mp.weixin.qq.com`) and generic web articles.
public struct BookshelfView: View {
    @EnvironmentObject private var store: MixReadAppStore
    @State private var activeBookId: String?
    @State private var showPasteURLSheet = false
    @State private var showVocabTestSheet = false
    @State private var showUpdateSheet = false

    private let columns = [
        GridItem(.adaptive(minimum: 156, maximum: 220), spacing: 14),
    ]

    public init() {}

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if let latestReceipt = store.archivedReceipts.first {
                        ArchivedReceiptBanner(receipt: latestReceipt) {
                            store.dismissReceipt(id: latestReceipt.id)
                        }
                    }

                    // Quick vocab level entry pill
                    Button {
                        showVocabTestSheet = true
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "chart.bar.doc.horizontal")
                                .foregroundStyle(store.paperTheme.accentColor)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(
                                    store.lastVocabEstimate > 0
                                        ? "当前估算词汇量：约 \(store.lastVocabEstimate) 词（CEFR \(store.lastVocabCefr)）"
                                        : "1 分钟测算阅读词汇量（Yes/No + 伪词校正）"
                                )
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(store.paperTheme.textColor)
                                Text("自动推荐 G1–G6 沉浸难度区间 · 纯离线题库")
                                    .font(.caption2)
                                    .foregroundStyle(store.paperTheme.textColor.opacity(0.62))
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption2)
                                .foregroundStyle(store.paperTheme.accentColor)
                        }
                        .padding(12)
                        .background(store.paperTheme.cardColor)
                        .overlay(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .stroke(store.paperTheme.borderColor.opacity(0.65), lineWidth: 1)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)

                    LazyVGrid(columns: columns, spacing: 16) {
                        ForEach(store.books) { book in
                            BookGridCard(book: book, theme: store.paperTheme) {
                                activeBookId = book.id
                            }
                        }
                    }
                }
                .padding(16)
            }
            .background(store.paperTheme.canvasColor.ignoresSafeArea())
            .navigationTitle("MixRead 书架")
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button {
                        showUpdateSheet = true
                    } label: {
                        Label("检查更新", systemImage: "arrow.down.circle")
                    }
                    .accessibilityLabel("一键检查官方更新与公告")
                }
                ToolbarItemGroup(placement: .navigationBarTrailing) {
                    Button {
                        showVocabTestSheet = true
                    } label: {
                        Label("词汇量测试", systemImage: "chart.bar.doc.horizontal")
                    }
                    .accessibilityLabel("测算英语词汇量")

                    Button {
                        showPasteURLSheet = true
                    } label: {
                        Label("粘贴网址", systemImage: "link.badge.plus")
                    }
                    .accessibilityLabel("粘贴网址导入公众号或网页文章")
                }
            }
            .sheet(isPresented: $showVocabTestSheet) {
                VocabSizeTestView()
                    .environmentObject(store)
            }
            .sheet(isPresented: $showUpdateSheet) {
                OfficialUpdateCheckSheet()
                    .environmentObject(store)
            }
            .sheet(isPresented: $showPasteURLSheet) {
                PasteURLDialogSheet { importedBook in
                    showPasteURLSheet = false
                    activeBookId = importedBook.id
                }
                .environmentObject(store)
            }
            .fullScreenCover(
                isPresented: Binding(
                    get: { activeBookId != nil },
                    set: { isPresented in
                        if !isPresented { activeBookId = nil }
                    }
                )
            ) {
                if let bookId = activeBookId {
                    ReaderView(bookId: bookId) {
                        activeBookId = nil
                    }
                    .environmentObject(store)
                }
            }
        }
    }
}

// MARK: - Book Cover Grid Card

private struct BookGridCard: View {
    let book: StarterBookItem
    let theme: PaperTheme
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(book.originName)
                        .font(.caption2.weight(.medium))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(theme.accentColor.opacity(0.14))
                        .foregroundStyle(theme.accentColor)
                        .clipShape(Capsule())
                    Spacer()
                    if book.isWeChatOfficial {
                        Image(systemName: "doc.richtext")
                            .font(.caption)
                            .foregroundStyle(theme.accentColor)
                    }
                }

                Text(book.title)
                    .font(.headline)
                    .foregroundStyle(theme.textColor)
                    .lineLimit(3)
                    .multilineTextAlignment(.leading)

                Text(book.author)
                    .font(.caption)
                    .foregroundStyle(theme.textColor.opacity(0.68))
                    .lineLimit(1)

                Spacer(minLength: 8)

                VStack(alignment: .leading, spacing: 4) {
                    ProgressView(value: book.progressFraction)
                        .tint(theme.accentColor)
                    Text("已读 \(Int((book.progressFraction * 100).rounded()))% · \(book.content.count) 字")
                        .font(.caption2)
                        .foregroundStyle(theme.textColor.opacity(0.60))
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, minHeight: 184, alignment: .topLeading)
            .background(theme.cardColor)
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(theme.borderColor.opacity(0.6), lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Archived Non-Blocking Receipt Banner

private struct ArchivedReceiptBanner: View {
    let receipt: ReadingReceipt
    let onDismiss: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Label(receipt.headline, systemImage: receipt.isNightQuiet ? "moon.stars" : "doc.plaintext")
                    .font(.subheadline.weight(.semibold))
                Spacer()
                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.caption)
                }
                .buttonStyle(.plain)
            }
            Text("《\(receipt.bookTitle)》 · 有效阅读约 \(receipt.effectiveMinutes) 分钟 · \(receipt.hanziCount) 字")
                .font(.caption)
                .foregroundStyle(.secondary)
            if !receipt.encounteredTargets.isEmpty {
                Text("本次邂逅：\(receipt.encounteredTargets.joined(separator: " · "))")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
        }
        .padding(12)
        .background(.ultraThinMaterial)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

// MARK: - Paste URL Dialog for WeChat Official Account / Web Articles

private struct PasteURLDialogSheet: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    @State private var urlInput: String = ""
    @State private var isLoading: Bool = false
    @State private var errorMessage: String?

    let onImported: (StarterBookItem) -> Void

    private var isWeChatDetected: Bool {
        UrlArticleExtractor.isWeChatOfficialURL(urlInput)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("https://mp.weixin.qq.com/s/...", text: $urlInput)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled(true)

                    #if canImport(UIKit)
                    Button {
                        if let pasted = UIPasteboard.general.string {
                            urlInput = pasted.trimmingCharacters(in: .whitespacesAndNewlines)
                            errorMessage = nil
                        }
                    } label: {
                        Label("从剪贴板粘贴链接", systemImage: "doc.on.clipboard")
                    }
                    #endif
                } header: {
                    Text("粘贴文章或微信公众号链接")
                } footer: {
                    if isWeChatDetected {
                        Label("已识别微信公众号链接：将解析 #activity-name / #js_name / #js_content 并剔除推广页脚。", systemImage: "checkmark.seal")
                            .foregroundStyle(store.paperTheme.accentColor)
                    } else {
                        Text("支持微信公众号文章及通用网页正文提取，纯本地解析、不经第三方中转服务器。")
                    }
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Button {
                        Task { await fetchAndImport() }
                    } label: {
                        HStack {
                            Spacer()
                            if isLoading {
                                ProgressView()
                                    .padding(.trailing, 6)
                                Text("正在提取正文…")
                            } else {
                                Text(isWeChatDetected ? "按微信公众号直读" : "提取网页正文直读")
                                    .fontWeight(.semibold)
                            }
                            Spacer()
                        }
                    }
                    .disabled(isLoading || urlInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .navigationTitle("粘贴网址")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    @MainActor
    private func fetchAndImport() async {
        errorMessage = nil
        isLoading = true
        defer { isLoading = false }

        do {
            let doc = try await UrlArticleExtractor.fetchAndExtract(urlString: urlInput)
            let item = store.importExtractedDocument(doc)
            onImported(item)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

// MARK: - One-Tap Official Update & Release Notes Sheet (Zero Manual URL Box)

private struct OfficialUpdateCheckSheet: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section("当前版本") {
                    HStack {
                        Text("MixRead")
                        Spacer()
                        Text("\(store.currentAppVersionName) (\(store.currentAppVersionCode))")
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    Button {
                        Task { await store.checkForOfficialUpdate() }
                    } label: {
                        HStack {
                            Spacer()
                            if store.isCheckingUpdate {
                                ProgressView()
                                    .padding(.trailing, 6)
                                Text("正在检查官方更新清单…")
                            } else {
                                Label("一键检查官方更新", systemImage: "arrow.triangle.2.circlepath")
                                    .fontWeight(.semibold)
                            }
                            Spacer()
                        }
                    }
                    .disabled(store.isCheckingUpdate)
                }

                if let status = store.updateStatus {
                    switch status {
                    case .updateAvailable(let manifest):
                        Section("发现新版本 · \(manifest.displayVersionName)") {
                            manifestDetailsView(manifest: manifest, isNewer: true)
                        }

                    case .upToDate(_, let latest):
                        Section("已是最新版本") {
                            Label("当前已是官方最新稳定版（\(latest.displayVersionName)）。", systemImage: "checkmark.seal.fill")
                                .font(.footnote)
                                .foregroundStyle(store.paperTheme.accentColor)
                            manifestDetailsView(manifest: latest, isNewer: false)
                        }

                    case .failed(let message):
                        Section("检查结果") {
                            Text(message)
                                .font(.footnote)
                                .foregroundStyle(.orange)
                        }
                    }
                }
            }
            .navigationTitle("官方更新与公告")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .task {
                if store.updateStatus == nil {
                    await store.checkForOfficialUpdate()
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    @ViewBuilder
    private func manifestDetailsView(manifest: UpdateManifest, isNewer: Bool) -> some View {
        let bullets = AppUpdateChecker.releaseNotesBullets(manifest.notes)
        if !bullets.isEmpty {
            ForEach(bullets, id: \.self) { bullet in
                Text("• \(bullet)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        } else {
            Text(AppUpdateChecker.summarizeReleaseNotes(manifest.notes))
                .font(.caption)
                .foregroundStyle(.secondary)
        }

        if let firstAsset = manifest.assets.first, firstAsset.sizeBytes > 0 {
            HStack {
                Text("官方包体积（\(firstAsset.abi.isEmpty ? "universal" : firstAsset.abi)）")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer()
                Text(AppUpdateChecker.formatByteSize(firstAsset.sizeBytes))
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }

        if isNewer, let releasesURL = URL(string: AppUpdateChecker.releasesPageUrl) {
            Link(destination: releasesURL) {
                Label("前往 GitHub Releases 查看发布详情", systemImage: "safari")
                    .font(.subheadline.weight(.medium))
            }
        }
    }
}
