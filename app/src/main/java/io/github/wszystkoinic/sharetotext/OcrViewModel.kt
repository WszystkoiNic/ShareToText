// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

sealed interface OcrState {
    data object Loading : OcrState
    data class Done(val text: String) : OcrState
    data class Message(@param:StringRes val text: Int) : OcrState
}

/** Reads one image. Survives rotation, and stops working when the sheet is closed. */
class OcrViewModel(context: Context, uri: Uri?) : ViewModel() {
    var state: OcrState by mutableStateOf(OcrState.Loading)
        private set

    private val appContext = context.applicationContext
    private val cancelFlag = ByteBuffer.allocateDirect(1)

    init {
        viewModelScope.launch {
            state = withContext(Dispatchers.Default) { read(uri) }
        }
    }

    override fun onCleared() {
        cancelFlag.put(0, 1)
    }

    // Decoding an image from an unknown app can fail in many ways, none of which may crash the sheet.
    // Only the type of the error is logged: messages may contain file names.
    private fun read(uri: Uri?): OcrState {
        val bitmap = try {
            loadImage(appContext.contentResolver, uri ?: return OcrState.Message(R.string.error_image))
        } catch (e: Exception) {
            Log.w(TAG, "Cannot open the image: ${e.javaClass.name}")
            return OcrState.Message(R.string.error_image)
        } catch (_: OutOfMemoryError) {
            return OcrState.Message(R.string.error_image)
        }
        return try {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS)
            val lines = NativeOcr.recognize(bitmap, appContext.assets, threads, cancelFlag)
            when {
                lines == null -> OcrState.Loading
                lines.isEmpty() -> OcrState.Message(R.string.no_text)
                else -> OcrState.Done(joinLines(lines.asList()))
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Cannot read the text: ${e.javaClass.name}")
            OcrState.Message(R.string.error_ocr)
        } catch (_: OutOfMemoryError) {
            OcrState.Message(R.string.error_ocr)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val TAG = "ShareToText"

        // Phones have a few fast cores, waiting for the slow ones does not pay off.
        const val MAX_THREADS = 4
    }
}
