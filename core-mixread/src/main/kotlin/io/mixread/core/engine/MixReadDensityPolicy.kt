package io.mixread.core.engine

import io.mixread.core.model.QuotePolicy

/**
 * R16 real-web-novel calibrated density ladder (validated on 30 cached chapters / 121,118 CJK chars):
 * - Level 1 (极轻): ~0.68% words / 0.87% chars (`cap=2, spacing=18, cooldown=900, BLOCK_ALL`)
 * - Level 2 (适中, default): ~2.06% words / 2.66% chars (`cap=6, spacing=12, cooldown=450, TITLE_AND_SHORT_6`)
 * - Level 3 (较密): ~4.41% words / 5.44% chars (`cap=13, spacing=8, cooldown=240, TITLE_AND_SHORT_6`)
 * - Level 4 (密集): ~9.49% words / 11.45% chars (`cap=30, spacing=4, cooldown=60, TITLE_AND_SHORT_6, allowRepeat`)
 */
object MixReadDensityPolicy {
    const val UNIT_TARGET_CHARS = 650
    const val UNIT_PREFERRED_MIN_CHARS = 500
    const val MAX_PROTECTED_EXTEND_CHARS = 1400
    const val DEFAULT_DENSITY_LEVEL = 2

    private val caps = intArrayOf(0, 2, 6, 13, 30)
    private val spacings = intArrayOf(18, 18, 12, 8, 4)
    private val cooldowns = intArrayOf(900, 900, 450, 240, 60)

    fun capFor(densityLevel: Int): Int = caps[densityLevel.coerceIn(1, 4)]
    fun minSpacingFor(densityLevel: Int): Int = spacings[densityLevel.coerceIn(1, 4)]
    fun cooldownCharsFor(densityLevel: Int): Int = cooldowns[densityLevel.coerceIn(1, 4)]
    fun allowRepeatInUnit(densityLevel: Int): Boolean = densityLevel.coerceIn(1, 4) >= 4

    fun defaultQuotePolicyFor(densityLevel: Int): QuotePolicy =
        if (densityLevel.coerceIn(1, 4) <= 1) QuotePolicy.BLOCK_ALL else QuotePolicy.TITLE_AND_SHORT_6

    fun shortLabelZh(densityLevel: Int): String = when (densityLevel.coerceIn(1, 4)) {
        1 -> "极轻"
        2 -> "适中"
        3 -> "较密"
        else -> "密集"
    }
}
