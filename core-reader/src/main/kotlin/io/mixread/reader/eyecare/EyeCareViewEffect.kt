package io.mixread.reader.eyecare

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RenderEffect
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.WeakHashMap

/**
 * Hardware-accelerated View color-temperature eye-care effect:
 * - API 31+: [View.setRenderEffect] with [RenderEffect.createColorFilterEffect] (zero offscreen layer rebuilds).
 * - API 26-30: [View.LAYER_TYPE_HARDWARE] + [PorterDuff.Mode.MULTIPLY] paint filter.
 * - Neutral 6500K / disabled: clears effect / layer paint to `null` for strictly zero overhead.
 *
 * Also exposes [currentEffectiveKelvin] and [isNightQuietActive] so the 30-minute review tracker
 * and speech engine can automatically hush into late-night quiet summary mode when <= 3500K.
 */
object EyeCareViewEffect {
    private val _persistedState = MutableStateFlow(PersistedState(enabled = false, kelvin = EyeCareColorTemp.MAX_KELVIN))
    val persistedState: StateFlow<PersistedState> = _persistedState.asStateFlow()

    @Volatile
    private var cachedFilterKelvin: Int = -1

    @Volatile
    private var cachedApi31Effect: RenderEffect? = null

    @Volatile
    private var cachedLegacyTintArgb: Int = 0

    @Volatile
    private var cachedLegacyPaint: Paint? = null

    data class PersistedState(
        val enabled: Boolean,
        val kelvin: Int,
    )

    /** Records the persisted eye-care config (call when prefs load or commit). */
    fun updatePersistedKelvin(enabled: Boolean, kelvin: Int) {
        val clamped = EyeCareColorTemp.clampKelvin(kelvin)
        _persistedState.value = PersistedState(enabled = enabled, kelvin = clamped)
    }

    /** Convenience overload when caller stores intensity [0..100]. */
    fun updatePersistedIntensity(enabled: Boolean, intensity: Int) {
        updatePersistedKelvin(enabled, EyeCareColorTemp.kelvinForIntensity(intensity))
    }

    /**
     * Returns the currently effective display Kelvin (preview overrides persisted state),
     * or `null` when eye-care filtering is off or neutral 6500K.
     */
    fun currentEffectiveKelvin(): Int? {
        val state = _persistedState.value
        return EyeCareColorTemp.resolveEffectiveKelvinFromKelvin(
            enabled = state.enabled,
            persistedKelvin = state.kelvin,
            previewKelvin = EyeProtectionPreviewState.previewKelvin.value,
        )
    }

    /** Returns `true` when the active effective color temperature is at or below 3500K. */
    fun isNightQuietActive(): Boolean = EyeCareColorTemp.isNightQuietKelvin(currentEffectiveKelvin())

    /**
     * Applies the active color temperature from [persistedState] + [EyeProtectionPreviewState]
     * to [view]. Safe to call on every frame during slider drag.
     */
    fun applyCurrent(view: View): Int? {
        val effective = currentEffectiveKelvin()
        apply(view, effective)
        return effective
    }

    /**
     * Applies a specific persisted `(enabled, kelvin)` combined with live preview to [view].
     * Also updates [persistedState] so [currentEffectiveKelvin] stays coherent.
     */
    fun applyFromKelvin(
        view: View,
        enabled: Boolean,
        kelvin: Int,
        previewKelvin: Int? = EyeProtectionPreviewState.previewKelvin.value,
    ): Int? {
        val clamped = EyeCareColorTemp.clampKelvin(kelvin)
        _persistedState.value = PersistedState(enabled = enabled, kelvin = clamped)
        val effective = EyeCareColorTemp.resolveEffectiveKelvinFromKelvin(enabled, clamped, previewKelvin)
        apply(view, effective)
        return effective
    }

    /**
     * Applies a concrete effective [kelvin] (or `null` / `>= 6500K` to disable with zero overhead).
     */
    fun apply(view: View, kelvin: Int?) {
        val effective = kelvin?.let(EyeCareColorTemp::clampKelvin)?.takeUnless(EyeCareColorTemp::isIdentityKelvin)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            applyApi31(view, effective)
        } else {
            applyLegacy(view, effective)
        }
    }

    /** Clears any color-temperature effect and restores zero-overhead layer state. */
    fun clear(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Api31RenderEffectHelper.clear(view)
        } else {
            if (view.layerType != View.LAYER_TYPE_NONE) {
                view.setLayerType(View.LAYER_TYPE_NONE, null)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyApi31(view: View, effectiveKelvin: Int?) {
        if (effectiveKelvin == null) {
            Api31RenderEffectHelper.clear(view)
            return
        }
        val effect = getOrCreateApi31Effect(effectiveKelvin)
        Api31RenderEffectHelper.apply(view, effect)
    }

    private fun applyLegacy(view: View, effectiveKelvin: Int?) {
        if (effectiveKelvin == null) {
            if (view.layerType != View.LAYER_TYPE_NONE) {
                view.setLayerType(View.LAYER_TYPE_NONE, null)
            }
            return
        }
        val paint = getOrCreateLegacyPaint(effectiveKelvin)
        // Re-applying setLayerType with the same Paint instance is cheap; Android skips recreation
        // if hardware layer is already active and invalidates only when filter changed.
        view.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    @Synchronized
    private fun getOrCreateApi31Effect(kelvin: Int): RenderEffect {
        val existing = cachedApi31Effect
        if (cachedFilterKelvin == kelvin && existing != null) {
            return existing
        }
        val effect = Api31RenderEffectHelper.createEffect(EyeCareColorTemp.matrixValuesForKelvin(kelvin))
        cachedFilterKelvin = kelvin
        cachedApi31Effect = effect
        return effect
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31RenderEffectHelper {
        private val appliedEffects = WeakHashMap<View, RenderEffect>()

        fun createEffect(matrixValues: FloatArray): RenderEffect {
            val matrix = ColorMatrix(matrixValues)
            return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
        }

        fun apply(view: View, effect: RenderEffect) {
            val previous = synchronized(appliedEffects) { appliedEffects[view] }
            if (previous !== effect) {
                view.setRenderEffect(effect)
                synchronized(appliedEffects) { appliedEffects[view] = effect }
            }
        }

        fun clear(view: View) {
            val removed = synchronized(appliedEffects) { appliedEffects.remove(view) }
            if (removed != null) {
                view.setRenderEffect(null)
            }
        }
    }

    @Synchronized
    private fun getOrCreateLegacyPaint(kelvin: Int): Paint {
        val tint = EyeCareColorTemp.multiplyTintArgbForKelvin(kelvin)
        val existing = cachedLegacyPaint
        if (cachedLegacyTintArgb == tint && existing != null) {
            return existing
        }
        val paint = Paint().apply {
            colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.MULTIPLY)
        }
        cachedLegacyTintArgb = tint
        cachedLegacyPaint = paint
        return paint
    }
}
