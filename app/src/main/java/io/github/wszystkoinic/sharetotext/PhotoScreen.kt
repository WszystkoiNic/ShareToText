// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

private const val FADE_MS = 200
private const val REVEAL_MS = 900

/** How see-through the screen gets during a back gesture, before the finger lets go. */
private const val BACK_PEEK = 0.4f

/**
 * The shared photo on a black screen, with buttons for its text once that is ready. Until then [found] tells where it is.
 * [onCopy] returns whether it worked.
 */
@Composable
fun PhotoScreen(
    photo: Photo?,
    state: OcrState,
    found: List<FloatArray>,
    selection: ClosedRange<Caret>?,
    onSelect: (ClosedRange<Caret>?) -> Unit,
    onCopy: (String) -> Boolean,
    onShare: (String) -> Unit,
    onClosed: () -> Unit,
) {
    val done = state as? OcrState.Done
    val shown = rememberProgress()
    val photoShown = rememberProgress()
    val reveal = rememberProgress()
    // The same shapes before and after reading, apart from what a glance at the photo has missed.
    val lines = remember(done, found) { done?.words?.outlines() ?: found }
    // What looked like text may turn out to be none.
    val isMistake = state is OcrState.Message || (lines.isEmpty() && reveal.value > 0)
    val lit = animateFloatAsState(if (isMistake) 0f else 1f)
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(FADE_MS)) }
    LaunchedEffect(photo != null) { if (photo != null) photoShown.animateTo(1f, tween(2 * FADE_MS, easing = LinearOutSlowInEasing)) }
    LaunchedEffect(lines.isNotEmpty()) { if (lines.isNotEmpty()) reveal.animateTo(1f, tween(REVEAL_MS)) }

    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val close: () -> Unit = {
        // A second tap would stop the animation of the first one.
        if (!closing) {
            closing = true
            scope.launch {
                // Animations stand still while another app covers this one, but it has to close anyway.
                withTimeoutOrNull(2L * FADE_MS) { shown.animateTo(0f, tween(FADE_MS)) }
            }.invokeOnCompletion { onClosed() }
        }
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
    val blur = animateDpAsState(if (sheetOpen) 16.dp else 0.dp)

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
                lines = lines,
                words = done?.words.orEmpty(),
                isReading = state is OcrState.Loading,
                reveal = { reveal.value },
                lit = { lit.value },
                selection = selection,
                onSelect = onSelect,
                onCopy = { text -> if (onCopy(text)) onSelect(null) },
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val progress = shown.value * photoShown.value
                    alpha = progress
                    scaleX = 0.92f + 0.08f * progress
                    scaleY = scaleX
                    // Read here and not with Modifier.blur, so that only the drawing is repeated for every frame.
                    val radius = blur.value.toPx()
                    renderEffect = if (radius > 0) BlurEffect(radius, radius, TileMode.Clamp) else null
                    clip = true
                },
            )
        }
    }
    if (sheetOpen && done != null) {
        // Unlike the photo, the sheet has a background of its own, so it follows the theme of the phone.
        AppTheme {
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
}

/** From 0 to 1. Saved, so that rotating the phone does not play the animation again. */
@Composable
private fun rememberProgress(): Animatable<Float, AnimationVector1D> =
    rememberSaveable(saver = Saver({ it.value }, { Animatable(it) })) { Animatable(0f) }
