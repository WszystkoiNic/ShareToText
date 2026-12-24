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
}
