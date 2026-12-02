package io.legado.app.data.repository

import io.legado.app.help.config.ReadBookConfig

/** Upgrade only the untouched preview preset. Any personal typography choice wins. */
internal object MixReadStyleUpgrade {
    internal val preview03 = ReadBookConfig.Config(
        name = "MixRead",
        bgStr = "#fff6f2e9",
        bgStrEInk = "#FFFFFF",
        bgStrNight = "#000000",
        textColor = "#ff0b0b0b",
        textColorEInk = "#000000",
        textColorNight = "#ADADAD",
        textBold = 0,
        textSize = 18,
        letterSpacing = 0f,
        lineSpacingExtra = 10,
        paragraphSpacing = 6,
        paddingBottom = 4,
        paddingLeft = 22,
        paddingRight = 22,
        paddingTop = 5,
        headerPaddingLeft = 19,
        headerPaddingRight = 16,
        headerPaddingTop = 10,
        footerPaddingBottom = 10,
        footerPaddingLeft = 13,
        footerPaddingRight = 17,
        footerPaddingTop = 0,
        showHeaderLine = true,
        showFooterLine = true,
        tipHeaderLeft = 1,
        tipHeaderMiddle = 0,
        tipHeaderRight = 2,
        tipFooterLeft = 7,
        tipFooterMiddle = 0,
        tipFooterRight = 6,
    )

    fun upgrade(
        saved: ReadBookConfig.Config,
        replacement: ReadBookConfig.Config,
    ): ReadBookConfig.Config = if (saved == preview03) replacement else saved
}
