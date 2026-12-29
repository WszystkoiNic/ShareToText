// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException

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
    val found: List<FloatArray>
        get() = exact ?: glimpsed

    // Two states rather than one: they are set on different threads, and the rough one may come last.
    private var glimpsed: List<FloatArray> by mutableStateOf(emptyList())
    private var exact: List<FloatArray>? by mutableStateOf(null)

    var selection: ClosedRange<Caret>? by mutableStateOf(null)

    private val appContext = context.applicationContext
    private val cancelFlag = ByteBuffer.allocateDirect(1)

    init {
        // Everything off the main thread, which is busy with the first frames of the screen at that time.
        viewModelScope.launch(Dispatchers.IO) {
            val headerRead = CompletableDeferred<ImageHeader?>()
            val opening = async {
                open(uri, headerRead::complete).also {
                    photo = it
                    headerRead.complete(null) // for an image that is broken, otherwise it is known already
                }
            }
            val header = headerRead.await()
            if (header == null) {
                state = OcrState.Message(R.string.error_image)
                return@launch
            }
            // While the photo is still being decoded, so that both are ready at about the same time.
            val engine = startEngine(header.size)
            try {
                // Ends when the glance has ended too, because both use the engine.
                coroutineScope {
                    if (NativeOcr.canGlance(engine)) launch { glance(engine, uri.takeIf { header.hasQuickCopy }, opening) }
                    val opened = opening.await()
                    if (opened == null) {
                        state = OcrState.Message(R.string.error_image)
                    } else {
                        oneAtATime.withLock {
                            // Nothing above notices that the photo has been closed in the meantime.
                            ensureActive()
                            state = read(engine, opened)
                        }
                    }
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
    private fun open(uri: Uri?, onHeader: (ImageHeader) -> Unit): Photo? =
        try {
            uri?.let { loadImage(appContext.contentResolver, it, onHeader) }?.let { Photo(it, it.hasAlpha() && NativeOcr.needsWhite(it)) }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot open the image: ${e.javaClass.name}")
            null
        } catch (_: OutOfMemoryError) {
            null
        }

    private fun read(engine: Long, photo: Photo): OcrState =
        try {
            val lines = NativeOcr.recognize(engine, photo.bitmap, photo.onWhite, cancelFlag) { corners ->
                exact = corners.toLines()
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

    /**
     * Lights up the bigger text while the rest is still being searched for. With [quickCopyOf] that begins before the photo is
     * ready. Only an extra, so nothing happens when it fails.
     */
    private suspend fun glance(engine: Long, quickCopyOf: Uri?, opening: Deferred<Photo?>) {
        try {
            val copy = quickCopyOf?.let { loadQuickCopy(appContext.contentResolver, it) }
            val corners = if (copy != null) {
                NativeOcr.glance(engine, copy, onWhite = false, cancelFlag)
            } else {
                opening.await()?.let { NativeOcr.glance(engine, it.bitmap, it.onWhite, cancelFlag) }
            }
            val photo = opening.await()?.bitmap
            if (corners == null || photo == null) return
            if (copy != null) {
                val (scaleX, scaleY) = photo.width.toFloat() / copy.width to photo.height.toFloat() / copy.height
                for (i in corners.indices) corners[i] *= if (i % 2 == 0) scaleX else scaleY
            }
            glimpsed = corners.toLines()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No glance: ${e.javaClass.name}")
        } catch (_: OutOfMemoryError) {
            Log.w(TAG, "No glance: out of memory")
        }
    }

    private fun FloatArray.toLines(): List<FloatArray> = List(size / 8) { copyOfRange(8 * it, 8 * it + 8) }

    private fun startEngine(size: Size): Long {
        val cores = coreCapacities()
        val memory = ActivityManager.MemoryInfo()
        appContext.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val spare = memory.availMem - memory.threshold
        return NativeOcr.start(
            appContext.assets,
            size.width,
            size.height,
            findThreadCount(cores),
            tilesAtOnce(spare),
            threadCount(cores),
            isMemoryShort(spare),
        )
    }

    private companion object {
        const val TAG = "ShareToText"

        // A photo left with the Home button may still be read when the next one is shared. Reading several at once
        // takes so much memory that the system closes the app.
        val oneAtATime = Mutex()
    }
}
