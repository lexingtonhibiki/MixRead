package io.mixread.reader.view

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Zero-allocation flat-slot per-page cache:
 * - API 29+: [RenderNode] display-list recording (vector-crisp, minimal VRAM, 120Hz composite),
 *   isolated inside [Api29RenderNodeHelper] so ART on API 26-28 never touches `RenderNode`.
 * - API 26-28: reusable mutable ARGB_8888 [Bitmap] pool.
 *
 * Cache lookups compare primitive/reference slot fields directly — strictly zero objects allocated
 * on every `onDraw` cache hit.
 */
internal class PageRenderCache(private val maxEntries: Int = 6) {

    private class Slot {
        var occupied: Boolean = false
        var chapterKey: String = ""
        var chapterIndex: Int = -1
        var pageIndex: Int = -1
        var contentRevision: Long = Long.MIN_VALUE
        var styleHash: Int = 0
        var widthPx: Int = 0
        var heightPx: Int = 0
        var lastUsedTick: Long = 0L
        var renderNode: Any? = null // android.graphics.RenderNode on API 29+
        var bitmap: Bitmap? = null

        fun matches(
            chapterKey: String,
            chapterIndex: Int,
            pageIndex: Int,
            contentRevision: Long,
            styleHash: Int,
            widthPx: Int,
            heightPx: Int,
        ): Boolean = occupied &&
            this.chapterIndex == chapterIndex &&
            this.pageIndex == pageIndex &&
            this.contentRevision == contentRevision &&
            this.styleHash == styleHash &&
            this.widthPx == widthPx &&
            this.heightPx == heightPx &&
            this.chapterKey == chapterKey

