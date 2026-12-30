import Foundation

/// Curated vertical and core wordpack metadata bundled offline in `MixReadCore`.
public struct WordPackDescriptor: Identifiable, Equatable, Hashable, Sendable {
    public let id: String
    public let title: String
    public let subtitle: String

    public init(id: String, title: String, subtitle: String) {
        self.id = id
        self.title = title
        self.subtitle = subtitle
    }
}

/// Offline book / article item shown in `BookshelfView`.
public struct StarterBookItem: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let title: String
    public let author: String
    public let originName: String
    public let isWeChatOfficial: Bool
    public let sourceURL: String?
    public let content: String
    public var anchorCharOffset: Int

    public init(
        id: String,
        title: String,
        author: String,
        originName: String,
        isWeChatOfficial: Bool = false,
        sourceURL: String? = nil,
        content: String,
        anchorCharOffset: Int = 0
    ) {
        self.id = id
        self.title = title
        self.author = author
        self.originName = originName
        self.isWeChatOfficial = isWeChatOfficial
        self.sourceURL = sourceURL
        self.content = content
        self.anchorCharOffset = max(0, anchorCharOffset)
    }

    public var progressFraction: Double {
        let total = max(1, content.count)
        return min(1.0, max(0.0, Double(anchorCharOffset) / Double(total)))
    }
}

/// Self-contained offline starter lexicon & sample books so the iOS app works immediately
/// with zero network access and zero external resource dependencies.
public enum StarterLexicon {
    public static let packs: [WordPackDescriptor] = [
        WordPackDescriptor(id: "core-zh-en", title: "核心词包", subtitle: "叙事与日常高频词（G1–G5）"),
        WordPackDescriptor(id: "domain-tech", title: "程序员 · 技术文档", subtitle: "架构、并发与系统设计"),
        WordPackDescriptor(id: "domain-ecommerce", title: "跨境电商 · 选品运营", subtitle: "履约、转化与商品卖点"),
        WordPackDescriptor(id: "domain-academic", title: "留学 · 学术写作", subtitle: "实证论证与论文高频词"),
    ]

