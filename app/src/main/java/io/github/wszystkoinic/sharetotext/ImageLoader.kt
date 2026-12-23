// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.IOException
import kotlin.math.sqrt

/** 24 megapixels take 96 MB. A 12 Mpx photo fits, and a very long screenshot keeps readable text. */
private const val MAX_PIXELS = 24_000_000L

/** Decodes a shared image upright (ImageDecoder applies EXIF rotation itself), scaled down if it is huge. */
@Throws(IOException::class)
fun loadImage(resolver: ContentResolver, uri: Uri): Bitmap {
    // The image comes from another app, so it never gets to point at a file path.
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException("not a content uri")
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        // Native code reads the pixels directly.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        val (width, height) = fitPixels(info.size.width, info.size.height, MAX_PIXELS)
        if (width != info.size.width || height != info.size.height) decoder.setTargetSize(width, height)
    }
    if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
    // HDR images decode to 10 or 16 bits per channel.
    val converted = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: throw IOException("cannot convert pixels")
    bitmap.recycle()
    return converted
}

/** Largest size with the same proportions that has at most [maxPixels] pixels. */
internal fun fitPixels(width: Int, height: Int, maxPixels: Long): Pair<Int, Int> {
    val pixels = width.toLong() * height
    if (pixels <= maxPixels) return width to height
    val scale = sqrt(maxPixels.toDouble() / pixels)
    // One side of an extremely narrow image would round to zero. It becomes one, and the other side has to fit the limit.
    val w = (width * scale).toLong().coerceIn(1, maxPixels)
    val h = (height * scale).toLong().coerceIn(1, maxPixels)
    return w.toInt() to h.toInt()
}
