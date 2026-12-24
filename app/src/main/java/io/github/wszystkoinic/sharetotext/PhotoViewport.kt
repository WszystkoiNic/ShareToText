// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

/** How far in small images can be enlarged, in screen pixels per image pixel. */
private const val MAX_PIXEL_SIZE = 3f

/** Any image can be enlarged at least this many times. */
private const val MIN_ZOOM_RANGE = 4f

/** How much a double tap enlarges a photo, at least. */
private const val DOUBLE_TAP_ZOOM = 2.5f

/** Where the photo is on the screen: a point of the image lands at `point * scale + offset`. */
data class Placement(val scale: Float, val x: Float, val y: Float) {
    fun toImageX(screenX: Float) = (screenX - x) / scale
    fun toImageY(screenY: Float) = (screenY - y) / scale
}

/** Keeps a photo inside the part of the screen that is free of bars and buttons, given by its edges in pixels. */
data class PhotoViewport(
    val imageWidth: Int,
    val imageHeight: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    // In a tiny split-screen window the buttons may leave no free space at all.
    private val fitScale = minOf(maxOf(right - left, 1f) / imageWidth, maxOf(bottom - top, 1f) / imageHeight)
    private val maxScale = maxOf(fitScale * MIN_ZOOM_RANGE, MAX_PIXEL_SIZE)

    // Long screenshots fill the width of the screen, so that they can be read by scrolling.
    private val readingScale =
        maxOf(fitScale * DOUBLE_TAP_ZOOM, (right - left) / imageWidth, (bottom - top) / imageHeight).coerceAtMost(maxScale)

    /** The whole photo, centered. */
    val fit: Placement = settle(fitScale, 0f, 0f)

    /** Moves by [panX], [panY] and zooms so that the point of the image under the fingers stays under them. */
    fun transform(from: Placement, focusX: Float, focusY: Float, panX: Float, panY: Float, zoom: Float): Placement {
        val scale = (from.scale * zoom).coerceIn(fitScale, maxScale)
        return settle(
            scale,
            focusX + panX - from.toImageX(focusX) * scale,
            focusY + panY - from.toImageY(focusY) * scale,
        )
    }

    /** The zoom that takes a photo of this [scale] closer, or back to its full view if it is enlarged already. */
    fun doubleTapZoom(scale: Float): Float = (if (scale > fitScale * 1.01f) fitScale else readingScale) / scale

    private fun settle(scale: Float, x: Float, y: Float) =
        Placement(scale, settle(x, imageWidth * scale, left, right), settle(y, imageHeight * scale, top, bottom))

    /** Centers what fits, and leaves no empty space at the edges of what does not. */
    private fun settle(offset: Float, length: Float, start: Float, end: Float): Float =
        if (length <= end - start) (start + end - length) / 2 else offset.coerceIn(end - length, start)
}
