package io.mixread.reader.view

import android.graphics.Typeface
import io.mixread.reader.layout.MixReadHintStylePolicy

/**
 * Visual theme & chrome style configuration for [MixReadPageView].
 *
 * Every visual field participates in [computeCacheHash] so changing theme, font size,
 * night mode, OLED pure black, paper texture, or hint tier guarantees immediate cache invalidation.
 */
data class MixReadPageStyle(
    val backgroundColorArgb: Int = DEFAULT_LIGHT_BG_ARGB,
    val textColorArgb: Int = DEFAULT_LIGHT_TEXT_ARGB,
    val chromeTextColorArgb: Int = DEFAULT_LIGHT_CHROME_ARGB,
    val bookmarkAccentColorArgb: Int = DEFAULT_BOOKMARK_ACCENT_LIGHT_ARGB,
    val selectionHighlightArgb: Int = DEFAULT_SELECTION_ARGB,
    val curlBackColorArgb: Int = DEFAULT_LIGHT_CURL_BACK_ARGB,
    val bodyTextSizePx: Float = 48f,
    val isDark: Boolean = MixReadHintStylePolicy.isDarkBackground(backgroundColorArgb),
    val isOledBlack: Boolean = false,
    val backgroundAsset: String? = null,
    val hintsEnabled: Boolean = true,
    val hintTierVersion: Int = 0,
    val fontFamily: Typeface? = null,
    val tokenFontFamily: Typeface? = null,
    val headerPaddingTopPx: Float = 20f,
    val footerPaddingBottomPx: Float = 20f,
    val sidePaddingPx: Float = 48f,
    val chromeTextSizePx: Float = 28f,
    val showHeader: Boolean = true,
    val showFooter: Boolean = true,
) {
    val effectiveBackgroundColorArgb: Int
        get() = if (isOledBlack) OLED_BLACK_ARGB else backgroundColorArgb

    val effectiveCurlBackColorArgb: Int
        get() = if (isOledBlack) DARK_CURL_BACK_ARGB else curlBackColorArgb

    val hasAssetBackground: Boolean
        get() = !isOledBlack && !backgroundAsset.isNullOrBlank()

    fun computeCacheHash(): Int {
        var h = effectiveBackgroundColorArgb
        h = 31 * h + textColorArgb
        h = 31 * h + chromeTextColorArgb
        h = 31 * h + bookmarkAccentColorArgb
        h = 31 * h + effectiveCurlBackColorArgb
        h = 31 * h + bodyTextSizePx.toBits()
        h = 31 * h + if (isDark) 1231 else 1237
        h = 31 * h + if (isOledBlack) 1231 else 1237
        h = 31 * h + (backgroundAsset?.hashCode() ?: 0)
        h = 31 * h + if (hintsEnabled) 1231 else 1237
        h = 31 * h + hintTierVersion
        h = 31 * h + (fontFamily?.hashCode() ?: 0)
        h = 31 * h + (tokenFontFamily?.hashCode() ?: 0)
        h = 31 * h + headerPaddingTopPx.toBits()
        h = 31 * h + footerPaddingBottomPx.toBits()
        h = 31 * h + sidePaddingPx.toBits()
        h = 31 * h + chromeTextSizePx.toBits()
        h = 31 * h + if (showHeader) 1231 else 1237
        h = 31 * h + if (showFooter) 1231 else 1237
        return h
    }

    companion object {
        const val OLED_BLACK_ARGB: Int = 0xFF000000.toInt()
        const val DARK_CURL_BACK_ARGB: Int = 0xFF141414.toInt()
        const val DEFAULT_LIGHT_BG_ARGB: Int = 0xFFF7F5F0.toInt()
        const val DEFAULT_LIGHT_TEXT_ARGB: Int = 0xFF30352F.toInt()
        const val DEFAULT_LIGHT_CHROME_ARGB: Int = 0x9930352F.toInt()
        const val DEFAULT_LIGHT_CURL_BACK_ARGB: Int = 0xFFECE8DF.toInt()
        const val DEFAULT_DARK_TEXT_ARGB: Int = 0xFFADADAD.toInt()
        const val DEFAULT_DARK_CHROME_ARGB: Int = 0x99ADADAD.toInt()
        const val DEFAULT_BOOKMARK_ACCENT_LIGHT_ARGB: Int = 0xFFC85A48.toInt()
        const val DEFAULT_BOOKMARK_ACCENT_DARK_ARGB: Int = 0xFFE07A68.toInt()
        const val DEFAULT_SELECTION_ARGB: Int = 0x404E7C59

        fun lightPaper(
            bodyTextSizePx: Float = 48f,
            backgroundAsset: String? = null,
            hintsEnabled: Boolean = true,
        ): MixReadPageStyle = MixReadPageStyle(
            backgroundColorArgb = DEFAULT_LIGHT_BG_ARGB,
            textColorArgb = DEFAULT_LIGHT_TEXT_ARGB,
            chromeTextColorArgb = DEFAULT_LIGHT_CHROME_ARGB,
            bookmarkAccentColorArgb = DEFAULT_BOOKMARK_ACCENT_LIGHT_ARGB,
            curlBackColorArgb = DEFAULT_LIGHT_CURL_BACK_ARGB,
            bodyTextSizePx = bodyTextSizePx,
            isDark = false,
            isOledBlack = false,
            backgroundAsset = backgroundAsset,
            hintsEnabled = hintsEnabled,
        )

        fun oledNight(
            bodyTextSizePx: Float = 48f,
            hintsEnabled: Boolean = true,
        ): MixReadPageStyle = MixReadPageStyle(
            backgroundColorArgb = OLED_BLACK_ARGB,
            textColorArgb = DEFAULT_DARK_TEXT_ARGB,
            chromeTextColorArgb = DEFAULT_DARK_CHROME_ARGB,
            bookmarkAccentColorArgb = DEFAULT_BOOKMARK_ACCENT_DARK_ARGB,
            selectionHighlightArgb = 0x5575A482,
            curlBackColorArgb = DARK_CURL_BACK_ARGB,
            bodyTextSizePx = bodyTextSizePx,
            isDark = true,
            isOledBlack = true,
            backgroundAsset = null,
            hintsEnabled = hintsEnabled,
        )
    }
}

/**
 * Snapshot of reader header/footer chrome metrics displayed around the text area.
 */
data class PageHeaderFooter(
    val chapterTitle: String = "",
    val progressPercent: Float = 0f,
    val batteryPercent: Int = 100,
    val clockText: String = "",
    val pageText: String = "",
    val isBookmarked: Boolean = false,
)
