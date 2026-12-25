// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class TextLayoutTest {
    private fun line(text: String, left: Int, top: Int, right: Int, bottom: Int, tilt: Int = 0) = OcrLine(
        text,
        floatArrayOf(
            left.toFloat(), top.toFloat(), right.toFloat(), (top + tilt).toFloat(),
            right.toFloat(), (bottom + tilt).toFloat(), left.toFloat(), bottom.toFloat(),
        ),
        evenly(text),
    )

    /** All characters equally wide. */
    private fun evenly(text: String) = FloatArray(text.length) { (it + 0.5f) / text.length }

    private fun joinLines(lines: List<OcrLine>) = layOutWords(lines).joinToText()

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
    fun `vertical text is a paragraph of its own`() {
        val vertical = OcrLine("PIONOWO", floatArrayOf(0f, 200f, 0f, 0f, 20f, 0f, 20f, 200f), evenly("PIONOWO"))
        assertEquals("PIONOWO\n\na\nb", joinLines(listOf(line("a", 50, 80, 150, 100), vertical, line("b", 50, 110, 150, 130))))
    }

    @Test
    fun `paragraphs are separated by an empty line`() {
        val lines = listOf(line("Nagłówek", 0, 0, 200, 30), line("pierwszy wiersz", 0, 70, 400, 100), line("drugi wiersz", 0, 105, 380, 135))
        assertEquals("Nagłówek\n\npierwszy wiersz\ndrugi wiersz", joinLines(lines))
    }

    @Test
    fun `evenly spaced entries of a list have no empty lines between them`() {
        val lines = listOf("Inbox", "Drafts", "Sent", "Spam").mapIndexed { i, it -> line(it, 100, i * 100, 200 + 10 * i, i * 100 + 40) }
        assertEquals("Inbox\nDrafts\nSent\nSpam", joinLines(lines))
    }

    /** Lines of text as wide as in a newspaper. */
    private fun column(name: String, left: Int, top: Int, count: Int = 5) =
        (0 until count).map { line("$name$it", left, top + it * 24, left + 400, top + it * 24 + 20) }

    private fun columnText(name: String, count: Int = 5) = (0 until count).joinToString("\n") { "$name$it" }

    @Test
    fun `columns of text are read one after the other, also when their lines are level`() {
        for (shift in listOf(0, 7, 12)) {
            assertEquals("${columnText("a")}\n\n${columnText("b")}", joinLines(column("b", 440, shift) + column("a", 0, 0)))
        }
    }

    @Test
    fun `a heading above two columns comes first and a footer last`() {
        val lines = column("b", 440, 100) + line("stopka", 300, 300, 500, 320) + column("a", 0, 100) + line("tytuł", 0, 0, 840, 50)
        assertEquals("tytuł\n\n${columnText("a")}\n\n${columnText("b")}\n\nstopka", joinLines(lines))
    }

    @Test
    fun `a column goes on after an empty line`() {
        val lines = column("a", 0, 0) + column("c", 440, 0) + column("b", 0, 160)
        assertEquals("${columnText("a")}\n\n${columnText("b")}\n\n${columnText("c")}", joinLines(lines))
    }

    @Test
    fun `prices stay next to long names of dishes`() {
        val lines = (0 until 4).flatMap { listOf(line("${it}9 zł", 900, it * 24, 960, it * 24 + 20), line("danie$it", 0, it * 24, 300 + it * 20, it * 24 + 20)) }
        assertEquals("danie0 09 zł\ndanie1 19 zł\ndanie2 29 zł\ndanie3 39 zł", joinLines(lines))
    }

    @Test
    fun `a price stays next to the first line of a long description`() {
        val lines = listOf(line("Pierogi ruskie", 0, 0, 200, 20), line("z cebulką", 0, 24, 150, 44), line("i boczkiem", 0, 48, 160, 68), line("24 zł", 400, 1, 450, 21))
        assertEquals("Pierogi ruskie 24 zł\nz cebulką\ni boczkiem", joinLines(lines))
    }

    @Test
    fun `a grid is read row by row`() {
        val lines = (0 until 9).map { line("$it", it % 3 * 300, it / 3 * 200, it % 3 * 300 + 100, it / 3 * 200 + 30) }.shuffled(Random(1))
        assertEquals("0 1 2\n3 4 5\n6 7 8", joinLines(lines))
    }

    @Test
    fun `something small next to a paragraph does not break it`() {
        assertEquals("${columnText("a")}\n\nnowość", joinLines(column("a", 0, 0) + line("nowość", 500, 48, 560, 68)))
    }

    @Test
    fun `a row on a bottle bends`() {
        val lines = listOf(line("lewa", 0, 100, 200, 130, tilt = 12), line("prawa", 300, 112, 500, 142, tilt = -12), line("dół", 0, 135, 200, 165, tilt = 12))
        assertEquals("lewa prawa\ndół", joinLines(lines))
    }

    @Test
    fun `a page is read the same way when it was photographed sideways or upside down`() {
        var lines = column("b", 440, 100) + column("a", 0, 100) + line("tytuł", 0, 0, 840, 50)
        val expected = joinLines(lines)
        repeat(3) {
            lines = lines.map { old ->
                OcrLine(old.text, FloatArray(8) { i -> if (i % 2 == 0) 1000 - old.corners[i + 1] else old.corners[i - 1] }, old.positions)
            }
            assertEquals(expected, joinLines(lines))
        }
    }

    @Test
    fun `columns of a tilted page do not get mixed`() {
        val angle = Math.toRadians(-3.0)
        fun List<OcrLine>.tilted() = map { old ->
            OcrLine(old.text, FloatArray(8) { i ->
                val (x, y) = old.corners[i / 2 * 2] to old.corners[i / 2 * 2 + 1]
                (if (i % 2 == 0) x * cos(angle) - y * sin(angle) else x * sin(angle) + y * cos(angle)).toFloat()
            }, old.positions)
        }
        val lines = column("a", 0, 0, 15) + column("b", 0, 400, 15) + column("c", 440, 0, 15) + column("d", 440, 400, 15)
        assertEquals(listOf("a", "b", "c", "d").joinToString("\n\n") { columnText(it, 15) }, joinLines(lines.tilted()))
    }

    @Test
    fun `a price centered next to two lines stays with them`() {
        val lines = (0 until 3).flatMap {
            val top = it * 90
            listOf(line("danie$it", 0, top, 150, top + 20), line("opis$it", 0, top + 24, 200, top + 44), line("${it}9 zł", 500, top + 12, 560, top + 32))
        }
        assertEquals("danie0 09 zł\nopis0\n\ndanie1 19 zł\nopis1\n\ndanie2 29 zł\nopis2", joinLines(lines))
    }

    @Test
    fun `prices stay next to dishes with long descriptions`() {
        val lines = (0 until 3).flatMap {
            val top = it * 72
            listOf(line("danie$it", 0, top, 150, top + 20), line("${it}9 zł", 600, top, 660, top + 20)) +
                (1..2).map { row -> line("opis$it$row", 0, top + row * 24, 500, top + row * 24 + 20) }
        }
        assertEquals((0 until 3).joinToString("\n") { "danie$it ${it}9 zł\nopis${it}1\nopis${it}2" }, joinLines(lines))
    }

    @Test
    fun `text right below two columns is read after both`() {
        val lines = column("a", 0, 0) + column("b", 440, 0) + column("c", 0, 125).map { line(it.text, 0, it.corners[1].toInt(), 840, it.corners[5].toInt()) }
        assertEquals("${columnText("a")}\n\n${columnText("b")}\n\n${columnText("c")}", joinLines(lines))
    }

    @Test
    fun `text right above two columns is read before both`() {
        val lines = column("b", 440, 24) + column("a", 0, 26) + line("wstęp", 0, 0, 840, 20)
        assertEquals("wstęp\n\n${columnText("a")}\n\n${columnText("b")}", joinLines(lines))
    }

    @Test
    fun `one line that reaches the next column does not mix them`() {
        val lines = column("a", 0, 0).toMutableList() + column("b", 440, 0)
        val text = joinLines(lines.map { if (it.text == "a4") line("a4", 0, 96, 435, 116) else it })
        assertEquals("${columnText("a")}\n\n${columnText("b")}", text)
    }

    @Test
    fun `lines that were read across two columns are split`() {
        // 40 characters of 10 pixels, a gap of 40 pixels and again 40 characters.
        val positions = FloatArray(81) { (if (it < 40) it * 10 + 5 else if (it == 40) 420 else (it - 41) * 10 + 445) / 840f }
        val lines = (0 until 4).map {
            OcrLine("a".repeat(40) + " " + "b".repeat(40), line("", 0, it * 24, 840, it * 24 + 20).corners, positions)
        }
        val words = layOutWords(lines)
        assertEquals("aaaabbbb", words.joinToString("") { it.text.take(1) })
        assertArrayEquals(floatArrayOf(0f, 0f, 400f, 0f, 400f, 20f, 0f, 20f), words[0].corners, 0.1f)
        assertArrayEquals(floatArrayOf(440f, 0f, 840f, 0f, 840f, 20f, 440f, 20f), words[4].corners, 0.1f)
    }

    @Test
    fun `columns that almost touch stay apart`() {
        val lines = column("a", 0, 0) + column("b", 402, 3)
        assertEquals("${columnText("a")}\n\n${columnText("b")}", joinLines(lines))
    }

    @Test
    fun `a line that was read in two overlapping pieces is one row`() {
        val lines = listOf(line("początek", 0, 0, 400, 20), line("koniec", 390, 1, 800, 21), line("dalej", 0, 24, 780, 44))
        assertEquals("początek koniec\ndalej", joinLines(lines))
    }

    @Test
    fun `a line with a gap for an icon stays in its paragraph`() {
        val lines = column("a", 0, 0).filterNot { it.text == "a1" } + line("Tap", 0, 24, 60, 44) + line("to continue", 85, 24, 300, 44)
        assertEquals("a0\nTap to continue\na2\na3\na4", joinLines(lines))
    }

    @Test
    fun `a short line that was measured crooked stays in its row`() {
        assertEquals("Kawa 9 zł", joinLines(listOf(line("Kawa", 0, 0, 200, 30), line("9 zł", 800, 2, 880, 32, tilt = -4))))
    }

    @Test
    fun `a short line follows the slope of its neighbor`() {
        val page = (0 until 3).map { line("wiersz$it", 0, 200 + it * 40, 400, 230 + it * 40) }
        val bent = listOf(line("Aktualizacja", 0, 0, 400, 30, tilt = -16), line("00:41", 700, -29, 760, 1))
        assertEquals("Aktualizacja 00:41\n\nwiersz0\nwiersz1\nwiersz2", joinLines(bent + page))
    }

    @Test
    fun `lines without any size do no harm`() {
        assertEquals("a\n\nb", joinLines(listOf(line("a", 5, 5, 5, 5), line("b", 0, 50, 0, 50))))
    }

    @Test
    fun `spaces around a line are dropped`() {
        assertEquals("tekst", joinLines(listOf(line(" tekst ", 0, 0, 100, 20))))
    }

    @Test
    fun `a line is split into words where its characters are`() {
        val words = layOutWords(listOf(line("ab cde", 0, 0, 600, 100)))
        assertEquals(listOf("ab", "cde"), words.map { it.text })
        assertArrayEquals(floatArrayOf(0f, 0f, 200f, 0f, 200f, 100f, 0f, 100f), words[0].corners, 0.1f)
        assertArrayEquals(floatArrayOf(300f, 0f, 600f, 0f, 600f, 100f, 300f, 100f), words[1].corners, 0.1f)
    }

    @Test
    fun `words of a vertical line follow its direction`() {
        val line = OcrLine("ab cde", floatArrayOf(0f, 600f, 0f, 0f, 100f, 0f, 100f, 600f), evenly("ab cde"))
        val words = layOutWords(listOf(line))
        assertArrayEquals(floatArrayOf(0f, 600f, 0f, 400f, 100f, 400f, 100f, 600f), words[0].corners, 0.1f)
    }

    @Test
    fun `a single character takes the whole line`() {
        assertArrayEquals(line("5", 0, 0, 20, 30).corners, layOutWords(listOf(line("5", 0, 0, 20, 30)))[0].corners, 0.1f)
    }

    @Test
    fun `selected words keep their line breaks`() {
        val words = layOutWords(listOf(line("jeden dwa", 0, 0, 90, 20), line("trzy cztery", 0, 40, 110, 60)))
        assertEquals("dwa\ntrzy", words.subList(1, 3).joinToText())
    }

    @Test
    fun `a selection has one outline per line, without gaps between words`() {
        val words = layOutWords(listOf(line("ab cd ef", 0, 0, 800, 100), line("gh", 0, 200, 200, 300)))
        val outlines = words.subList(1, 4).outlines()
        assertEquals(2, outlines.size)
        assertArrayEquals(floatArrayOf(300f, 0f, 800f, 0f, 800f, 100f, 300f, 100f), outlines[0], 0.1f)
    }

    @Test
    fun `the nearest word is found, but only within reach`() {
        val words = layOutWords(listOf(line("ab cd", 0, 0, 500, 100), line("ef", 0, 200, 200, 300)))
        assertEquals(1, words.nearest(400f, 50f, 0f))
        assertEquals(0, words.nearest(100f, 120f, 30f))
        assertNull(words.nearest(100f, 150f, 30f))
        assertEquals(2, words.nearest(300f, 900f))
        assertNull(emptyList<Word>().nearest(0f, 0f))
    }

    /** Two lines with characters 100 pixels wide: "ab cde" and "fg". */
    private val twoLines = layOutWords(listOf(line("ab cde", 0, 0, 600, 100), line("fg", 0, 200, 200, 300)))

    private fun textWithin(start: Caret, end: Caret) = twoLines.within(start..end).joinToText()

    @Test
    fun `a selection can start and end inside of words`() {
        assertEquals("b cd", textWithin(Caret(0, 1), Caret(1, 2)))
        assertEquals("d", textWithin(Caret(1, 1), Caret(1, 2)))
        assertEquals("e\nf", textWithin(Caret(1, 2), Caret(2, 1)))
    }

    @Test
    fun `a selected part of a word lies where its characters are`() {
        val part = twoLines.within(Caret(1, 1)..Caret(1, 2)).single()
        assertArrayEquals(floatArrayOf(400f, 0f, 500f, 0f, 500f, 100f, 400f, 100f), part.corners, 0.1f)
    }

    @Test
    fun `a selection that only touches a word leaves it out`() {
        assertEquals("cde", textWithin(Caret(0, 2), Caret(2, 0)))
        assertEquals("", textWithin(Caret(0, 2), Caret(1, 0)))
        assertEquals("", textWithin(Caret(1, 1), Caret(1, 1)))
    }

    @Test
    fun `whole words are selected in both directions`() {
        assertEquals(Caret(0, 0)..Caret(1, 3), twoLines.wholeWords(1, 0))
        assertEquals("cde\nfg", twoLines.within(twoLines.wholeWords(1, 2)).joinToText())
    }

    @Test
    fun `the closest place between characters is found`() {
        assertEquals(Caret(1, 1), twoLines.caretAt(410f, 50f))
        assertEquals(Caret(1, 2), twoLines.caretAt(460f, 50f))
        assertEquals(Caret(0, 2), twoLines.caretAt(240f, 50f))
        assertEquals(Caret(1, 0), twoLines.caretAt(260f, 50f))
        assertEquals(Caret(2, 2), twoLines.caretAt(300f, 900f))
        assertEquals(Caret(0, 0), twoLines.caretAt(-50f, -50f))
    }

    @Test
    fun `characters of a vertical line are found along it`() {
        val words = layOutWords(listOf(OcrLine("abcd", floatArrayOf(0f, 400f, 0f, 0f, 100f, 0f, 100f, 400f), evenly("abcd"))))
        assertEquals(Caret(0, 1), words.caretAt(50f, 310f))
        assertArrayEquals(floatArrayOf(0f, 300f, 0f, 0f, 100f, 0f, 100f, 300f), words.within(Caret(0, 1)..Caret(0, 4)).single().corners, 0.1f)
    }

    @Test
    fun `a line without any size can be selected`() {
        val words = layOutWords(listOf(line("ab", 5, 5, 5, 5)))
        assertEquals(Caret(0, 0), words.caretAt(0f, 0f))
        assertEquals("ab", words.within(words.wholeWords(0, 0)).joinToText())
    }
}
