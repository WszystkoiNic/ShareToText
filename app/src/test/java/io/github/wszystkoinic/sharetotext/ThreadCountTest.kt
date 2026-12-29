// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import org.junit.Assert.assertEquals
import org.junit.Test

class ThreadCountTest {
    @Test
    fun `phones without really slow cores use all of them`() {
        // Measured on such a phone: 8 threads are 30 percent faster than 4.
        assertEquals(8, threadCount(listOf(569, 569, 852, 852, 852, 792, 792, 1024)))
    }

    @Test
    fun `slow cores do not hold back fast ones`() {
        assertEquals(4, threadCount(listOf(250, 250, 250, 250, 800, 800, 800, 1024)))
    }

    @Test
    fun `many slow cores are better than two fast ones`() {
        assertEquals(8, threadCount(listOf(400, 400, 400, 400, 400, 400, 1024, 1024)))
    }

    @Test
    fun `unknown cores get a safe default`() {
        assertEquals(4, threadCount(emptyList()))
        assertEquals(4, threadCount(listOf(0, 1024)))
    }

    @Test
    fun `finding text leaves two cores for the screen`() {
        // Measured on the same phone with the loading animation running: 6 threads find the text of a photo 12 percent sooner than 8.
        assertEquals(6, findThreadCount(listOf(569, 569, 852, 852, 852, 792, 792, 1024)))
        // Four cores are free here already.
        assertEquals(4, findThreadCount(listOf(250, 250, 250, 250, 800, 800, 800, 1024)))
    }

    @Test
    fun `finding text always has a thread`() {
        assertEquals(1, findThreadCount(listOf(1024, 1024)))
        assertEquals(1, findThreadCount(listOf(1024)))
        assertEquals(4, findThreadCount(emptyList()))
    }

    @Test
    fun `parts of an image are searched at the same time only with enough memory`() {
        assertEquals(1, tilesAtOnce(-100_000_000))
        assertEquals(1, tilesAtOnce(1_400_000_000))
        assertEquals(2, tilesAtOnce(1_500_000_000))
        assertEquals(3, tilesAtOnce(2_000_000_000))
        assertEquals(3, tilesAtOnce(12_000_000_000))
    }
}
