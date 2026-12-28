// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.res.AssetManager
import android.graphics.Bitmap
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * One line of text and where it is in the image.
 *
 * [corners] holds x, y of the top left, top right, bottom right and bottom left corner in reading direction,
 * so it also describes tilted and vertical lines. [positions] holds the middle of each char of [text] along the line,
 * from 0 (left edge) to 1 (right edge).
 */
class OcrLine(val text: String, val corners: FloatArray, val positions: FloatArray)

/** Hears where in the image there seems to be text: 8 numbers for each line, in the order of [OcrLine.corners]. */
fun interface FoundListener {
    fun onFound(corners: FloatArray)
}

internal object NativeOcr {
    init {
        System.loadLibrary("ocr")
    }

    /**
     * Whether the image is dark and transparent around its content, like a black logo without a background.
     * [bitmap] must be a software ARGB_8888 bitmap.
     */
    external fun needsWhite(bitmap: Bitmap): Boolean

    /**
     * Blocks until the image is read. [bitmap] must be a software ARGB_8888 bitmap. [onWhite] tells what is behind its
     * transparent parts: white, or black like the screen. Setting the first byte of the direct buffer [cancelFlag] from
     * another thread stops the work early, the result is null then. [listener] is called on this thread, halfway through.
     */
    external fun recognize(
        bitmap: Bitmap,
        assets: AssetManager,
        onWhite: Boolean,
        threads: Int,
        saveMemory: Boolean,
        cancelFlag: ByteBuffer,
        listener: FoundListener,
    ): Array<OcrLine>?

    /** Gives back what [recognize] used. Otherwise hundreds of megabytes stay taken for as long as the photo is open. */
    external fun freeMemory()
}

/** Used where the speed of the cores is unknown: most phones have about this many fast ones. */
private const val DEFAULT_THREADS = 4

/** Speed of each processor core as the system rates it, or nothing if it does not tell. */
fun coreCapacities(): List<Int> =
    try {
        List(Runtime.getRuntime().availableProcessors()) {
            File("/sys/devices/system/cpu/cpu$it/cpu_capacity").readText().trim().toInt()
        }
    } catch (_: IOException) {
        emptyList()
    } catch (_: NumberFormatException) {
        emptyList()
    }

/**
 * How many threads read an image fastest. Slow cores are not always worth using: finding the text splits the work
 * evenly, so there the slowest core sets the pace. Reading the lines does not, each core takes the next one when free.
 */
fun threadCount(capacities: List<Int>): Int {
    if (capacities.isEmpty() || capacities.any { it <= 0 }) return DEFAULT_THREADS
    val fastestFirst = capacities.sortedDescending()
    return (1..fastestFirst.size).minBy { threads ->
        1.0 / (threads * fastestFirst[threads - 1]) + 1.0 / fastestFirst.take(threads).sum()
    }
}
