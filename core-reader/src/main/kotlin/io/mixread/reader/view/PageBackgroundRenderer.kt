package io.mixread.reader.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.IOException

/**
 * Renders solid colors, OLED pure black (#FF000000), or an optional bundled image asset
 * (falling back cleanly to solid color when absent or unreadable) with strictly zero
 * allocations on the `onDraw` hot path.
 */
internal class PageBackgroundRenderer(private val context: Context) {
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val srcRect = Rect()
    private val dstRect = RectF()

    private var cachedAssetPath: String? = null
    private var cachedBitmap: Bitmap? = null
    private var cachedTargetWidth: Int = 0
    private var cachedTargetHeight: Int = 0
    private var loadFailedForPath: String? = null

    /**
     * Ensures the requested optional background asset is decoded (sampled to target viewport size).
     * Never called per-frame with a new asset unless background settings actually changed.
     */
    fun prepare(assetPath: String?, targetWidth: Int, targetHeight: Int) {
        val normalized = assetPath?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == null) {
            clearTexture()
            return
        }
        val safeW = targetWidth.coerceAtLeast(1)
        val safeH = targetHeight.coerceAtLeast(1)
        if (cachedAssetPath == normalized && cachedBitmap != null && !cachedBitmap!!.isRecycled &&
            safeW <= cachedTargetWidth && safeH <= cachedTargetHeight
        ) {
            return
        }
        if (loadFailedForPath == normalized) return

        val resolvedPath = if (normalized.contains('/')) normalized else "bg/$normalized"
        val decoded = decodeSampledAsset(resolvedPath, safeW, safeH)
        if (decoded == null) {
            clearTexture()
            loadFailedForPath = normalized
            return
        }
        clearTexture()
        cachedAssetPath = normalized
        cachedBitmap = decoded
        cachedTargetWidth = maxOf(safeW, decoded.width)
        cachedTargetHeight = maxOf(safeH, decoded.height)
        loadFailedForPath = null
    }

    /**
     * Draws the background filling `(0, 0, width, height)`. Strictly zero allocations.
     */
    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        backgroundColorArgb: Int,
        isOledBlack: Boolean,
        hasAssetBackground: Boolean,
    ) {
        if (isOledBlack) {
            canvas.drawColor(0xFF000000.toInt())
            return
        }
        val bmp = if (hasAssetBackground) cachedBitmap else null
        if (bmp != null && !bmp.isRecycled) {
            val bw = bmp.width
            val bh = bmp.height
            if (bw > 0 && bh > 0 && width > 0f && height > 0f) {
                // Center-crop fill so paper grain never stretches unevenly.
                val srcAspect = bw.toFloat() / bh.toFloat()
                val dstAspect = width / height
                if (srcAspect > dstAspect) {
                    val cropW = (bh * dstAspect).toInt().coerceIn(1, bw)
                    val left = (bw - cropW) / 2
                    srcRect.set(left, 0, left + cropW, bh)
                } else {
                    val cropH = (bw / dstAspect).toInt().coerceIn(1, bh)
                    val top = (bh - cropH) / 2
                    srcRect.set(0, top, bw, top + cropH)
                }
                dstRect.set(0f, 0f, width, height)
                canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
                return
            }
        }
        canvas.drawColor(backgroundColorArgb)
    }

    fun release() {
        clearTexture()
        loadFailedForPath = null
    }

    private fun clearTexture() {
        val old = cachedBitmap
        cachedBitmap = null
        cachedAssetPath = null
        cachedTargetWidth = 0
        cachedTargetHeight = 0
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
    }

    private fun decodeSampledAsset(assetPath: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(assetPath).use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var inSampleSize = 1
            while (
                (bounds.outWidth / (inSampleSize * 2)) >= reqWidth &&
                (bounds.outHeight / (inSampleSize * 2)) >= reqHeight
            ) {
                inSampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.RGB_565 // Opaque paper textures save 50% VRAM
                inScaled = false
            }
            context.assets.open(assetPath).use { input ->
                BitmapFactory.decodeStream(input, null, opts)
            }
        } catch (_: IOException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
