// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.magnifier
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.pow
import kotlin.math.roundToInt

/** How much darker the photo gets around its text. */
private val DIM = Color.Black.copy(alpha = 0.45f)
private val SHINE = Color.White.copy(alpha = 0.55f)

/** Width of the light that sweeps over the photo, as a part of its diagonal. */
private const val SHINE_WIDTH = 0.35f

/** How long it takes until the lights of a glance have given way to those of the full search. */
private const val LIGHTS_CHANGE_MS = 300

/** Space around a line of text, as a part of its height. */
const val TEXT_MARGIN = 0.12f

/** How often a finger that holds text checks whether it has been read. */
private const val WORDS_CHECK_MS = 50L

/** How far from a word a long press still selects it. */
private val REACH = 16.dp

/** How much the letters under a dragged handle are enlarged. */
private const val MAGNIFIER_ZOOM = 2f

/** How far apart the two taps of a double tap may be. */
private val DOUBLE_TAP_REACH = 48.dp

/**
 * The photo with its [lines] of text lit up, fitted into the space that [free] leaves. The [words] in them can be selected,
 * they come later if [isReading]. [reveal] goes from 0 to 1 while the light sweeps over the photo, [lit] is 0 with no lights.
 */
@Composable
fun PhotoView(
    photo: Photo,
    free: PaddingValues,
    lines: List<FloatArray>,
    words: List<Word>,
    isReading: Boolean,
    reveal: () -> Float,
    lit: () -> Float,
    selection: ClosedRange<Caret>?,
    onSelect: (ClosedRange<Caret>?) -> Unit,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) = BoxWithConstraints(modifier) {
    val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val area = Size(photo.image.width.toFloat(), photo.image.height.toFloat())
    val viewport = with(LocalDensity.current) {
        val direction = LocalLayoutDirection.current
        PhotoViewport(
            imageWidth = photo.image.width,
            imageHeight = photo.image.height,
            left = free.calculateLeftPadding(direction).toPx(),
            top = free.calculateTopPadding().toPx(),
            right = constraints.maxWidth - free.calculateRightPadding(direction).toPx(),
            bottom = constraints.maxHeight - free.calculateBottomPadding().toPx(),
        )
    }
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Offset>()
    val position = remember(viewport) { PhotoPosition(viewport, scope, decay) }
    val haptic = LocalHapticFeedback.current
    // Not keys of pointerInput: a finger that is moving the photo must not lose it when the text appears.
    val currentLines by rememberUpdatedState(lines)
    val currentWords by rememberUpdatedState(words)
    val stillReading by rememberUpdatedState(isReading)
    val currentSelection by rememberUpdatedState(selection)
    val currentOnSelect by rememberUpdatedState(onSelect)
    var selecting by remember { mutableStateOf(false) }
    var magnified by remember { mutableStateOf(Offset.Unspecified) }
    val lights = remember { Lights(lines) }
    LaunchedEffect(Unit) { snapshotFlow { currentLines }.drop(1).collect(lights::changeTo) }
    val selected = remember(words, selection) { selection?.let(words::within).orEmpty() }
    val selectedShapes = remember(selected) { selected.outlines().map(::roundedPath) }
    // Halfway between the dark and the light shade of the theme color, which stands out on dark and on light photos.
    val handleColor = with(MaterialTheme.colorScheme) { lerp(primary, inversePrimary, 0.5f) }
    val selectionColor = handleColor.copy(alpha = 0.4f)
    val description = stringResource(R.string.photo)

    Canvas(
        Modifier.fillMaxSize().semantics { contentDescription = description }
            .magnifier(sourceCenter = { magnified }, zoom = MAGNIFIER_ZOOM).pointerInput(position, screen) {
            var lastTap: PointerInputChange? = null
            awaitEachGesture {
                val down = awaitFirstDown()
                position.stopFling()
                val before = currentSelection
                val handle = before?.let { handleAt(down.position, currentWords.within(it), position.placement, screen) }
                if (handle != null) {
                    position.stop()
                    selecting = true
                    try {
                        dragHandle(down.id, down.position, handle, before, position, currentWords) { changed, isStart ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnSelect(changed)
                            magnified = handle(isStart, currentWords.within(changed), position.placement, screen).middle
                        }
                    } finally {
                        selecting = false
                        magnified = Offset.Unspecified
                    }
                    return@awaitEachGesture
                }
                var moved = awaitMoveOrUp(down.position, viewConfiguration.longPressTimeoutMillis)
                // The text looks ready before it is. Whoever holds it already gets the word as soon as it has been read.
                while (moved == null && stillReading) moved = awaitMoveOrUp(down.position, WORDS_CHECK_MS)
                val isTap = moved != null && moved.changes.none { it.pressed }
                if (!isTap) position.stop()
                val word = if (moved == null) position.wordAt(down.position, currentWords, REACH.toPx()) else null
                if (word != null) {
                    selecting = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnSelect(currentWords.wholeWords(word, word))
                    try {
                        extendSelection(down.id, down.position, word, position, currentWords) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnSelect(it)
                        }
                    } finally {
                        selecting = false
                    }
                } else if (moved != null && isTap) {
                    if (!moved.isCancelled()) {
                        currentOnSelect(null)
                        val isDouble = lastTap?.let { isDoubleTap(it, down) } == true
                        if (isDouble) position.toggleZoom(down.position)
                        // The third of three quick taps does not zoom back.
                        lastTap = if (isDouble) null else moved.changes.first()
                    }
                } else {
                    moveAndZoom(moved, position)
                }
            }
        },
    ) {
        onImage(position.placement) {
            if (photo.onWhite) drawRect(Color.White, size = area)
            drawImage(photo.image)
        }
    }
    if (lights.areOn) {
        // A layer of its own, so that the text can be cut out of the darkness without cutting the photo.
        val layer = Modifier.graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
            alpha = lit()
        }
        Canvas(Modifier.fillMaxSize().then(layer)) {
            onImage(position.placement) {
                val diagonal = Offset(area.width, area.height)
                val start = diagonal * (reveal() * (1 + SHINE_WIDTH) - SHINE_WIDTH)
                val end = start + diagonal * SHINE_WIDTH
                if (reveal() < 1) {
                    drawRect(Brush.linearGradient(listOf(DIM, Color.Transparent), start, end), size = area)
                } else {
                    drawRect(DIM, size = area)
                }
                lights.forEach { shape, brightness -> drawPath(shape, Color.Black, brightness, blendMode = BlendMode.DstOut) }
                selectedShapes.forEach { drawPath(it, selectionColor) }
                if (reveal() < 1) {
                    val shine = listOf(Color.Transparent, SHINE, Color.Transparent)
                    drawRect(Brush.linearGradient(shine, start, end), size = area)
                }
            }
        }
    }
    if (selected.isNotEmpty()) {
        SelectionHandle(handleColor) { handle(isStart = true, selected, position.placement, screen) }
        SelectionHandle(handleColor) { handle(isStart = false, selected, position.placement, screen) }
        if (!selecting) {
            Button(
                onClick = { onCopy(selected.joinToText()) },
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
                modifier = Modifier.nextTo(selected, viewport, screen) { position.placement },
            ) {
                Text(stringResource(R.string.copy))
            }
        }
    }
}

