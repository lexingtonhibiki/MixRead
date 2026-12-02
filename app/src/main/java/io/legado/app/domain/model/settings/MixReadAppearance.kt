package io.legado.app.domain.model.settings

enum class MixReadAppearance(
    val value: String,
    val light: ReaderPalette,
    val dark: ReaderPalette,
) {
    XuanPaper(
        "14",
        ReaderPalette(0xFFF7F0DF, 0xFF35291F, 0xFF7B4A2F, 0xFFFFF1DC, 0xFFEFE3CB, 0xFF64513F, 0xFF82735E),
        ReaderPalette(0xFF211D19, 0xFFF2E3CB, 0xFFE0AD84, 0xFF3A251A, 0xFF302721, 0xFFC5AF94, 0xFF846D5C),
    ),
    Terminal(
        "15",
        ReaderPalette(0xFFEEF3EE, 0xFF192620, 0xFF126347, 0xFFF3FFF5, 0xFFDCE8DD, 0xFF41564A, 0xFF65796A),
        ReaderPalette(0xFF101B17, 0xFFDAE9DE, 0xFF78DFB0, 0xFF102C20, 0xFF1D3028, 0xFFACC2B4, 0xFF557366),
    );

    fun palette(darkTheme: Boolean) = if (darkTheme) dark else light

    companion object {
        fun fromValue(value: String) = entries.firstOrNull { it.value == value }
    }
}

data class ReaderPalette(
    val background: Long,
    val ink: Long,
    val accent: Long,
    val onAccent: Long,
    val surface: Long,
    val muted: Long,
    val outline: Long,
)
