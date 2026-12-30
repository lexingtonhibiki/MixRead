#if canImport(SwiftUI)
import MixReadCore
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

private enum SubscriptionsTab: String, CaseIterable, Identifiable {
    case upstreamFeeds = "上游订阅"
    case pinnedDocs = "常读文档"

    var id: String { rawValue }
}

/// Lightweight native subscription & pinboard view (ZERO WebView bloat!):
/// - Tab 1「上游订阅」: RSS 2.0 / Atom 1.0 / JSON Feed + `<link rel="alternate">` auto-discovery
///   + honest WeChat RSS-bridge guidance + deduplicated article stream.
/// - Tab 2「常读文档」: metadata-only pinboard backed by the Lean-proved `<= 15`-article bounded LRU body cache.
public struct FeedSubscriptionsView: View {
    @EnvironmentObject private var store: MixReadAppStore

    @State private var selectedTab: SubscriptionsTab = .upstreamFeeds
    @State private var showAddFeedSheet: Bool = false
    @State private var showAddPinSheet: Bool = false
    @State private var activeBookId: String?
    @State private var isOpeningArticle: Bool = false
    @State private var statusBanner: String?

    public init() {}

    public var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("视图切换", selection: $selectedTab) {
                    ForEach(SubscriptionsTab.allCases) { tab in
                        Text(tab.rawValue).tag(tab)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)

                // Bounded cache & zero-WebView status ribbon
                HStack(spacing: 8) {
                    Label("纯原生解析 · 零 WebView", systemImage: "bolt.shield")
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(store.paperTheme.accentColor)
                    Spacer()
                    Text("正文缓存 \(store.bodyCache.count)/\(store.bodyCache.maxCap)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.65))
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 8)

                if let statusBanner {
                    HStack {
                        Text(statusBanner)
                            .font(.caption)
                            .foregroundStyle(store.paperTheme.textColor)
                        Spacer()
                        Button {
                            self.statusBanner = nil
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption2)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(store.paperTheme.accentColor.opacity(0.12))
                }

                Divider()

                switch selectedTab {
                case .upstreamFeeds:
                    upstreamFeedsTab
                case .pinnedDocs:
                    pinnedDocsTab
                }
            }
            .background(store.paperTheme.canvasColor.ignoresSafeArea())
            .navigationTitle("订阅与常读")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        if selectedTab == .upstreamFeeds {
                            showAddFeedSheet = true
                        } else {
                            showAddPinSheet = true
                        }
                    } label: {
                        Label(
                            selectedTab == .upstreamFeeds ? "添加订阅" : "添加常读",
                            systemImage: "plus"
                        )
                    }
                }
            }
            .sheet(isPresented: $showAddFeedSheet) {
                AddFeedSubscriptionSheet(
                    onPinWeChatUrl: { url in
                        showAddFeedSheet = false
                        Task { await pinUrlDirectly(url) }
                    }
                )
                .environmentObject(store)
            }
            .sheet(isPresented: $showAddPinSheet) {
                AddPinnedDocSheet { url in
                    showAddPinSheet = false
                    Task { await pinUrlDirectly(url) }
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

    // MARK: - Tab 1: 上游订阅

    private var upstreamFeedsTab: some View {
        Group {
            if store.feedSubscriptions.isEmpty && store.feedItems.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "dot.radiowaves.up.forward")
                        .font(.largeTitle)
                        .foregroundStyle(store.paperTheme.accentColor)
                    Text("尚未订阅上游源")
                        .font(.headline)
                        .foregroundStyle(store.paperTheme.textColor)
                    Text("粘贴任意博客主页或 RSS 2.0 / Atom 1.0 / JSON Feed 链接，系统自动发现 <link rel=\"alternate\"> 并按规范 URL 去重。")
                        .font(.caption)
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.70))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 28)

                    Button("添加上游订阅") {
                        showAddFeedSheet = true
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(store.paperTheme.accentColor)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List {
                    if !store.feedSubscriptions.isEmpty {
                        Section("已订阅源（\(store.feedSubscriptions.count)）") {
                            ForEach(store.feedSubscriptions) { sub in
                                HStack {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(sub.title)
                                            .font(.subheadline.weight(.semibold))
                                        Text("\(sub.format.displayName) · \(sub.feedUrl)")
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    Button {
                                        Task { await refreshSubscription(sub) }
                                    } label: {
                                        Image(systemName: "arrow.clockwise")
                                            .font(.caption)
                                    }
                                    .buttonStyle(.borderless)
                                    .foregroundStyle(store.paperTheme.accentColor)
                                }
                                .swipeActions(edge: .trailing) {
                                    Button(role: .destructive) {
                                        store.removeFeedSubscription(id: sub.id)
                                    } label: {
                                        Label("退订", systemImage: "trash")
                                    }
                                }
                            }
                        }
                    }

                    Section("文章流（\(store.feedItems.count)）") {
                        ForEach(store.feedItems) { item in
                            Button {
                                Task { await openFeedItem(item) }
                            } label: {
                                HStack(alignment: .top, spacing: 10) {
                                    Circle()
                                        .fill(item.isRead ? Color.clear : store.paperTheme.accentColor)
                                        .frame(width: 7, height: 7)
                                        .padding(.top, 6)

                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(item.title)
                                            .font(.subheadline.weight(item.isRead ? .regular : .semibold))
                                            .foregroundStyle(
                                                item.isRead
                                                    ? store.paperTheme.textColor.opacity(0.60)
                                                    : store.paperTheme.textColor
                                            )
                                            .lineLimit(2)

                                        if !item.summary.isEmpty {
                                            Text(item.summary)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(2)
                                        }

                                        HStack(spacing: 8) {
                                            if !item.author.isEmpty {
                                                Text(item.author)
                                                    .font(.caption2)
                                                    .foregroundStyle(.secondary)
                                            }
                                            if store.bodyCache.contains(key: FeedSubscriptionEngine.itemDedupKey(item)) {
                                                Text("已缓存正文")
                                                    .font(.caption2)
                                                    .foregroundStyle(store.paperTheme.accentColor)
                                            }
                                        }
                                    }
                                }
                            }
                            .buttonStyle(.plain)
                            .disabled(isOpeningArticle)
                        }
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
    }

    // MARK: - Tab 2: 常读文档

    private var pinnedDocsTab: some View {
        Group {
            if store.pinnedDocuments.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "pin.square")
                        .font(.largeTitle)
                        .foregroundStyle(store.paperTheme.accentColor)
                    Text("暂无常读文档")
                        .font(.headline)
                        .foregroundStyle(store.paperTheme.textColor)
                    Text("可固定微信公众号单篇文章、技术文档或博客长文（仅保存轻量元数据，正文按 LRU 最多缓存 15 篇）。")
                        .font(.caption)
                        .foregroundStyle(store.paperTheme.textColor.opacity(0.70))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 28)

                    Button("固定一篇文章") {
                        showAddPinSheet = true
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(store.paperTheme.accentColor)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List {
                    ForEach(store.pinnedDocuments) { doc in
                        Button {
                            Task { await openPinnedDocument(doc) }
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: doc.isWeChatOfficial ? "doc.richtext" : "doc.text")
                                    .foregroundStyle(store.paperTheme.accentColor)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(doc.title)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(store.paperTheme.textColor)
                                        .lineLimit(2)
                                    Text("\(doc.originName.isEmpty ? "网页文档" : doc.originName) · \(doc.url)")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer()
                                if store.bodyCache.contains(key: FeedSubscriptionEngine.canonicalizeItemUrl(doc.url)) {
                                    Text("已缓存")
                                        .font(.caption2)
                                        .foregroundStyle(store.paperTheme.accentColor)
                                }
                            }
                        }
                        .buttonStyle(.plain)
                        .disabled(isOpeningArticle)
                        .swipeActions(edge: .trailing) {
                            Button(role: .destructive) {
                                store.unpinDocument(id: doc.id)
                            } label: {
                                Label("移除", systemImage: "trash")
                            }
                        }
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
    }

    // MARK: - Actions

    @MainActor
    private func refreshSubscription(_ sub: FeedSubscription) async {
        statusBanner = "正在刷新 \(sub.title)…"
        do {
            let parsed = try await FeedSubscriptionEngine.fetchOrDiscoverFeed(urlString: sub.feedUrl)
            store.addFeedSubscription(parsed)
            statusBanner = "已刷新《\(parsed.title)》，同步 \(parsed.items.count) 篇。"
        } catch {
            statusBanner = "刷新失败：\(error.localizedDescription)"
        }
    }

    @MainActor
    private func openFeedItem(_ item: FeedArticleItem) async {
        isOpeningArticle = true
        defer { isOpeningArticle = false }

        let cacheKey = FeedSubscriptionEngine.itemDedupKey(item)
        var resolvedBody = store.bodyCache.get(key: cacheKey) ?? item.contentText

        if resolvedBody.count < 80, FeedSubscriptionEngine.isSafeFeedUrl(item.url) {
            if let extracted = try? await UrlArticleExtractor.fetchAndExtract(urlString: item.url) {
                resolvedBody = extracted.content
            }
        }

        if resolvedBody.isEmpty {
            resolvedBody = item.summary.isEmpty ? item.title : item.summary
        }

        store.cacheArticleBody(key: cacheKey, body: resolvedBody)
        store.markFeedItemRead(id: item.id)
        let book = store.openOrUpdateArticleBook(
            id: "feed:\(cacheKey)",
            title: item.title,
            author: item.author.isEmpty ? "上游订阅" : item.author,
            originName: "上游订阅",
            isWeChatOfficial: FeedSubscriptionEngine.isWeChatOfficialUrl(item.url),
            sourceURL: item.url.isEmpty ? nil : item.url,
            content: resolvedBody
        )
        activeBookId = book.id
    }

    @MainActor
    private func openPinnedDocument(_ doc: PinnedDocument) async {
        isOpeningArticle = true
        defer { isOpeningArticle = false }

        let cacheKey = FeedSubscriptionEngine.canonicalizeItemUrl(doc.url)
        var bodyText = store.bodyCache.get(key: cacheKey)
        var resolvedTitle = doc.title

        if bodyText == nil {
            do {
                let extracted = try await UrlArticleExtractor.fetchAndExtract(urlString: doc.url)
                bodyText = extracted.content
                if !extracted.title.isEmpty {
                    resolvedTitle = extracted.title
                }
                store.cacheArticleBody(key: cacheKey, body: extracted.content)
            } catch {
                statusBanner = "正文提取失败：\(error.localizedDescription)"
                return
            }
        }

        guard let finalBody = bodyText, !finalBody.isEmpty else {
            statusBanner = "未能提取正文内容。"
            return
        }

        let book = store.openOrUpdateArticleBook(
            id: "pin:\(cacheKey)",
            title: resolvedTitle,
            author: doc.originName,
            originName: doc.isWeChatOfficial ? "微信公众号" : (doc.originName.isEmpty ? "常读文档" : doc.originName),
            isWeChatOfficial: doc.isWeChatOfficial,
            sourceURL: doc.url,
            content: finalBody
        )
        activeBookId = book.id
    }

    @MainActor
    private func pinUrlDirectly(_ urlString: String) async {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard FeedSubscriptionEngine.isSafeFeedUrl(trimmed) else {
            statusBanner = "仅支持 http / https 安全链接。"
            return
        }
        statusBanner = "正在固定并提取元数据…"
        do {
            let doc = try await UrlArticleExtractor.fetchAndExtract(urlString: trimmed)
            let cacheKey = FeedSubscriptionEngine.canonicalizeItemUrl(doc.url)
            store.cacheArticleBody(key: cacheKey, body: doc.content)
            store.pinDocument(
                title: doc.title,
                url: doc.url,
                originName: doc.isWeChatOfficial ? "微信公众号" : doc.siteName,
                isWeChatOfficial: doc.isWeChatOfficial
            )
            selectedTab = .pinnedDocs
            statusBanner = "已固定《\(doc.title)》到常读文档。"
        } catch {
            // Even when offline, allow pinning safe metadata directly.
            let isWeChat = FeedSubscriptionEngine.isWeChatOfficialUrl(trimmed)
            store.pinDocument(
                title: isWeChat ? "微信公众号文章" : (URL(string: trimmed)?.host ?? trimmed),
                url: trimmed,
                originName: isWeChat ? "微信公众号" : "网页文档",
                isWeChatOfficial: isWeChat
            )
            selectedTab = .pinnedDocs
            statusBanner = "已仅保存元数据（打开时再拉取正文）：\(error.localizedDescription)"
        }
    }
}

