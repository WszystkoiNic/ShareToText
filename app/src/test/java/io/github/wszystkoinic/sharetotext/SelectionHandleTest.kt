// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionHandleTest {
    private val density = Density(1f)
    private val screen = Size(1000f, 2000f)
    private val radius = with(density) { HANDLE_RADIUS.toPx() }

    private fun word(vararg corners: Float) = layOutWords(listOf(OcrLine("ab", corners, floatArrayOf(0.25f, 0.75f))))

    private fun handle(isStart: Boolean, selected: List<Word>, placement: Placement = Placement(1f, 0f, 0f)) =
        density.handle(isStart, selected, placement, screen)

    @Test
    fun `handles hang below both ends of the text`() {
        val selected = word(100f, 100f, 300f, 100f, 300f, 200f, 100f, 200f)
        val (start, end) = handle(true, selected) to handle(false, selected)
        assertEquals(Offset(100f, 150f), start.middle)
        assertEquals(Offset(300f, 150f), end.middle)
        assertEquals(100f - radius, start.center.x, 0.1f)
        assertEquals(300f + radius, end.center.x, 0.1f)
        assertTrue(start.center.y > 200f && end.center.y > 200f)
        assertEquals(0f, start.angle, 0.01f)
    }

    @Test
    fun `handles follow the photo`() {
        val moved = handle(true, word(100f, 100f, 300f, 100f, 300f, 200f, 100f, 200f), Placement(2f, 10f, 20f))
        assertEquals(Offset(210f, 320f), moved.middle)
    }

    @Test
    fun `handles turn with vertical text`() {
        // Read from the bottom up, so the letters have their feet on the right.
        val start = handle(true, word(100f, 400f, 100f, 200f, 150f, 200f, 150f, 400f))
        assertTrue(start.center.x > 150f && start.center.y > 400f)
        assertEquals(-Math.PI.toFloat() / 2, start.angle, 0.01f)
    }

    @Test
    fun `a handle of text at the edge stays on the screen`() {
        assertEquals(radius, handle(true, word(0f, 100f, 300f, 100f, 300f, 200f, 0f, 200f)).center.x, 0.1f)
    }

    @Test
    fun `a handle leaves the screen together with its text`() {
        val hidden = handle(true, word(0f, 100f, 300f, 100f, 300f, 200f, 0f, 200f), Placement(1f, -200f, 0f))
        assertTrue(hidden.center.x < -200f)
    }

    @Test
    fun `a finger grabs the closest handle, but only within reach`() {
        val selected = word(100f, 100f, 110f, 100f, 110f, 120f, 100f, 120f)
        fun grabbed(x: Float, y: Float) = density.handleAt(Offset(x, y), selected, Placement(1f, 0f, 0f), screen)?.isStart
        assertEquals(true, grabbed(95f, 135f))
        assertEquals(false, grabbed(115f, 135f))
        assertNull(grabbed(105f, 200f))
    }
}
