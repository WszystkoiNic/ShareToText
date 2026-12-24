// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitPixelsTest {
    @Test
    fun `images within the limit keep their size`() {
        assertEquals(3072 to 4096, fitPixels(3072, 4096, 24_000_000))
        assertEquals(6000 to 4000, fitPixels(6000, 4000, 24_000_000))
    }

    @Test
    fun `big images keep their proportions`() {
        val (width, height) = fitPixels(12000, 9000, 24_000_000)
        assertTrue(width.toLong() * height <= 24_000_000)
        assertEquals(4.0 / 3, width.toDouble() / height, 0.001)
        assertTrue(width > 5600)
    }

    @Test
    fun `sampling leaves no more than the limit`() {
        assertEquals(1, sampleSize(24_000_000, 24_000_000))
        assertEquals(2, sampleSize(50_000_000, 24_000_000))
        assertEquals(2, sampleSize(96_000_000, 24_000_000))
        assertEquals(3, sampleSize(108_000_000, 24_000_000))
    }

    @Test
    fun `extreme sizes stay within the limit and never reach zero`() {
        val sizes = listOf(1 to Int.MAX_VALUE, Int.MAX_VALUE to 1, Int.MAX_VALUE to Int.MAX_VALUE, 3 to 2_000_000_000)
        for ((w, h) in sizes) {
            val (width, height) = fitPixels(w, h, 24_000_000)
            assertTrue("$w x $h", width >= 1 && height >= 1 && width.toLong() * height <= 24_000_000)
        }
    }
}
