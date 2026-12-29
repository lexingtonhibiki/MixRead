package io.mixread.app.ui.reader

import androidx.compose.runtime.Immutable

/**
 * Page-turn modes exposed in the reader style sheet.
 * Maps cleanly to core-reader's MixReadPageView turn mode.
 */
enum class ReaderTurnMode(val id: String, val label: String) {
    COVER("cover", "覆盖"),
    SLIDE("slide", "平移"),
    CURL("curl", "仿真"),
    SCROLL("scroll", "滚动");

    companion object {
        fun fromId(id: String?): ReaderTurnMode =
            entries.firstOrNull { it.id == id } ?: COVER
    }
}

/**
 * Configurable actions for vertical swipe gestures in non-SCROLL modes.
 */
enum class ReaderSwipeAction(val id: String, val label: String) {
    NONE("none", "无操作"),
    NEXT_PAGE("next_page", "翻下一页"),
    PREV_PAGE("prev_page", "翻上一页"),
    TOGGLE_BOOKMARK("toggle_bookmark", "添加/取消书签"),
    OPEN_MENU("open_menu", "唤出菜单");

    companion object {
        fun fromId(id: String?, fallback: ReaderSwipeAction): ReaderSwipeAction =
            entries.firstOrNull { it.id == id } ?: fallback
    }
}

/**
 * Pure color-temperature preset anchors (D65 6500K neutral -> 2700K warm amber).
 * Never alters window/system brightness or the user's day/night theme palette.
 */
enum class ReaderEyeCarePreset(val kelvin: Int, val label: String) {
    STANDARD(6500, "标准"),
    SOFT(5000, "柔和"),
    WARM_PAPER(4000, "暖纸"),
    NIGHT(3000, "深夜"),
}

@Immutable
data class ReaderPaperPreset(
    val id: String,
    val name: String,
    val bgArgbDay: Int,
    val textArgbDay: Int,
    val bgArgbNight: Int,
    val textArgbNight: Int,
    val bgAssetPath: String? = null,
)

/**
 * Built-in original solid paper colors and OLED pure black presets.
 */
object ReaderPaperPresets {
    val defaultSolidPresets: List<ReaderPaperPreset> = listOf(
        ReaderPaperPreset(
            id = "mixread",
            name = "MixRead",
            bgArgbDay = 0xFFF7F5F0.toInt(),
            textArgbDay = 0xFF30352F.toInt(),
            bgArgbNight = 0xFF000000.toInt(),
            textArgbNight = 0xFFADADAD.toInt(),
        ),
        ReaderPaperPreset(
            id = "pure_white",
            name = "纯净白",
            bgArgbDay = 0xFFFFFFFF.toInt(),
            textArgbDay = 0xFF1F2328.toInt(),
            bgArgbNight = 0xFF000000.toInt(),
            textArgbNight = 0xFFE6E6E6.toInt(),
        ),
        ReaderPaperPreset(
            id = "parchment",
            name = "羊皮暖",
            bgArgbDay = 0xFFEEDAB6.toInt(),
            textArgbDay = 0xFF3B2F22.toInt(),
            bgArgbNight = 0xFF1A1714.toInt(),
            textArgbNight = 0xFFCDBFA9.toInt(),
        ),
        ReaderPaperPreset(
            id = "warm_sand",
            name = "淡砂暖",
            bgArgbDay = 0xFFF4ECE0.toInt(),
            textArgbDay = 0xFF332C24.toInt(),
            bgArgbNight = 0xFF171513.toInt(),
            textArgbNight = 0xFFC6BEB2.toInt(),
        ),
        ReaderPaperPreset(
            id = "sage_green",
            name = "护眼绿",
            bgArgbDay = 0xFFCBE0C2.toInt(),
            textArgbDay = 0xFF283A26.toInt(),
            bgArgbNight = 0xFF141B15.toInt(),
            textArgbNight = 0xFF9EC29A.toInt(),
        ),
        ReaderPaperPreset(
            id = "slate_night",
            name = "青灰夜",
            bgArgbDay = 0xFFD9E5EC.toInt(),
            textArgbDay = 0xFF24343D.toInt(),
            bgArgbNight = 0xFF1C2126.toInt(),
            textArgbNight = 0xFFCDD6DE.toInt(),
        ),
        ReaderPaperPreset(
            id = "deep_ocean",
            name = "深海夜",
            bgArgbDay = 0xFFDDE5EE.toInt(),
            textArgbDay = 0xFF213040.toInt(),
            bgArgbNight = 0xFF101720.toInt(),
            textArgbNight = 0xFFC4D0DE.toInt(),
        ),
        ReaderPaperPreset(
            id = "oled_black",
            name = "OLED 黑",
            bgArgbDay = 0xFFF2F0EC.toInt(),
            textArgbDay = 0xFF222222.toInt(),
            bgArgbNight = 0xFF000000.toInt(),
            textArgbNight = 0xFFC4C4C4.toInt(),
        ),
    )

    val assetBackgrounds: List<ReaderPaperPreset> = emptyList()

    val all: List<ReaderPaperPreset> = defaultSolidPresets + assetBackgrounds

    fun find(id: String?): ReaderPaperPreset =
        all.firstOrNull { it.id == id } ?: defaultSolidPresets.first()
}

@Immutable
data class ReaderChapterItem(
    val index: Int,
    val title: String,
)

@Immutable
data class ReaderStyleUiState(
    val fontSizeSp: Float = 18f,
    val lineSpacingMultiplier: Float = 1.5f,
    val isDark: Boolean = false,
    val turnMode: ReaderTurnMode = ReaderTurnMode.COVER,
    val selectedPresetId: String = "mixread",
    val eyeCareEnabled: Boolean = false,
    val eyeCareKelvin: Int = 6500,
    val effectiveKelvin: Int? = null,
    val tokenItalic: Boolean = true,
    val leftHandMode: Boolean = false,
    val swipeUpAction: ReaderSwipeAction = ReaderSwipeAction.NEXT_PAGE,
    val swipeDownAction: ReaderSwipeAction = ReaderSwipeAction.TOGGLE_BOOKMARK,
)

@Immutable
data class ReaderHudUiState(
    val visible: Boolean = false,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val chapterIndex: Int = 0,
    val totalChapters: Int = 0,
    val pageIndex: Int = 0,
    val totalPagesInChapter: Int = 1,
    val isBookmarked: Boolean = false,
    val isSpeaking: Boolean = false,
    val mixReadEnabled: Boolean = true,
    val mixReadDensityLabel: String = "适中",
    val isDark: Boolean = false,
    val loading: Boolean = false,
    val errorMessage: String? = null,
)
