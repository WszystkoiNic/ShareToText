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
    fun `lines of a strongly tilted photo stay separate`() {
        val lines = (0 until 5).map { line("$it", 0, it * 40, 1000, it * 40 + 30, tilt = 52) }
        assertEquals("0\n1\n2\n3\n4", joinLines(lines))
    }

    @Test
    fun `pieces of one tilted row stay together`() {
        val lines = listOf(line("4,00", 800, 42, 1000, 72, tilt = 10), line("Kawa", 0, 0, 200, 30, tilt = 10), line("Herbata", 0, 40, 200, 70, tilt = 10))
        assertEquals("Kawa 4,00\nHerbata", joinLines(lines))
    }

    @Test
    fun `a tall price does not swallow the lines next to it`() {
        val lines = listOf(line("Kawa", 0, 0, 100, 25), line("Herbata", 0, 60, 100, 85), line("99", 200, 0, 400, 200), line("Sok", 0, 150, 100, 175))
        assertEquals("Kawa\nHerbata\n99\nSok", joinLines(lines))
    }

    @Test
    fun `vertical text is a row of its own`() {
        val vertical = OcrLine("PIONOWO", floatArrayOf(0f, 200f, 0f, 0f, 20f, 0f, 20f, 200f))
        assertEquals("a\nPIONOWO\nb", joinLines(listOf(line("a", 50, 80, 150, 100), vertical, line("b", 50, 110, 150, 130))))
    }

    @Test
    fun `spaces around a line are dropped`() {
        assertEquals("tekst", joinLines(listOf(line(" tekst ", 0, 0, 100, 20))))
    }
}