        fun clearSurface() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Api29RenderNodeHelper.discard(renderNode)
            }
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
            bitmap = null
            occupied = false
            chapterKey = ""
            chapterIndex = -1
            pageIndex = -1
        }
    }

    private val slots: Array<Slot> = Array(maxEntries.coerceAtLeast(3)) { Slot() }
    private var tick: Long = 0L
    private var lastStyleHash: Int = 0
    private var lastWidthPx: Int = 0
    private var lastHeightPx: Int = 0
    private var lastContentRevision: Long = Long.MIN_VALUE

    /**
     * Invalidates all cached pages whenever style, viewport dimensions, or content revision change.
     */
    fun ensureEpoch(styleHash: Int, widthPx: Int, heightPx: Int, contentRevision: Long) {
        if (lastStyleHash != styleHash ||
            lastWidthPx != widthPx ||
            lastHeightPx != heightPx ||
            lastContentRevision != contentRevision
        ) {
            clear()
            lastStyleHash = styleHash
            lastWidthPx = widthPx
            lastHeightPx = heightPx
            lastContentRevision = contentRevision
        }
    }

    /**
     * Draws the cached page surface into [targetCanvas], invoking [recordPage] only on miss.
     * Strictly zero allocations on hit.
     */
    fun drawPage(
        targetCanvas: Canvas,
        chapterKey: String,
        chapterIndex: Int,
        pageIndex: Int,
        contentRevision: Long,
        styleHash: Int,
        widthPx: Int,
        heightPx: Int,
        recordPage: (Canvas) -> Unit,
    ): Boolean {
        if (widthPx <= 0 || heightPx <= 0) return false
        tick++
        val hit = findMatchingSlot(chapterKey, chapterIndex, pageIndex, contentRevision, styleHash, widthPx, heightPx)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && targetCanvas.isHardwareAccelerated) {
            drawWithRenderNode(targetCanvas, hit, chapterKey, chapterIndex, pageIndex, contentRevision, styleHash, widthPx, heightPx, recordPage)
        } else {
            drawWithBitmap(targetCanvas, hit, chapterKey, chapterIndex, pageIndex, contentRevision, styleHash, widthPx, heightPx, recordPage)
        }
    }

    fun clear() {
        for (i in slots.indices) {
            slots[i].clearSurface()
        }
    }

    private fun findMatchingSlot(
        chapterKey: String,
        chapterIndex: Int,
        pageIndex: Int,
        contentRevision: Long,
        styleHash: Int,
        widthPx: Int,
        heightPx: Int,
    ): Slot? {
        for (i in slots.indices) {
            val s = slots[i]
            if (s.matches(chapterKey, chapterIndex, pageIndex, contentRevision, styleHash, widthPx, heightPx)) {
                return s
            }
        }
        return null
    }

    private fun acquireSlot(): Slot {
        for (i in slots.indices) {
            if (!slots[i].occupied) return slots[i]
        }
        var lru = slots[0]
        for (i in 1 until slots.size) {
            if (slots[i].lastUsedTick < lru.lastUsedTick) {
                lru = slots[i]
            }
        }
        return lru
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun drawWithRenderNode(
        targetCanvas: Canvas,
        hit: Slot?,
        chapterKey: String,
        chapterIndex: Int,
        pageIndex: Int,
        contentRevision: Long,
        styleHash: Int,
        widthPx: Int,
        heightPx: Int,
        recordPage: (Canvas) -> Unit,
    ): Boolean {
        val slot = hit ?: acquireSlot()
        val needsRecord = hit == null || slot.renderNode == null ||
            !Api29RenderNodeHelper.hasDisplayList(slot.renderNode) ||
            slot.widthPx != widthPx || slot.heightPx != heightPx
        if (needsRecord) {
            val oldBmp = slot.bitmap
            if (oldBmp != null && !oldBmp.isRecycled) {
                oldBmp.recycle()
                slot.bitmap = null
            }
            slot.renderNode = Api29RenderNodeHelper.record(slot.renderNode, widthPx, heightPx, recordPage)
            slot.occupied = true
            slot.chapterKey = chapterKey
            slot.chapterIndex = chapterIndex
            slot.pageIndex = pageIndex
            slot.contentRevision = contentRevision
            slot.styleHash = styleHash
            slot.widthPx = widthPx
            slot.heightPx = heightPx
        }
        slot.lastUsedTick = tick
        Api29RenderNodeHelper.draw(targetCanvas, slot.renderNode)
        return true
    }

    private fun drawWithBitmap(
        targetCanvas: Canvas,
        hit: Slot?,
        chapterKey: String,
        chapterIndex: Int,
        pageIndex: Int,
        contentRevision: Long,
        styleHash: Int,
        widthPx: Int,
        heightPx: Int,
        recordPage: (Canvas) -> Unit,
    ): Boolean {
        val slot = hit ?: acquireSlot()
        var bmp = slot.bitmap
        val needsRecord = hit == null || bmp == null || bmp.isRecycled ||
            bmp.width != widthPx || bmp.height != heightPx || !bmp.isMutable
        if (needsRecord) {
            if (bmp == null || bmp.isRecycled || bmp.width != widthPx || bmp.height != heightPx || !bmp.isMutable) {
                if (bmp != null && !bmp.isRecycled) {
                    bmp.recycle()
                }
                bmp = try {
                    Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                } catch (_: OutOfMemoryError) {
                    slot.clearSurface()
                    return false
                }
                slot.bitmap = bmp
            } else {
                bmp.eraseColor(0)
            }
            val offCanvas = Canvas(bmp)
            recordPage(offCanvas)
            slot.occupied = true
            slot.chapterKey = chapterKey
            slot.chapterIndex = chapterIndex
            slot.pageIndex = pageIndex
            slot.contentRevision = contentRevision
            slot.styleHash = styleHash
            slot.widthPx = widthPx
            slot.heightPx = heightPx
        }
        slot.lastUsedTick = tick
        targetCanvas.drawBitmap(bmp!!, 0f, 0f, null)
        return true
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private object Api29RenderNodeHelper {
        fun hasDisplayList(node: Any?): Boolean = (node as? RenderNode)?.hasDisplayList() == true

        fun discard(node: Any?) {
            (node as? RenderNode)?.discardDisplayList()
        }

        fun record(existing: Any?, widthPx: Int, heightPx: Int, recordPage: (Canvas) -> Unit): Any {
            val node = (existing as? RenderNode) ?: RenderNode("MixReadPage")
            node.setPosition(0, 0, widthPx, heightPx)
            val rec = node.beginRecording(widthPx, heightPx)
            try {
                recordPage(rec)
            } finally {
                node.endRecording()
            }
            return node
        }

        fun draw(canvas: Canvas, node: Any?) {
            val rn = node as? RenderNode ?: return
            canvas.drawRenderNode(rn)
        }
    }
}