/** The outlines of the text that is lit up. More and better ones take over without a flicker where both are. */
@Stable
private class Lights(lines: List<FloatArray>) {
    private var current by mutableStateOf(lines.map(::roundedPath))
    private var next by mutableStateOf(emptyList<Path>())
    private val change = Animatable(0f)

    val areOn get() = current.isNotEmpty()

    /** Without any [lines] the old ones stay, because it is the whole layer that fades out then. */
    suspend fun changeTo(lines: List<FloatArray>) {
        if (lines.isEmpty()) return
        val shapes = lines.map(::roundedPath)
        // The very first ones are uncovered by the light that sweeps over the photo.
        if (areOn) {
            change.snapTo(0f)
            next = shapes
            change.animateTo(1f, tween(LIGHTS_CHANGE_MS, easing = LinearEasing))
        }
        current = shapes
        next = emptyList()
    }

    /** The new ones get bright first and the old ones go dark after that. At the same time, the text in both would dim. */
    fun forEach(draw: (Path, brightness: Float) -> Unit) {
        val progress = if (next.isEmpty()) 0f else 2 * change.value
        next.forEach { draw(it, progress.coerceAtMost(1f)) }
        current.forEach { draw(it, (2 - progress).coerceAtMost(1f)) }
    }
}

/** Where the photo is now, and the animation that may still be moving it. */
@Stable
private class PhotoPosition(
    private val viewport: PhotoViewport,
    private val scope: CoroutineScope,
    private val decay: DecayAnimationSpec<Offset>,
) {
    var placement by mutableStateOf(viewport.fit)
        private set
    private var fling: Job? = null
    private var zoom: Job? = null

    fun transform(focus: Offset, pan: Offset, zoom: Float) {
        placement = viewport.transform(placement, focus.x, focus.y, pan.x, pan.y, zoom)
    }

    fun fling(velocity: Velocity) {
        fling = scope.launch(FullLength) {
            var last = Offset.Zero
            AnimationState(Offset.VectorConverter, Offset.Zero, Offset(velocity.x, velocity.y)).animateDecay(decay) {
                transform(Offset.Zero, value - last, 1f)
                last = value
            }
        }
    }

    fun toggleZoom(point: Offset) {
        stop()
        val start = placement
        val factor = viewport.doubleTapZoom(start.scale)
        zoom = scope.launch {
            animate(0f, 1f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { progress, _ ->
                placement = viewport.transform(start, point.x, point.y, 0f, 0f, factor.pow(progress))
            }
        }
    }

    /** For any touch: a photo that was thrown stops under the finger, but one more tap must not leave a zoom half done. */
    fun stopFling() {
        fling?.cancel()
    }

    fun stop() {
        fling?.cancel()
        zoom?.cancel()
    }

    fun wordAt(point: Offset, words: List<Word>, reach: Float = Float.MAX_VALUE): Int? =
        words.nearest(placement.toImageX(point.x), placement.toImageY(point.y), reach / placement.scale)

    fun caretAt(point: Offset, words: List<Word>): Caret = words.caretAt(placement.toImageX(point.x), placement.toImageY(point.y))
}

/** With animations turned off in the settings a photo that was thrown would jump to its end. Lists scroll on there too. */
private object FullLength : MotionDurationScale {
    override val scaleFactor = 1f
}

/** Null if one finger stayed where it was. Otherwise the event that ended the wait: it moved, went up, or a second one came. */
private suspend fun AwaitPointerEventScope.awaitMoveOrUp(start: Offset, millis: Long): PointerEvent? =
    withTimeoutOrNull(millis) {
        var event: PointerEvent
        do {
            event = awaitPointerEvent()
            val finger = event.changes.singleOrNull()
        } while (finger != null && finger.pressed && (finger.position - start).getDistance() < viewConfiguration.touchSlop)
        event
    }

/** Whether a touch comes right after the finger went [up] nearby. */
private fun AwaitPointerEventScope.isDoubleTap(up: PointerInputChange, down: PointerInputChange): Boolean =
    down.uptimeMillis - up.uptimeMillis < viewConfiguration.doubleTapTimeoutMillis &&
        (down.position - up.position).getDistance() < DOUBLE_TAP_REACH.toPx()

/** Whether the system took the touch over, for example for a back swipe. Compose reports that as fingers going up. */
private fun PointerEvent.isCancelled() = changes.any { it.isConsumed }

private suspend fun AwaitPointerEventScope.extendSelection(
    finger: PointerId,
    start: Offset,
    firstWord: Int,
    position: PhotoPosition,
    words: List<Word>,
    onChange: (ClosedRange<Caret>) -> Unit,
) {
    var lastWord = firstWord
    follow(finger, start) { point ->
        val word = position.wordAt(point, words) ?: return@follow
        if (word != lastWord) onChange(words.wholeWords(firstWord, word))
        lastWord = word
    }
}

/** Moves one end of the [selection] while the other one stays. Tells also whether the moved end is the start now. */
private suspend fun AwaitPointerEventScope.dragHandle(
    finger: PointerId,
    start: Offset,
    handle: Handle,
    selection: ClosedRange<Caret>,
    position: PhotoPosition,
    words: List<Word>,
    onChange: (ClosedRange<Caret>, isStart: Boolean) -> Unit,
) {
    val fixed = if (handle.isStart) selection.endInclusive else selection.start
    var last = selection
    var grip: Offset? = null
    follow(finger, start) { point ->
        // The finger holds the drop below the text, not the text itself.
        val fromFinger = grip ?: (handle.middle - point).also { grip = it }
        val caret = position.caretAt(point + fromFinger, words)
        val changed = minOf(fixed, caret)..maxOf(fixed, caret)
        if (changed != last && words.within(changed).isNotEmpty()) {
            onChange(changed, caret < fixed)
            last = changed
        }
    }
}

/** Reports where a finger goes until it is lifted. One that only trembles must not change anything. */
private suspend fun AwaitPointerEventScope.follow(finger: PointerId, start: Offset, onMove: (Offset) -> Unit) {
    var moved = false
    while (true) {
        val change = awaitPointerEvent().changes.find { it.id == finger } ?: return
        change.consume()
        if (!change.pressed) return
        moved = moved || (change.position - start).getDistance() > viewConfiguration.touchSlop
        if (moved) onMove(change.position)
    }
}

private suspend fun AwaitPointerEventScope.moveAndZoom(first: PointerEvent?, position: PhotoPosition) {
    val tracker = VelocityTracker()
    var event = first ?: awaitPointerEvent()
    while (event.changes.any { it.pressed }) {
        val focus = event.calculateCentroid(useCurrent = false)
        if (focus != Offset.Unspecified) position.transform(focus, event.calculatePan(), event.calculateZoom())
        // The speed of a pinch means nothing, only a single finger throws the photo.
        event.changes.singleOrNull()?.let(tracker::addPointerInputChange) ?: tracker.resetTracking()
        event.changes.forEach { it.consume() }
        event = awaitPointerEvent()
    }
    if (event.isCancelled()) return
    event.changes.singleOrNull()?.let(tracker::addPointerInputChange)
    val limit = viewConfiguration.maximumFlingVelocity
    position.fling(tracker.calculateVelocity(Velocity(limit, limit)))
}

/** Draws in the coordinates of the image. */
private fun DrawScope.onImage(placement: Placement, draw: DrawScope.() -> Unit) = withTransform(
    {
        translate(placement.x, placement.y)
        scale(placement.scale, placement.scale, Offset.Zero)
    },
    draw,
)

/** The outline of a line, slightly larger than the text: the detector cuts close and misses the accents of "Ś". */
private fun roundedPath(corners: FloatArray) = Path().apply {
    val quad = List(4) { Offset(corners[2 * it], corners[2 * it + 1]) }
    val height = (quad[3] - quad[0]).getDistance()
    val along = (quad[1] - quad[0]).withLength(TEXT_MARGIN * height)
    val down = (quad[3] - quad[0]).withLength(TEXT_MARGIN * height)
    val points = listOf(quad[0] - along - down, quad[1] + along - down, quad[2] + along + down, quad[3] - along + down)
    val radius = 0.2f * minOf((points[1] - points[0]).getDistance(), (points[3] - points[0]).getDistance())
    points.forEachIndexed { i, corner ->
        val before = corner + (points[(i + 3) % 4] - corner).withLength(radius)
        val after = corner + (points[(i + 1) % 4] - corner).withLength(radius)
        if (i == 0) moveTo(before.x, before.y) else lineTo(before.x, before.y)
        quadraticTo(corner.x, corner.y, after.x, after.y)
    }
    close()
}

/** The same direction with another length. Stays zero if it has none. */
fun Offset.withLength(length: Float): Offset = getDistance().let { if (it > 0) this * (length / it) else this }

/** Places a button above the selected words and their handles, or below them when there is no space above. */
private fun Modifier.nextTo(words: List<Word>, viewport: PhotoViewport, screen: Size, placement: () -> Placement): Modifier {
    // The box around the words in the image. Calculated once, because the button follows a moving photo.
    val (xs, ys) = List(2) { axis -> words.flatMap { word -> List(4) { word.corners[2 * it + axis] } } }
    val (left, right) = xs.min() to xs.max()
    val (top, bottom) = ys.min() to ys.max()
    return layout { measurable, constraints ->
        val button = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val (scale, x, y) = placement()
            val radius = HANDLE_RADIUS.toPx()
            val drops = handles(words, placement(), screen).map { it.center.y }
            val gap = 12.dp.toPx()
            val above = minOf(top * scale + y, drops.min() - radius) - gap - button.height
            val below = maxOf(bottom * scale + y, drops.max() + radius) + gap
            val buttonX = (left + right) / 2 * scale + x - button.width / 2f
            val buttonY = if (above >= viewport.top) above else below
            button.place(
                buttonX.coerceIn(viewport.left, maxOf(viewport.left, viewport.right - button.width)).roundToInt(),
                buttonY.coerceIn(viewport.top, maxOf(viewport.top, viewport.bottom - button.height)).roundToInt(),
            )
        }
    }
}
