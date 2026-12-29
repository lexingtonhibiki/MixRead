package io.mixread.reader.eyecare

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure Kotlin blackbody color-temperature model (6500K neutral D65 -> 2700K warm amber).
 * Zero Android/Compose dependencies so math invariants can be verified directly on the JVM.
 *
 * Strictly diagonal 4x5 matrix with zero translation offsets:
 * - intensity=0 / 6500K yields exact identity matrix.
 * - OLED true black (#FF000000) and transparent (#00000000) remain bit-identical at all Kelvin values.
 * - Never touches system or window brightness.
 */
object EyeCareColorTemp {
    const val MIN_KELVIN = 2700
    const val MAX_KELVIN = 6500
    const val MIN_INTENSITY = 0
    const val MAX_INTENSITY = 100
    const val DEFAULT_INTENSITY = 0
    const val PRESET_MATCH_TOLERANCE_K = 19

    /** At or below this effective Kelvin, late-night quiet review / mute coordination engages. */
    const val NIGHT_QUIET_THRESHOLD_KELVIN = 3500

    private const val KELVIN_SPAN = MAX_KELVIN - MIN_KELVIN // 3800K -> 38K per intensity step

    // Tanner Helland reference RGB evaluated at D65 (6500K) in Double precision.
    private val D65_REFERENCE = rawTannerHellandRgb(MAX_KELVIN.toDouble())

    private val IDENTITY_MATRIX = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    enum class Preset(val kelvin: Int) {
        STANDARD(6500),
        SOFT(5000),
        WARM_PAPER(4000),
        NIGHT(3000),
    }

    val presets: List<Preset> = Preset.entries

    fun clampKelvin(kelvin: Int): Int = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)

    fun clampKelvin(kelvin: Float): Int = when {
        kelvin.isNaN() -> MAX_KELVIN
        kelvin >= MAX_KELVIN.toFloat() -> MAX_KELVIN
        kelvin <= MIN_KELVIN.toFloat() -> MIN_KELVIN
        else -> kelvin.roundToInt().coerceIn(MIN_KELVIN, MAX_KELVIN)
    }

    fun clampKelvin(kelvin: Double): Int = when {
        kelvin.isNaN() -> MAX_KELVIN
        kelvin >= MAX_KELVIN.toDouble() -> MAX_KELVIN
        kelvin <= MIN_KELVIN.toDouble() -> MIN_KELVIN
        else -> kelvin.roundToInt().coerceIn(MIN_KELVIN, MAX_KELVIN)
    }

    fun clampIntensity(intensity: Int): Int = intensity.coerceIn(MIN_INTENSITY, MAX_INTENSITY)

    fun isIdentityKelvin(kelvin: Int): Boolean = clampKelvin(kelvin) >= MAX_KELVIN

    fun isNightQuietKelvin(kelvin: Int?): Boolean =
        kelvin != null && clampKelvin(kelvin) <= NIGHT_QUIET_THRESHOLD_KELVIN

    /**
     * Linear, continuous mapping from persisted intensity [0..100] to Kelvin [6500..2700].
     * intensity=0 maps strictly to 6500K (identity); intensity=100 maps to 2700K (warmest).
     */
    fun kelvinForIntensity(intensity: Int): Int {
        val clamped = clampIntensity(intensity)
        return (MAX_KELVIN - (KELVIN_SPAN * clamped / MAX_INTENSITY.toDouble()).roundToInt())
            .coerceIn(MIN_KELVIN, MAX_KELVIN)
    }

    fun intensityForKelvin(kelvin: Int): Int {
        val clamped = clampKelvin(kelvin)
        return ((MAX_KELVIN - clamped) * MAX_INTENSITY / KELVIN_SPAN.toDouble())
            .roundToInt()
            .coerceIn(MIN_INTENSITY, MAX_INTENSITY)
    }

    /** Matches the unique nearest integer-intensity step (38K / 2 = 19K). */
    fun isPresetSelected(currentKelvin: Int, preset: Preset): Boolean =
        abs(clampKelvin(currentKelvin) - preset.kelvin) <= PRESET_MATCH_TOLERANCE_K

    /**
     * Resolves the active display Kelvin, returning null when no color filtering is needed
     * (either inactive or neutral 6500K). Live drag preview takes priority over persisted state.
     */
    fun resolveEffectiveKelvin(
        enabled: Boolean,
        intensity: Int,
        previewKelvin: Int? = EyeProtectionPreviewState.previewKelvin.value,
    ): Int? {
        if (previewKelvin != null) {
            val clamped = clampKelvin(previewKelvin)
            return clamped.takeUnless(::isIdentityKelvin)
        }
        if (!enabled) return null
        val kelvin = kelvinForIntensity(intensity)
        return kelvin.takeUnless(::isIdentityKelvin)
    }

    /**
     * Resolves the active display Kelvin directly from a persisted Kelvin value [2700..6500],
     * returning null when disabled or neutral 6500K.
     */
    fun resolveEffectiveKelvinFromKelvin(
        enabled: Boolean,
        persistedKelvin: Int,
        previewKelvin: Int? = EyeProtectionPreviewState.previewKelvin.value,
    ): Int? {
        if (previewKelvin != null) {
            val clamped = clampKelvin(previewKelvin)
            return clamped.takeUnless(::isIdentityKelvin)
        }
        if (!enabled) return null
        val clamped = clampKelvin(persistedKelvin)
        return clamped.takeUnless(::isIdentityKelvin)
    }

    /**
     * Normalized sRGB channel gains (1.0, g(K), b(K)) anchored to D65 = 6500K.
     * Strictly monotonic decreasing in G and B from 6500K down to 2700K with no discontinuity.
     */
    fun rgbGainsForKelvin(kelvin: Int): FloatArray {
        val clamped = clampKelvin(kelvin)
        if (clamped >= MAX_KELVIN) return floatArrayOf(1f, 1f, 1f)
        val raw = rawTannerHellandRgb(clamped.toDouble())
        val g = (raw[1] / D65_REFERENCE[1]).coerceIn(0.0, 1.0).toFloat()
        val b = (raw[2] / D65_REFERENCE[2]).coerceIn(0.0, 1.0).toFloat()
        return floatArrayOf(1f, g, b)
    }

    /**
     * Diagonal 4x5 Android color matrix with strictly zero translation offsets.
     * Guarantees #000000 remains #000000 (OLED true black fidelity) and alpha is unchanged.
     */
    fun matrixValuesForKelvin(kelvin: Int): FloatArray {
        if (isIdentityKelvin(kelvin)) return IDENTITY_MATRIX.copyOf()
        val gains = rgbGainsForKelvin(kelvin)
        return floatArrayOf(
            gains[0], 0f, 0f, 0f, 0f,
            0f, gains[1], 0f, 0f, 0f,
            0f, 0f, gains[2], 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Writes the 4x5 diagonal matrix directly into [out] (length >= 20) with zero allocation. */
    fun writeMatrixValuesForKelvin(kelvin: Int, out: FloatArray) {
        require(out.size >= 20) { "ColorMatrix array must have length >= 20" }
        out.fill(0f, 0, 20)
        if (isIdentityKelvin(kelvin)) {
            out[0] = 1f
            out[6] = 1f
            out[12] = 1f
            out[18] = 1f
            return
        }
        val clamped = clampKelvin(kelvin)
        val raw = rawTannerHellandRgb(clamped.toDouble())
        out[0] = 1f
        out[6] = (raw[1] / D65_REFERENCE[1]).coerceIn(0.0, 1.0).toFloat()
        out[12] = (raw[2] / D65_REFERENCE[2]).coerceIn(0.0, 1.0).toFloat()
        out[18] = 1f
    }

    fun matrixValuesForIntensity(intensity: Int): FloatArray =
        matrixValuesForKelvin(kelvinForIntensity(intensity))

    /** Opaque ARGB tint (0xFF_RR_GG_BB) equivalent under PorterDuff.Mode.MULTIPLY on opaque dst. */
    fun multiplyTintArgbForKelvin(kelvin: Int): Int {
        val gains = rgbGainsForKelvin(kelvin)
        val r = (gains[0] * 255f).roundToInt().coerceIn(0, 255)
        val g = (gains[1] * 255f).roundToInt().coerceIn(0, 255)
        val b = (gains[2] * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Exact software simulation of a 4x5 ColorMatrix on an ARGB pixel (0..255). */
    fun applyMatrixToArgb(argb: Int, matrix: FloatArray): Int {
        val a = ((argb ushr 24) and 0xFF).toFloat()
        val r = ((argb ushr 16) and 0xFF).toFloat()
        val g = ((argb ushr 8) and 0xFF).toFloat()
        val b = (argb and 0xFF).toFloat()

        fun channel(offset: Int): Int =
            (matrix[offset] * r +
                matrix[offset + 1] * g +
                matrix[offset + 2] * b +
                matrix[offset + 3] * a +
                matrix[offset + 4]).roundToInt().coerceIn(0, 255)

        val outR = channel(0)
        val outG = channel(5)
        val outB = channel(10)
        val outA = channel(15)
        return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
    }

    private fun rawTannerHellandRgb(kelvin: Double): DoubleArray {
        val t = kelvin / 100.0
        val r = if (t <= 66.0) {
            255.0
        } else {
            (329.698727446 * (t - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
        }
        val g = if (t <= 66.0) {
            (99.4708025861 * ln(t) - 161.1195681661).coerceIn(0.0, 255.0)
        } else {
            (288.1221695283 * (t - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
        }
        val b = when {
            t >= 66.0 -> 255.0
            t <= 19.0 -> 0.0
            else -> (138.5177312231 * ln(t - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
        }
        return doubleArrayOf(r, g, b)
    }
}

/**
 * In-memory live drag preview channel so dragging the Kelvin slider updates display color
 * temperature at 120Hz with zero SharedPreferences/DataStore I/O.
 * Persisted settings are written only on drag finish, preset tap, or reset.
 */
object EyeProtectionPreviewState {
    private val _previewKelvin = MutableStateFlow<Int?>(null)
    val previewKelvin: StateFlow<Int?> = _previewKelvin.asStateFlow()

    fun update(kelvin: Int?) {
        _previewKelvin.value = kelvin?.let(EyeCareColorTemp::clampKelvin)
    }

    fun update(kelvin: Float?) {
        _previewKelvin.value = kelvin?.let(EyeCareColorTemp::clampKelvin)
    }

    fun clear() {
        _previewKelvin.value = null
    }
}
