// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import kotlin.math.atan2

val HANDLE_RADIUS = 11.dp

/** How far from the center of a handle a finger still grabs it. */
private val HANDLE_REACH = 24.dp

/**
 * One end of a selection on the screen: a drop that hangs from the text, turned like the text by [angle] radians.
 * [middle] is the point of the text between the selected and the other characters.
 */
class Handle(val isStart: Boolean, val middle: Offset, val center: Offset, val angle: Float)

/** Where the handle of a selection is. [selected] must not be empty. */
fun Density.handle(isStart: Boolean, selected: List<Word>, placement: Placement, screen: Size): Handle {
    val corners = if (isStart) selected.first().corners else selected.last().corners
    fun corner(i: Int) = Offset(corners[2 * i], corners[2 * i + 1]) * placement.scale + Offset(placement.x, placement.y)
    val top = corner(if (isStart) 0 else 1)
    val bottom = corner(if (isStart) 3 else 2)
    val radius = HANDLE_RADIUS.toPx()
    val down = (bottom - top).withLength(radius)
    // The text goes to the right when its letters stand upright. Its own width is no help, it can be zero.
    val along = Offset(down.y, -down.x)
    val center = bottom + (bottom - top) * TEXT_MARGIN + down + if (isStart) -along else along
    // Text often starts at the very edge of the screen, where the handle would hang outside.
    val isTextVisible = bottom.x in 0f..screen.width && bottom.y in 0f..screen.height
    return Handle(
        isStart = isStart,
        middle = (top + bottom) / 2f,
        center = if (isTextVisible) center.keepInside(screen, radius) else center,
        angle = atan2(along.y, along.x),
    )
}

/** The handles at the start and at the end of a selection. [selected] must not be empty. */
fun Density.handles(selected: List<Word>, placement: Placement, screen: Size): List<Handle> =
    listOf(true, false).map { handle(isStart = it, selected, placement, screen) }

/** The handle that a finger at [point] grabs, if any. */
fun Density.handleAt(point: Offset, selected: List<Word>, placement: Placement, screen: Size): Handle? =
    handles(selected, placement, screen)
        .minBy { (it.center - point).getDistance() }
        .takeIf { (it.center - point).getDistance() <= HANDLE_REACH.toPx() }

/** Draws a handle. Touches are handled by the photo below, because the handle moves away from under the finger. */
@Composable
fun SelectionHandle(color: Color, handle: Density.() -> Handle) = Spacer(
    Modifier.layout { measurable, constraints ->
        val size = (HANDLE_REACH * 2).roundToPx()
        val area = measurable.measure(Constraints.fixed(size, size))
        layout(constraints.maxWidth, constraints.maxHeight) {
            area.place((handle().center - Offset(size / 2f, size / 2f)).round())
        }
    }.systemGestureExclusion().drawBehind {
        val current = handle()
        val radius = HANDLE_RADIUS.toPx()
        rotateRad(current.angle) {
            drawCircle(color, radius)
            // The square corner points at the text.
            drawRect(color, center - Offset(if (current.isStart) 0f else radius, radius), Size(radius, radius))
        }
    },
)

private fun Offset.keepInside(screen: Size, distance: Float) = Offset(
    x.coerceIn(distance, maxOf(distance, screen.width - distance)),
    y.coerceIn(distance, maxOf(distance, screen.height - distance)),
)
