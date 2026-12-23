// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import org.junit.Assert.assertEquals
import org.junit.Test

class TextLayoutTest {
    private fun line(text: String, left: Int, top: Int, right: Int, bottom: Int, tilt: Int = 0) = OcrLine(
        text,
        floatArrayOf(
            left.toFloat(), top.toFloat(), right.toFloat(), (top + tilt).toFloat(),
            right.toFloat(), (bottom + tilt).toFloat(), left.toFloat(), bottom.toFloat(),
        ),
    )

    @Test
    fun `no lines give empty text`() {
        assertEquals("", joinLines(emptyList()))
    }

    @Test
    fun `lines are ordered top to bottom`() {
        val lines = listOf(line("trzecia", 0, 80, 100, 100), line("pierwsza", 0, 0, 100, 20), line("druga", 0, 40, 100, 60))
        assertEquals("pierwsza\ndruga\ntrzecia", joinLines(lines))
    }

    @Test
    fun `pieces next to each other form one row from left to right`() {
        val lines = listOf(line("12,50 zł", 300, 2, 400, 22), line("Żurek", 0, 0, 100, 20), line("Pierogi", 0, 40, 100, 60))
        assertEquals("Żurek 12,50 zł\nPierogi", joinLines(lines))
    }

    @Test
    fun `small text next to a big heading stays in its row`() {
        val lines = listOf(line("new", 210, 20, 240, 32), line("Settings", 0, 0, 200, 50))
        assertEquals("Settings new", joinLines(lines))
    }

    @Test
    fun `slightly overlapping rows stay separate`() {
        val lines = listOf(line("a", 0, 0, 100, 24), line("b", 0, 20, 100, 44))
        assertEquals("a\nb", joinLines(lines))
    }

    @Test
    fun `rows of a tilted photo are not chained together`() {
        val lines = (0 until 5).map { line("$it", 0, it * 30, 400, it * 30 + 20, tilt = 12) }
        assertEquals("0\n1\n2\n3\n4", joinLines(lines))
    }

    @Test
    fun `spaces around a line are dropped`() {
        assertEquals("tekst", joinLines(listOf(line(" tekst ", 0, 0, 100, 20))))
    }
}
