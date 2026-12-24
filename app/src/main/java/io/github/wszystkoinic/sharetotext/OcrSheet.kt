// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch
import java.util.function.Consumer

private const val BLUR_RADIUS_DP = 24

/** Part of the screen the sheet may cover, so that the previous app stays visible. */
private const val MAX_HEIGHT = 0.8f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrSheet(state: OcrState, onCopy: (String) -> Unit, onShare: (String) -> Unit, onDismissed: () -> Unit) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        // No half-open state: it would hide the buttons below the text.
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismissed() } }
    val blurred = blurBehind(sheetState)

    ModalBottomSheet(
        onDismissRequest = onDismissed,
        sheetState = sheetState,
        scrimColor = BottomSheetDefaults.ScrimColor.let { if (blurred) it.copy(alpha = it.alpha / 2) else it },
    ) {
        val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() * MAX_HEIGHT }
        Column(Modifier.heightIn(max = maxHeight).padding(horizontal = 24.dp)) {
            Box(Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }) {
                when (state) {
                    OcrState.Loading -> Loading()
                    is OcrState.Message -> Message(stringResource(state.text))
                    is OcrState.Done -> RecognizedText(state.text)
                }
            }
            val text = (state as? OcrState.Done)?.text
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = close) { Text(stringResource(R.string.close)) }
                FilledTonalButton(onClick = { text?.let(onShare) }, enabled = text != null) {
                    Text(stringResource(R.string.share))
                }
                Button(
                    onClick = {
                        text?.let(onCopy)
                        close()
                    },
                    enabled = text != null,
                ) {
                    Text(stringResource(R.string.copy))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Loading() {
    val description = stringResource(R.string.reading)
    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        LoadingIndicator(Modifier.semantics { contentDescription = description })
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
    )
}

@Composable
private fun RecognizedText(text: String) {
    SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
        Text(text = text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
    }
}

/** Blurs the app behind the sheet while it is open. Returns false where the system has blur turned off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun blurBehind(sheetState: SheetState): Boolean {
    val window = LocalActivity.current?.window ?: return false
    var enabled by remember { mutableStateOf(window.windowManager.isCrossWindowBlurEnabled) }
    DisposableEffect(window) {
        // Changes while the sheet is open, for example with battery saver.
        val listener = Consumer<Boolean> { enabled = it }
        window.windowManager.addCrossWindowBlurEnabledListener(listener)
        onDispose { window.windowManager.removeCrossWindowBlurEnabledListener(listener) }
    }
    LaunchedEffect(window) {
        // The window starts blurred, so this waits for the sheet to open before following it.
        snapshotFlow { sheetState.targetValue }.dropWhile { it == SheetValue.Hidden }
            .collect { window.setBlurBehind(it != SheetValue.Hidden) }
    }
    return enabled
}

/**
 * Has to be called before the window is shown: blur that is changed during the opening animation sometimes never
 * appears. The system fades it in and out itself.
 */
fun Window.setBlurBehind(blurred: Boolean) {
    addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
    attributes = attributes.apply {
        blurBehindRadius = if (blurred) (BLUR_RADIUS_DP * context.resources.displayMetrics.density).toInt() else 0
    }
}
