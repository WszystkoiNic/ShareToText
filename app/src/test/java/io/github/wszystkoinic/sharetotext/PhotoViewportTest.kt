// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoViewportTest {
    // 1000 x 2000 px of free space, starting 100 px below the top of the screen.
    private fun viewport(width: Int, height: Int) = PhotoViewport(width, height, 0f, 100f, 1000f, 2100f)

    private fun assertPlacement(scale: Float, x: Float, y: Float, actual: Placement) {
        assertEquals("scale", scale, actual.scale, 1e-4f)
        assertEquals("x", x, actual.x, 0.01f)
        assertEquals("y", y, actual.y, 0.01f)
    }

    @Test
    fun `a wide photo fills the width and is centered in the free space`() {
        assertPlacement(0.5f, 0f, 600f, viewport(2000, 2000).fit)
    }

    @Test
    fun `a long screenshot fills the height`() {
        assertPlacement(0.1f, 450f, 100f, viewport(1000, 20000).fit)
    }

    @Test
    fun `screen points map back to the image`() {
        val placement = viewport(2000, 2000).fit
        assertEquals(1000f, placement.toImageX(500f), 0.01f)
        assertEquals(0f, placement.toImageY(600f), 0.01f)
    }

    @Test
    fun `zooming keeps the point under the fingers in place`() {
        val view = viewport(2000, 4000)
        val zoomed = view.transform(view.fit, 300f, 900f, 0f, 0f, 2f)
        assertEquals(view.fit.toImageX(300f), zoomed.toImageX(300f), 0.01f)
        assertEquals(view.fit.toImageY(900f), zoomed.toImageY(900f), 0.01f)
        assertEquals(1f, zoomed.scale, 1e-4f)
    }

    @Test
    fun `panning stops at the edges of the photo`() {
        val view = viewport(2000, 4000)
        val zoomed = view.transform(view.fit, 500f, 1100f, 0f, 0f, 2f)
        assertPlacement(1f, 0f, 100f, view.transform(zoomed, 0f, 0f, 9999f, 9999f, 1f))
        assertPlacement(1f, -1000f, -1900f, view.transform(zoomed, 0f, 0f, -9999f, -9999f, 1f))
    }

    @Test
    fun `a photo that fits does not move`() {
        val view = viewport(2000, 2000)
        assertEquals(view.fit, view.transform(view.fit, 500f, 500f, 80f, -80f, 1f))
    }

    @Test
    fun `zoom has limits`() {
        val big = viewport(2000, 4000)
        assertEquals(0.5f, big.transform(big.fit, 0f, 0f, 0f, 0f, 0.01f).scale, 1e-4f)
        assertEquals(3f, big.transform(big.fit, 0f, 0f, 0f, 0f, 100f).scale, 1e-4f)
        val tiny = viewport(100, 100)
        assertEquals(40f, tiny.transform(tiny.fit, 0f, 0f, 0f, 0f, 100f).scale, 1e-4f)
    }

    @Test
    fun `no free space at all is survived`() {
        val view = PhotoViewport(1000, 1000, 0f, 100f, 1000f, 50f)
        assertEquals(0.001f, view.fit.scale, 1e-6f)
        assertEquals(3f, view.transform(view.fit, 0f, 0f, 10f, 10f, 1e6f).scale, 1e-4f)
    }

    @Test
    fun `a double tap enlarges, and the next one shows the whole photo again`() {
        val view = viewport(2000, 2000)
        val close = view.transform(view.fit, 500f, 1100f, 0f, 0f, view.doubleTapZoom(view.fit.scale))
        assertEquals(1.25f, close.scale, 1e-4f)
        assertEquals(view.fit, view.transform(close, 100f, 300f, 0f, 0f, view.doubleTapZoom(close.scale)))
    }

    @Test
    fun `a double tap makes a long screenshot as wide as the screen`() {
        val view = viewport(1000, 20000)
        assertEquals(1f, view.fit.scale * view.doubleTapZoom(view.fit.scale), 1e-4f)
    }
}