    public static let rules: [LexiconRule] = [
        // Core G1-G5
        LexiconRule(
            id: "core:boy", source: "男孩", target: "boy",
            ipaUs: "/bɔɪ/", ipaUk: "/bɔɪ/", meaning: "男孩；少年", pos: "n.",
            tier: .tier1, packId: "core-zh-en",
            sampleSentence: "月光下的男孩站在门廊前，静静看着远处的田野。"
        ),
        LexiconRule(
            id: "core:girl", source: "女孩", target: "girl",
            ipaUs: "/ɡɜːrl/", ipaUk: "/ɡɜːl/", meaning: "女孩；姑娘", pos: "n.",
            tier: .tier1, packId: "core-zh-en",
            sampleSentence: "那个女孩合上书页，轻轻把书签夹在第三章。"
        ),
        LexiconRule(
            id: "core:cat", source: "小猫", target: "cat",
            ipaUs: "/kæt/", ipaUk: "/kæt/", meaning: "猫；小猫", pos: "n.",
            tier: .tier1, packId: "core-zh-en",
            sampleSentence: "一只橘色的小猫蜷在暖白色的窗台上打盹。"
        ),
        LexiconRule(
            id: "core:memory", source: "记忆", target: "memory",
            ipaUs: "/ˈmeməri/", ipaUk: "/ˈmeməri/", meaning: "记忆；回忆", pos: "n.",
            tier: .tier2, packId: "core-zh-en",
            sampleSentence: "久违的故乡总会在深夜的记忆里慢慢浮现。"
        ),
        LexiconRule(
            id: "core:silence", source: "寂静", target: "silence",
            ipaUs: "/ˈsaɪləns/", ipaUk: "/ˈsaɪləns/", meaning: "寂静；沉默", pos: "n.",
            tier: .tier2, packId: "core-zh-en",
            sampleSentence: "冬夜的院子里一片寂静，只听得见风吹过屋檐。"
        ),
        LexiconRule(
            id: "core:hesitate", source: "犹豫", target: "hesitate",
            ipaUs: "/ˈhezɪteɪt/", ipaUk: "/ˈhezɪteɪt/", meaning: "犹豫；迟疑", pos: "v.",
            tier: .tier3, packId: "core-zh-en",
            sampleSentence: "他在门口微微犹豫了一瞬，还是推开了那扇旧木门。"
        ),
        LexiconRule(
            id: "core:horizon", source: "地平线", target: "horizon",
            ipaUs: "/həˈraɪzən/", ipaUk: "/həˈraɪzən/", meaning: "地平线；眼界", pos: "n.",
            tier: .tier3, packId: "core-zh-en",
            sampleSentence: "黎明前微弱的青光渐渐漫过远方的地平线。"
        ),
        LexiconRule(
            id: "core:melancholy", source: "苍凉", target: "melancholy",
            ipaUs: "/ˈmelənkɑːli/", ipaUk: "/ˈmelənkɒli/", meaning: "苍凉；淡淡忧郁", pos: "adj.",
            tier: .tier4, packId: "core-zh-en",
            sampleSentence: "严冬的荒村在铅灰色的天空下显出几分苍凉。"
        ),
        LexiconRule(
            id: "core:vivid", source: "鲜明", target: "vivid",
            ipaUs: "/ˈvɪvɪd/", ipaUk: "/ˈvɪvɪd/", meaning: "鲜明；生动清晰", pos: "adj.",
            tier: .tier4, packId: "core-zh-en",
            sampleSentence: "少年时海边沙地的画面至今依然鲜明如昨。"
        ),
        LexiconRule(
            id: "core:ephemeral", source: "转瞬即逝", target: "ephemeral",
            ipaUs: "/ɪˈfemərəl/", ipaUk: "/ɪˈfemərəl/", meaning: "短暂的；转瞬即逝的", pos: "adj.",
            tier: .tier5, packId: "core-zh-en",
            sampleSentence: "灯火映在水面上的光泽总是转瞬即逝。"
        ),

        // Domain: Tech Docs
        LexiconRule(
            id: "tech:idempotent", source: "幂等", target: "idempotent",
            ipaUs: "/ˌaɪdəmˈpoʊtənt/", ipaUk: "/ˌaɪdəmˈpəʊtənt/", meaning: "幂等的（重复执行结果一致）", pos: "adj.",
            tier: .tier5, packId: "domain-tech",
            sampleSentence: "支付回调与词条包装都应当设计为严格幂等的操作。"
        ),
        LexiconRule(
            id: "tech:latency", source: "延迟", target: "latency",
            ipaUs: "/ˈleɪtənsi/", ipaUk: "/ˈleɪtənsi/", meaning: "延迟；响应时延", pos: "n.",
            tier: .tier4, packId: "domain-tech",
            sampleSentence: "本地前缀树匹配可将阅读渲染延迟控制在数毫秒以内。"
        ),
        LexiconRule(
            id: "tech:invariant", source: "不变量", target: "invariant",
            ipaUs: "/ɪnˈveriənt/", ipaUk: "/ɪnˈveəriənt/", meaning: "不变量；恒成立约束", pos: "n.",
            tier: .tier5, packId: "domain-tech",
            sampleSentence: "翻页重排时保持字符锚点不回跳是核心阅读不变量。"
        ),
        LexiconRule(
            id: "tech:backpressure", source: "背压", target: "backpressure",
            ipaUs: "/ˈbækˌpreʃər/", ipaUk: "/ˈbækˌpreʃə/", meaning: "背压；流量反压控制", pos: "n.",
            tier: .tier5, packId: "domain-tech",
            sampleSentence: "在流式管线中引入背压机制能够避免内存持续膨胀。"
        ),
        LexiconRule(
            id: "tech:deterministic", source: "确定性", target: "deterministic",
            ipaUs: "/dɪˌtɜːrmɪˈnɪstɪk/", ipaUk: "/dɪˌtɜːmɪˈnɪstɪk/", meaning: "确定性的；可复现的", pos: "adj.",
            tier: .tier5, packId: "domain-tech",
            sampleSentence: "零大模型调用的确定性算法让弱网与离线阅读同样可靠。"
        ),

        // Domain: Cross-Border E-Commerce
        LexiconRule(
            id: "ecom:ergonomic", source: "人体工学", target: "ergonomic",
            ipaUs: "/ˌɜːrɡəˈnɑːmɪk/", ipaUk: "/ˌɜːɡəˈnɒmɪk/", meaning: "符合人体工学的", pos: "adj.",
            tier: .tier4, packId: "domain-ecommerce",
            sampleSentence: "这款办公椅主打可调节腰托与人体工学曲线设计。"
        ),
        LexiconRule(
            id: "ecom:fulfillment", source: "履约", target: "fulfillment",
            ipaUs: "/fʊlˈfɪlmənt/", ipaUk: "/fʊlˈfɪlmənt/", meaning: "订单履约；仓储配送", pos: "n.",
            tier: .tier4, packId: "domain-ecommerce",
            sampleSentence: "海外仓前置备货显著缩短了旺季跨境履约周期。"
        ),
        LexiconRule(
            id: "ecom:conversion", source: "转化率", target: "conversion",
            ipaUs: "/kənˈvɜːrʒən/", ipaUk: "/kənˈvɜːʃən/", meaning: "转化；成交转化率", pos: "n.",
            tier: .tier3, packId: "domain-ecommerce",
            sampleSentence: "清晰克制的详情页卖点通常比堆砌标语更能提升转化率。"
        ),

        // Domain: Academic Writing
        LexiconRule(
            id: "acad:mitigate", source: "缓解", target: "mitigate",
            ipaUs: "/ˈmɪtɪɡeɪt/", ipaUk: "/ˈmɪtɪɡeɪt/", meaning: "缓解；减轻风险", pos: "v.",
            tier: .tier5, packId: "domain-academic",
            sampleSentence: "本地隐私脱敏网关能够有效缓解远程调用带来的信息泄露风险。"
        ),
        LexiconRule(
            id: "acad:empirical", source: "实证", target: "empirical",
            ipaUs: "/ɪmˈpɪrɪkəl/", ipaUk: "/ɪmˈpɪrɪkəl/", meaning: "实证的；基于观察实验的", pos: "adj.",
            tier: .tier6, packId: "domain-academic",
            sampleSentence: "这项研究结合形式化证明与大规模实证数据验证了记忆模型。"
        ),
        LexiconRule(
            id: "acad:paradigm", source: "范式", target: "paradigm",
            ipaUs: "/ˈpærədaɪm/", ipaUk: "/ˈpærədaɪm/", meaning: "范式；典范架构", pos: "n.",
            tier: .tier6, packId: "domain-academic",
            sampleSentence: "稀疏行内沉浸阅读代表了一种低认知摩擦的语言习得范式。"
        ),
    ]

