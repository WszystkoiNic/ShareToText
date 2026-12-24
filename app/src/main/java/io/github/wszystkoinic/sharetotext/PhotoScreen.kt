// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

private const val FADE_MS = 200
private const val REVEAL_MS = 900

/** How see-through the screen gets during a back gesture, before the finger lets go. */
private const val BACK_PEEK = 0.4f

/** The shared photo on a black screen, with buttons for its text once that is ready. [onCopy] returns whether it worked. */
@Composable
fun PhotoScreen(
    photo: ImageBitmap?,
    state: OcrState,
    selection: IntRange?,
    onSelect: (IntRange?) -> Unit,
    onCopy: (String) -> Boolean,
    onShare: (String) -> Unit,
    onClosed: () -> Unit,
) {
    val done = state as? OcrState.Done
    val shown = rememberProgress()
    val photoShown = rememberProgress()
    val reveal = rememberProgress()
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(FADE_MS)) }
    LaunchedEffect(photo != null) { if (photo != null) photoShown.animateTo(1f, tween(2 * FADE_MS, easing = LinearOutSlowInEasing)) }
    LaunchedEffect(done != null) { if (done != null) reveal.animateTo(1f, tween(REVEAL_MS)) }

    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        scope.launch {
            // Animations stand still while another app covers this one, but it has to close anyway.
            withTimeoutOrNull(2L * FADE_MS) { shown.animateTo(0f, tween(FADE_MS)) }
        }.invokeOnCompletion { onClosed() }
    }
    PredictiveBackHandler { gesture ->
        try {
            gesture.collect { shown.snapTo(1 - BACK_PEEK * it.progress) }
            close()
        } catch (e: CancellationException) {
            scope.launch { shown.animateTo(1f) }
            throw e
        }
    }
    BackHandler(enabled = selection != null) { onSelect(null) }

    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    val blur by animateDpAsState(if (sheetOpen) 16.dp else 0.dp)

    Scaffold(
        modifier = Modifier.drawBehind { drawRect(Color.Black, alpha = shown.value) },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            Controls(
                state = state,
                onCopyAll = { if (onCopy(it)) close() },
                onShowText = { sheetOpen = true },
                onShare = onShare,
                onClose = close,
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = shown.value }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 16.dp, vertical = 12.dp).wrapContentWidth(),
            )
        },
    ) { free ->
        photo?.let {
            PhotoView(
                photo = it,
                free = free,
                words = done?.words.orEmpty(),
                reveal = { reveal.value },
                selection = selection,
                onSelect = onSelect,
                onCopy = { text -> if (onCopy(text)) onSelect(null) },
                modifier = Modifier.fillMaxSize().blur(blur).graphicsLayer {
                    val progress = shown.value * photoShown.value
                    alpha = progress
                    scaleX = 0.92f + 0.08f * progress
                    scaleY = scaleX
                },
            )
        }
        Announcement(state, Modifier.padding(free))
    }
    if (sheetOpen && done != null) {
        TextSheet(
            text = done.text,
            onCopy = onCopy,
            onShare = onShare,
            onCopied = {
                sheetOpen = false
                close()
            },
            onDismissed = { sheetOpen = false },
        )
    }
}

/** Nothing to see: tells screen readers what is going on, also when no button changes. */
@Composable
private fun Announcement(state: OcrState, modifier: Modifier = Modifier) {
    val description = when (state) {
        OcrState.Loading -> stringResource(R.string.reading)
        is OcrState.Done -> stringResource(R.string.text_ready)
        is OcrState.Message -> stringResource(state.text)
    }
    Spacer(
        modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = description
        },
    )
}

/** From 0 to 1. Saved, so that rotating the phone does not play the animation again. */
@Composable
private fun rememberProgress(): Animatable<Float, AnimationVector1D> =
    rememberSaveable(saver = Saver({ it.value }, { Animatable(it) })) { Animatable(0f) }
