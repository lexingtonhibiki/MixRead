package io.mixread.source.model

import kotlinx.serialization.Serializable

/**
 * Shared contract for search and explore list rules.
 * Mirrors Legado `BookListRule` field names for 100% real-source compatibility.
 */
interface BookListRule {
    val bookList: String?
    val name: String?
    val author: String?
    val intro: String?
    val kind: String?
    val lastChapter: String?
    val updateTime: String?
    val bookUrl: String?
    val coverUrl: String?
    val wordCount: String?
}

@Serializable
data class ExploreRule(
    override val bookList: String? = null,
    override val name: String? = null,
    override val author: String? = null,
    override val intro: String? = null,
    override val kind: String? = null,
    override val lastChapter: String? = null,
    override val updateTime: String? = null,
    override val bookUrl: String? = null,
    override val coverUrl: String? = null,
    override val wordCount: String? = null,
) : BookListRule

@Serializable
data class SearchRule(
    val checkKeyWord: String? = null,
    override val bookList: String? = null,
    override val name: String? = null,
    override val author: String? = null,
    override val intro: String? = null,
    override val kind: String? = null,
    override val lastChapter: String? = null,
    override val updateTime: String? = null,
    override val bookUrl: String? = null,
    override val coverUrl: String? = null,
    override val wordCount: String? = null,
) : BookListRule

@Serializable
data class BookInfoRule(
    val init: String? = null,
    val name: String? = null,
    val author: String? = null,
    val intro: String? = null,
    val kind: String? = null,
    val lastChapter: String? = null,
    val updateTime: String? = null,
    val coverUrl: String? = null,
    val tocUrl: String? = null,
    val wordCount: String? = null,
    val canReName: String? = null,
    val downloadUrls: String? = null,
    val relatedBooks: String? = null,
)

@Serializable
data class TocRule(
    val preUpdateJs: String? = null,
    val chapterList: String? = null,
    val chapterName: String? = null,
    val chapterUrl: String? = null,
    val formatJs: String? = null,
    val isVolume: String? = null,
    val isVip: String? = null,
    val isPay: String? = null,
    val updateTime: String? = null,
    val nextTocUrl: String? = null,
)

@Serializable
data class ContentRule(
    val content: String? = null,
    val subContent: String? = null,
    val title: String? = null,
    val nextContentUrl: String? = null,
    val webJs: String? = null,
    val sourceRegex: String? = null,
    val replaceRegex: String? = null,
    val imageStyle: String? = null,
    val imageDecode: String? = null,
    val payAction: String? = null,
    val callBackJs: String? = null,
)

@Serializable
data class ReviewRule(
    val reviewUrl: String? = null,
    val avatarRule: String? = null,
    val contentRule: String? = null,
    val postTimeRule: String? = null,
    val reviewQuoteUrl: String? = null,
    val voteUpUrl: String? = null,
    val voteDownUrl: String? = null,
    val postReviewUrl: String? = null,
    val postQuoteUrl: String? = null,
    val deleteUrl: String? = null,
)

@Serializable
data class FlexChildStyle(
    val layout_flexGrow: Float = 0f,
    val layout_flexShrink: Float = 1f,
    val layout_alignSelf: String = "auto",
    val layout_flexBasisPercent: Float = -1f,
    val layout_wrapBefore: Boolean = false,
    val layout_justifySelf: String = "auto",
) {
    companion object {
        val DEFAULT = FlexChildStyle()
    }
}

@Serializable
data class ExploreKind(
    val title: String = "",
    val url: String? = null,
    val type: String = TYPE_URL,
    val action: String? = null,
    val chars: List<String?>? = null,
    val default: String? = null,
    val viewName: String? = null,
    val style: FlexChildStyle? = null,
) {
    companion object {
        const val TYPE_URL = "url"
        const val TYPE_TEXT = "text"
        const val TYPE_BUTTON = "button"
        const val TYPE_TOGGLE = "toggle"
        const val TYPE_SELECT = "select"
    }
}

@Serializable
data class RowUi(
    val name: String = "",
    val type: String = TYPE_TEXT,
    val action: String? = null,
    val chars: List<String?>? = null,
    val default: String? = null,
    val viewName: String? = null,
    val style: FlexChildStyle? = null,
) {
    companion object {
        const val TYPE_TEXT = "text"
        const val TYPE_PASSWORD = "password"
        const val TYPE_BUTTON = "button"
        const val TYPE_TOGGLE = "toggle"
        const val TYPE_SELECT = "select"
    }
}
