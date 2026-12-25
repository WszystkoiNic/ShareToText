// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Part of the screen the sheet may cover, so that the photo stays visible. */
private const val MAX_HEIGHT = 0.8f

/** All of the text without the photo. [onCopied] is called after the sheet has closed itself, like [onDismissed]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextSheet(
    text: String,
    onCopy: (String) -> Boolean,
    onShare: (String) -> Unit,
    onCopied: () -> Unit,
    onDismissed: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        // No half-open state: it would hide the buttons below the text.
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    fun hideThen(action: () -> Unit) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { action() }
    }

    ModalBottomSheet(onDismissRequest = onDismissed, sheetState = sheetState) {
        val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() * MAX_HEIGHT }
        Column(Modifier.heightIn(max = maxHeight).padding(horizontal = 24.dp)) {
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Column { Paragraphs(text, onCopy) }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = { hideThen(onDismissed) }) { Text(stringResource(R.string.close)) }
                FilledTonalButton(onClick = { onShare(text) }) { Text(stringResource(R.string.share)) }
                Button(onClick = { if (onCopy(text)) hideThen(onCopied) }) { Text(stringResource(R.string.copy_all)) }
            }
        }
    }
}

/** One Text each: selecting a part of the text does not work with a screen reader, but copying a paragraph does. */
@Composable
private fun Paragraphs(text: String, onCopy: (String) -> Boolean) {
    val copy = stringResource(R.string.copy)
    val paragraphs = remember(text) { text.split(PARAGRAPH_BREAK) }
    paragraphs.forEachIndexed { i, paragraph ->
        Text(
            // A selection that spans several Texts puts one line break between them, so the other one has to be in here.
            text = if (i < paragraphs.lastIndex) paragraph + "\n" else paragraph,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().semantics {
                customActions = listOf(CustomAccessibilityAction(copy) { onCopy(paragraph) })
            },
        )
    }
}
