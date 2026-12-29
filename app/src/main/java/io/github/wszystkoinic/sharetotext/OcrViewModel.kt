// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer

sealed interface OcrState {
    data object Loading : OcrState
    class Done(val words: List<Word>) : OcrState {
        val text = words.joinToText()
    }
    data class Message(@param:StringRes val text: Int) : OcrState
}

/** An image that is ready to be shown. [onWhite] tells that it would be invisible on the black screen. */
class Photo(val bitmap: Bitmap, val onWhite: Boolean) {
    val image = bitmap.asImageBitmap()
}

/** Opens and reads one image. Survives rotation, and stops working when the photo is closed. */
class OcrViewModel(context: Context, uri: Uri?) : ViewModel() {
    /** Ready long before the text is. Never recycled by hand, because the screen and the OCR use it at the same time. */
    var photo: Photo? by mutableStateOf(null)
        private set

    var state: OcrState by mutableStateOf(OcrState.Loading)
        private set

    /** The corners of what look like lines of text. Known well before the text, so that the wait for it feels shorter. */
    var found: List<FloatArray> by mutableStateOf(emptyList())
        private set

    var selection: ClosedRange<Caret>? by mutableStateOf(null)

    private val appContext = context.applicationContext
    private val cancelFlag = ByteBuffer.allocateDirect(1)

    init {
        // Everything off the main thread, which is busy with the first frames of the screen at that time.
        viewModelScope.launch(Dispatchers.IO) {
            val cores = coreCapacities()
            // Before the photo, so that both are ready at about the same time.
            val engine = NativeOcr.start(appContext.assets, findThreadCount(cores), threadCount(cores), isMemoryShort())
            try {
                val opened = open(uri)
                photo = opened
                if (opened == null) {
                    state = OcrState.Message(R.string.error_image)
                    return@launch
                }
                oneAtATime.withLock {
                    // Nothing above notices that the photo has been closed in the meantime.
                    ensureActive()
                    state = read(engine, opened)
                }
            } finally {
                // Last, because it takes a moment and the text is already there.
                NativeOcr.stop(engine)
                NativeOcr.freeMemory()
            }
        }
    }

    override fun onCleared() {
        cancelFlag.put(0, 1)
    }

    // Decoding an image from an unknown app can fail in many ways, none of which may crash this one.
    // Only the type of the error is logged: messages may contain file names.
    private fun open(uri: Uri?): Photo? =
        try {
            uri?.let { loadImage(appContext.contentResolver, it) }?.let { Photo(it, it.hasAlpha() && NativeOcr.needsWhite(it)) }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot open the image: ${e.javaClass.name}")
            null
        } catch (_: OutOfMemoryError) {
            null
        }

    private fun read(engine: Long, photo: Photo): OcrState =
        try {
            val lines = NativeOcr.recognize(engine, photo.bitmap, photo.onWhite, cancelFlag) { corners ->
                found = List(corners.size / 8) { corners.copyOfRange(8 * it, 8 * it + 8) }
            }
            when {
                lines == null -> OcrState.Loading
                lines.isEmpty() -> OcrState.Message(R.string.no_text)
                else -> OcrState.Done(layOutWords(lines.asList()))
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Cannot read the text: ${e.javaClass.name}")
            OcrState.Message(R.string.error_ocr)
        } catch (_: OutOfMemoryError) {
            OcrState.Message(R.string.error_ocr)
        }

    /** Whether the memory that reading a big photo takes could make the system close other apps, or this one. */
    private fun isMemoryShort(): Boolean {
        val memory = ActivityManager.MemoryInfo()
        appContext.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return memory.availMem - memory.threshold < COMFORTABLE_MEMORY
    }

    private companion object {
        const val TAG = "ShareToText"

        // A photo left with the Home button may still be read when the next one is shared. Reading several at once
        // takes so much memory that the system closes the app.
        val oneAtATime = Mutex()

        // Twice what a 12 megapixel photo needs.
        const val COMFORTABLE_MEMORY = 1_000_000_000L
    }
}
