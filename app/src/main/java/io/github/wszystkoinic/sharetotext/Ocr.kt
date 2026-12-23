// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.res.AssetManager
import android.graphics.Bitmap
import java.nio.ByteBuffer

/**
 * One line of text and where it is in the image.
 *
 * [corners] holds x, y of the top left, top right, bottom right and bottom left corner in reading direction,
 * so it also describes tilted and vertical lines.
 */
class OcrLine(val text: String, val corners: FloatArray)

internal object NativeOcr {
    init {
        System.loadLibrary("ocr")
    }

    /**
     * Blocks until the image is read. [bitmap] must be a software ARGB_8888 bitmap. Setting the first byte
     * of the direct buffer [cancelFlag] from another thread stops the work early, the result is null then.
     */
    external fun recognize(
        bitmap: Bitmap,
        assets: AssetManager,
        threads: Int,
        cancelFlag: ByteBuffer,
    ): Array<OcrLine>?
}
