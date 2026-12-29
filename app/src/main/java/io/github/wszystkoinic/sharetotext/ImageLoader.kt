// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.sqrt

/** 24 megapixels take 96 MB. A 12 Mpx photo fits, and a very long screenshot keeps readable text. */
private const val MAX_PIXELS = 24_000_000L

/**
 * More than any phone camera has. A file of a few hundred kilobytes can claim to be thousands of megapixels big,
 * and decoding cannot be stopped once it has started, not even by closing the app.
 */
private const val MAX_SOURCE_PIXELS = 250_000_000L

/** Only JPEG files can be decoded in a low resolution without going through every pixel first. */
private const val HAS_QUICK_COPY = "image/jpeg"

/** Smaller images are decoded in no time. For bigger ones, those of some files take hundreds of megabytes on the way. */
private val QUICK_COPY_PIXELS = 5_000_000L..64_000_000L

/** How many times narrower and lower the quick copy is. JPEG files store blocks of 8 x 8 pixels, so 2, 4 and 8 are quick. */
private const val QUICK_COPY_SAMPLE = 4

/** What is known about an image long before its pixels: the [size] it has in the file, and if [loadQuickCopy] makes sense. */
class ImageHeader(val size: Size, val hasQuickCopy: Boolean)

/**
 * Decodes a shared image upright (ImageDecoder applies EXIF rotation itself), scaled down if it is huge. [onHeader] is
 * called long before the pixels are there, unless the image is refused.
 */
@Throws(IOException::class)
fun loadImage(resolver: ContentResolver, uri: Uri, onHeader: (ImageHeader) -> Unit): Bitmap {
    // The image comes from another app, so it never gets to point at a file path.
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException("not a content uri")
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        // Native code reads the pixels directly.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // Phone cameras save in Display P3. Converting that takes longer than decoding, and it reads just as well.
        if (info.colorSpace != ColorSpace.get(ColorSpace.Named.DISPLAY_P3)) {
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        val (width, height) = info.size.width to info.size.height
        val pixels = width.toLong() * height
        if (pixels > MAX_SOURCE_PIXELS) throw IOException("too many pixels")
        onHeader(ImageHeader(info.size, info.mimeType == HAS_QUICK_COPY && pixels in QUICK_COPY_PIXELS))
        if (pixels > 2 * MAX_PIXELS) {
            // Skips pixels while decoding, so the full size never has to fit in memory.
            decoder.setTargetSampleSize(sampleSize(pixels, MAX_PIXELS))
        } else if (pixels > MAX_PIXELS) {
            // Sharper, but decodes at full size first.
            val (targetWidth, targetHeight) = fitPixels(width, height, MAX_PIXELS)
            decoder.setTargetSize(targetWidth, targetHeight)
        }
    }
    // Without smaller copies of the pixels, small print looks jagged when the whole photo is on the screen.
    if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap.apply { setHasMipMap(true) }
    // HDR images decode to 10 or 16 bits per channel.
    val converted = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: throw IOException("cannot convert pixels")
    bitmap.recycle()
    return converted.apply { setHasMipMap(true) }
}

/** A small copy of an image that [loadImage] has accepted, ready long before the image itself. */
@Throws(IOException::class)
fun loadQuickCopy(resolver: ContentResolver, uri: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize(QUICK_COPY_SAMPLE)
    }

/** Smallest n for which keeping every n-th pixel in both directions leaves at most [maxPixels]. */
internal fun sampleSize(pixels: Long, maxPixels: Long): Int = ceil(sqrt(pixels.toDouble() / maxPixels)).toInt()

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