// MARK: - Add Upstream Subscription Sheet (with Honest WeChat Boundary)

private struct AddFeedSubscriptionSheet: View {
    @EnvironmentObject private var store: MixReadAppStore
    @Environment(\.dismiss) private var dismiss

    @State private var urlInput: String = ""
    @State private var isLoading: Bool = false
    @State private var errorMessage: String?

    let onPinWeChatUrl: (String) -> Void

    private var weChatHint: WeChatBridgeHint? {
        WeChatBridgeHint.hint(for: urlInput)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("https://example.com 或 /atom.xml /feed.json", text: $urlInput)
                        .autocorrectionDisabled(true)
                        #if os(iOS)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        #endif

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
                    Text("博客主页或 RSS / Atom / JSON Feed 地址")
                } footer: {
                    Text("支持自动探测网页 <link rel=\"alternate\"> 上游源，严格仅允许 http / https 协议。")
                }

                // Honest WeChat Official Account RSS-bridge guidance
                if let hint = weChatHint {
                    Section {
                        VStack(alignment: .leading, spacing: 8) {
                            Label(hint.headline, systemImage: "info.circle.fill")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.orange)

                            Text(hint.explanation)
                                .font(.caption)
                                .foregroundStyle(.secondary)

                            ForEach(hint.alternatives, id: \.self) { alt in
                                Text("• \(alt)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }

                            Button {
                                onPinWeChatUrl(hint.detectedUrl)
                            } label: {
                                Label("将该公众号文章直接加入「常读文档」", systemImage: "pin")
                                    .font(.footnote.weight(.semibold))
                            }
                            .padding(.top, 4)
                        }
                        .padding(.vertical, 4)
                    } header: {
                        Text("微信公众号订阅说明")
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
                        Task { await subscribe() }
                    } label: {
                        HStack {
                            Spacer()
                            if isLoading {
                                ProgressView()
                                    .padding(.trailing, 6)
                                Text("正在探测并解析订阅源…")
                            } else {
                                Text("识别并订阅上游源")
                                    .fontWeight(.semibold)
                            }
                            Spacer()
                        }
                    }
                    .disabled(
                        isLoading
                            || urlInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            || weChatHint != nil
                    )
                }
            }
            .navigationTitle("添加上游订阅")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }

    @MainActor
    private func subscribe() async {
        errorMessage = nil
        let trimmed = urlInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard FeedSubscriptionEngine.isSafeFeedUrl(trimmed) else {
            errorMessage = "仅允许订阅 http / https 安全链接。"
            return
        }
        isLoading = true
        defer { isLoading = false }

        do {
            let parsed = try await FeedSubscriptionEngine.fetchOrDiscoverFeed(urlString: trimmed)
            store.addFeedSubscription(parsed)
            dismiss()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

// MARK: - Add Pinned Document Sheet

private struct AddPinnedDocSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var urlInput: String = ""

    let onConfirm: (String) -> Void

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("https://mp.weixin.qq.com/s/... 或任意文章网址", text: $urlInput)
                        .autocorrectionDisabled(true)
                        #if os(iOS)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        #endif

                    #if canImport(UIKit)
                    Button {
                        if let pasted = UIPasteboard.general.string {
                            urlInput = pasted.trimmingCharacters(in: .whitespacesAndNewlines)
                        }
                    } label: {
                        Label("从剪贴板粘贴链接", systemImage: "doc.on.clipboard")
                    }
                    #endif
                } header: {
                    Text("固定到常读文档（轻量元数据）")
                } footer: {
                    Text("支持公众号单篇及任意网页长文；打开时离线缓存正文（LRU 上限 15 篇）。")
                }

                Section {
                    Button {
                        onConfirm(urlInput)
                    } label: {
                        HStack {
                            Spacer()
                            Text("加入常读文档")
                                .fontWeight(.semibold)
                            Spacer()
                        }
                    }
                    .disabled(!FeedSubscriptionEngine.isSafeFeedUrl(urlInput))
                }
            }
            .navigationTitle("添加常读文档")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
    }
}
#endif