    public static let starterBooks: [StarterBookItem] = [
        StarterBookItem(
            id: "classic:guxiang",
            title: "故乡（公版节选）",
            author: "鲁迅",
            originName: "离线名著",
            content: """
            我冒了严寒，回到相隔二千余里，别了二十余年的故乡去。

            时候既然是深冬；渐近故乡时，天气又阴晦了，冷风吹进船舱中，呜呜的响，从蓬隙向外一望，苍黄的天底下，远近横着几个萧索的荒村，没有一些活气。我的心禁不住悲凉起来，远处地平线上透着淡淡的苍凉。

            阿！这不是我二十年来时时记得的故乡？我所记得的故乡全不如此。我的记忆里的故乡好得多了。但要我记起他的美丽，说出他的佳处来，却又没有影像，没有言辞了。仿佛也就如此。

            深蓝的天空中挂着一轮金黄的圆月，下面是海边的沙地，都种着一望无际的碧绿的西瓜。其间有一个十一二岁的男孩，项带银圈，手捏一柄钢叉，向一匹猹尽力的刺去，那猹却将身一扭，反从他的胯下逃走了。那幅鲜明的画面一直留在我的记忆里。

            冬夜的院子里一片寂静，橘色的小猫蜷在窗边打盹，隔壁女孩也静静地看书。我们在门口微微犹豫了一瞬，想到那些转瞬即逝的时光，只觉得希望本是无所谓有，无所谓无的。这正如地上的路；其实地上本没有路，走的人多了，也便成了路。
            """
        ),
        StarterBookItem(
            id: "sample:mixread-v3-arch",
            title: "MixRead v3 架构笔记：确定性阅读与形式化不变量",
            author: "MixRead 工程团队",
            originName: "技术专栏",
            content: """
            在构建跨平台阅读器时，最容易被忽视的问题并不是功能太少，而是高延迟与频繁打断阅读流。MixRead v3 选择将核心引擎沉淀为零网络、确定性的纯算法内核，确保每一页扫描都保持毫秒级响应。

            首先是词法匹配不变量。我们在单次线性扫描中同时运行中文复合词盾牌与代码识别，避免将「水平」或「出口」里的单字错误拆开，也不破坏 `anchorCharOffset` 与网址等技术片段。通过严格的非重叠贪心筛选，替换结果始终有序且互不交叉。

            其次是排印与重排稳定性。正文里的外语词采用克制的微斜体与低对比小字注音，不出现刺眼的彩色胶囊框。当读者在阅读中点击「太简单 · 暂缓复现」或调整字号时，系统依据当前字符锚点重新定位页码，绝不会无故跳回第一页，从而显著缓解误操作带来的阅读中断。

            最后是记忆模型与隐私边界。FSRS-5 幂律遗忘曲线为「太简单」赋予 30 至 365 天的有限休眠窗口，而不是永久删除；同时在任何远程翻译或履约扩展接口之前强制运行本地隐私脱敏，确保原始敏感信息不离开设备。这种以实证与机器可验证定理为基础的设计范式，让阅读体验既安静又可靠。
            """
        ),
    ]
}
