// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.os.TransactionTooLargeException
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/** The whole app: opened from the share menu with an image, shows it with its text ready to be selected. */
class ShareActivity : ComponentActivity() {
    private val viewModel: OcrViewModel by viewModels {
        viewModelFactory { initializer { OcrViewModel(this@ShareActivity, sharedImage()) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen is black in the light theme too.
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            AppTheme {
                PhotoScreen(
                    photo = viewModel.photo,
                    state = viewModel.state,
                    selection = viewModel.selection,
                    onSelect = { viewModel.selection = it },
                    onCopy = ::copy,
                    onShare = { share(it) },
                    onClosed = ::finish,
                )
            }
        }
    }

    private fun sharedImage(): Uri? =
        try {
            // The replacement for this deprecated method can crash on Android 13.
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
        } catch (_: RuntimeException) {
            // Any app can send an intent whose extras cannot be unpacked here.
            null
        }

    private fun copy(text: String): Boolean = unlessTooLong {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
        // Newer versions of Android confirm it themselves.
        if (Build.VERSION.SDK_INT < 33) showToast(R.string.copied)
    }

    private fun share(text: String): Boolean = unlessTooLong {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }

    /** Android cannot pass more than about a megabyte to another app and throws an exception. Returns false then. */
    private fun unlessTooLong(send: () -> Unit): Boolean =
        try {
            send()
            true
        } catch (e: RuntimeException) {
            if (e.cause !is TransactionTooLargeException) throw e
            showToast(R.string.too_long)
            false
        }

    private fun showToast(@StringRes text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
