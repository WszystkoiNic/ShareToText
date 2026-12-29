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
     * Starts loading what is needed to read one image and returns at once. The result is for [recognize], and [stop] has to
     * be called with it in the end. [assets] must be those of the application, which are never closed. [width] and [height]
     * are about those of the image, only the speed depends on them.
     */
    external fun start(
        assets: AssetManager,
        width: Int,
        height: Int,
        findThreads: Int,
        tilesAtOnce: Int,
        readThreads: Int,
        saveMemory: Boolean,
    ): Long

    /** Frees everything that [start] took. */
    external fun stop(engine: Long)

    /** Whether [glance] is worth calling for the image that [start] was told about: not without cores and memory to spare. */
    external fun canGlance(engine: Long): Boolean

    /**
     * Blocks for a moment to find the bigger text, while [recognize] is still searching for all of it on another thread. Takes
     * the same image or a smaller copy. The result is like that of [FoundListener], in pixels of [bitmap], and null if
     * something went wrong.
     */
    external fun glance(engine: Long, bitmap: Bitmap, onWhite: Boolean, cancelFlag: ByteBuffer): FloatArray?

    /**
     * Blocks until the image is read. Works once for each [engine]. [bitmap] must be a software ARGB_8888 bitmap. [onWhite] tells what is behind its
     * transparent parts: white, or black like the screen. Setting the first byte of the direct buffer [cancelFlag] from
     * another thread stops the work early, the result is null then. [listener] is called on this thread, halfway through.
     */
    external fun recognize(
        engine: Long,
        bitmap: Bitmap,
        onWhite: Boolean,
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

/** The photo and the loading animation are drawn while the text is being found, and have to share the cores with it. */
private const val CORES_FOR_SCREEN = 2

/** How many threads find the text. With all cores in use, every step of it would wait for the one that also draws the screen. */
fun findThreadCount(capacities: List<Int>): Int =
    if (capacities.isEmpty()) DEFAULT_THREADS else threadCount(capacities).coerceAtMost((capacities.size - CORES_FOR_SCREEN).coerceAtLeast(1))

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

/** Twice what a 12 megapixel photo needs when one part of it is searched after the other. */
private const val COMFORTABLE_MEMORY = 1_000_000_000L

/** Twice what each further part takes that is searched at the same time. */
private const val MEMORY_PER_TILE = 450_000_000L

/** Big images have more parts than this only when they are very long. */
private const val MAX_TILES_AT_ONCE = 3

/** Whether the memory that reading a big photo takes could make the system close other apps, or this one. */
fun isMemoryShort(spare: Long): Boolean = spare < COMFORTABLE_MEMORY

/** In how many parts of a big image the text may be searched at the same time, given how many bytes of memory are to [spare]. */
fun tilesAtOnce(spare: Long): Int =
    (1 + (spare - COMFORTABLE_MEMORY) / MEMORY_PER_TILE).coerceIn(1, MAX_TILES_AT_ONCE.toLong()).toInt()
