// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/** The whole app: opened from the share menu with an image, shows its text in a sheet over the previous app. */
class ShareActivity : ComponentActivity() {
    private val viewModel: OcrViewModel by viewModels {
        viewModelFactory { initializer { OcrViewModel(this@ShareActivity, sharedImage()) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        setContent {
            AppTheme {
                OcrSheet(state = viewModel.state, onCopy = ::copy, onShare = ::share, onDismissed = ::finish)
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

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
        // Newer versions of Android confirm it themselves.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }
}
