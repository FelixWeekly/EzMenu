package com.ezmenu.app.ui.components

import kotlin.math.roundToInt

/** Crop in clockwise-rotated image coordinates. The preview and the JPEG use the same pixels. */
internal data class PhotoCrop(
    val turns: Int = 0,
    val ratio: Float = 0f,
    val zoom: Float = 1f,
    val panX: Float = .5f,
    val panY: Float = .5f,
) {
    fun rotate() = copy(turns = (turns + 1) % 4, panX = 1f - panY, panY = panX)

    fun window(width: Int, height: Int): CropWindow {
        val w = if (turns % 2 == 0) width else height
        val h = if (turns % 2 == 0) height else width
        val aspect = if (ratio == 0f) w.toFloat() / h else ratio
        val cropW = (minOf(w.toFloat(), h * aspect) / zoom).roundToInt().coerceIn(1, w)
        val cropH = (minOf(h.toFloat(), w / aspect) / zoom).roundToInt().coerceIn(1, h)
        return CropWindow(
            (panX * (w - cropW)).roundToInt(), (panY * (h - cropH)).roundToInt(),
            cropW, cropH, w, h,
        )
    }

    /** Distances and the pinch anchor are fractions of the on-screen crop, independent of density. */
    fun transform(
        width: Int, height: Int, newZoom: Float, dx: Float = 0f, dy: Float = 0f,
        anchorX: Float = .5f, anchorY: Float = .5f,
    ): PhotoCrop {
        val before = window(width, height)
        val next = copy(zoom = newZoom.coerceIn(1f, MAX_ZOOM))
        val after = next.window(width, height)
        fun pan(value: Float, size: Int, old: Int, new: Int, delta: Float, anchor: Float): Float {
            if (size == new) return .5f
            val start = value * (size - old) + anchor * (old - new) - delta * new
            return (start / (size - new)).coerceIn(0f, 1f)
        }
        return next.copy(
            panX = pan(panX, before.imageWidth, before.width, after.width, dx, anchorX),
            panY = pan(panY, before.imageHeight, before.height, after.height, dy, anchorY),
        )
    }

    companion object { const val MAX_ZOOM = 4f }
}

internal data class CropWindow(
    val left: Int, val top: Int, val width: Int, val height: Int,
    val imageWidth: Int, val imageHeight: Int,
)
