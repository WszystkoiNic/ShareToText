// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import kotlin.math.abs
import kotlin.math.hypot

/**
 * A part of the recognized line with the corners [quad]. [edges] tells where along that line each character begins and
 * where the last one ends. Words of one [line] can be highlighted together, a [row] can hold several lines.
 */
class Word(
    val text: String,
    private val quad: FloatArray,
    private val edges: FloatArray,
    val line: Int,
    val row: Int,
    val paragraph: Int,
) {
    /** Laid out like in [OcrLine]. */
    val corners = slice(quad, edges.first(), edges.last())

    /** The characters from index [from] up to, but without, index [to]. */
    fun part(from: Int, to: Int) = Word(text.substring(from, to), quad, edges.copyOfRange(from, to + 1), line, row, paragraph)

    /** How many characters come before the place between characters that is closest to a point. */
    fun charsBefore(x: Float, y: Float): Int {
        val startX = (quad[0] + quad[6]) / 2
        val startY = (quad[1] + quad[7]) / 2
        val dx = (quad[2] + quad[4]) / 2 - startX
        val dy = (quad[3] + quad[5]) / 2 - startY
        val length = dx * dx + dy * dy
        val at = if (length > 0) ((x - startX) * dx + (y - startY) * dy) / length else 0f
        return edges.indices.minBy { abs(edges[it] - at) }
    }
}

/** A place between two characters or at the end of a word: after [chars] characters of the word with the index [word]. */
data class Caret(val word: Int, val chars: Int) : Comparable<Caret> {
    override fun compareTo(other: Caret) = compareValuesBy(this, other, Caret::word, Caret::chars)
}

/** Splits recognized lines into words in reading order. */
fun layOutWords(lines: List<OcrLine>): List<Word> {
    var line = 0
    var row = 0
    return readingOrder(lines).flatMapIndexed { paragraph, rows ->
        rows.flatMap { pieces ->
            pieces.flatMap { splitIntoWords(it, line++, row, paragraph) }.also { row++ }
        }
    }
}

private fun splitIntoWords(line: OcrLine, lineIndex: Int, row: Int, paragraph: Int): List<Word> {
    val words = Regex("\\S+").findAll(line.text).toList()
    if (words.isEmpty()) return emptyList()
    val positions = line.positions
    val first = words.first().range.first
    val last = words.last().range.last
    // The recognizer only knows where the middle of a character is, so its edges are guessed from the average width.
    val halfChar = (positions[last] - positions[first]) / (last - first).coerceAtLeast(1) / 2
    return words.mapIndexed { i, word ->
        val from = if (i == 0) 0f else positions[word.range.first] - halfChar
        val to = if (i == words.lastIndex) 1f else positions[word.range.last] + halfChar
        val edges = FloatArray(word.value.length + 1) {
            when (it) {
                0 -> from
                word.value.length -> to
                else -> (positions[word.range.first + it - 1] + positions[word.range.first + it]) / 2
            }
        }
        Word(word.value, line.corners, edges, lineIndex, row, paragraph)
    }
}

/** The part of a quad between two positions along the line, where 0 is its left and 1 its right edge. */
fun slice(corners: FloatArray, from: Float, to: Float): FloatArray {
    fun top(i: Int, at: Float) = corners[i] + (corners[2 + i] - corners[i]) * at
    fun bottom(i: Int, at: Float) = corners[6 + i] + (corners[4 + i] - corners[6 + i]) * at
    return floatArrayOf(
        top(0, from), top(1, from), top(0, to), top(1, to), bottom(0, to), bottom(1, to), bottom(0, from), bottom(1, from),
    )
}

/** Selects whole words, given by the indices of the first and the last one in any order. */
fun List<Word>.wholeWords(a: Int, b: Int): ClosedRange<Caret> {
    val last = maxOf(a, b)
    return Caret(minOf(a, b), 0)..Caret(last, this[last].text.length)
}

/** The selected words, the first and the last one cut to their selected characters. Empty if no character is selected. */
fun List<Word>.within(selection: ClosedRange<Caret>): List<Word> {
    val (firstWord, skipped) = selection.start
    val (lastWord, taken) = selection.endInclusive
    return (firstWord..lastWord).mapNotNull {
        val word = this[it]
        val from = if (it == firstWord) skipped else 0
        val to = if (it == lastWord) taken else word.text.length
        if (from >= to) null else if (from == 0 && to == word.text.length) word else word.part(from, to)
    }
}

const val PARAGRAPH_BREAK = "\n\n"

/** Text of consecutive words, one row per line and an empty line between paragraphs. */
fun List<Word>.joinToText(): String = buildString {
    var last: Word? = null
    for (word in this@joinToText) {
        last?.let { append(if (word.row == it.row) " " else if (word.paragraph == it.paragraph) "\n" else PARAGRAPH_BREAK) }
        append(word.text)
        last = word
    }
}

/** One quad for each line that has words here. A selection drawn this way has no gaps between words. */
fun List<Word>.outlines(): List<FloatArray> = groupBy { it.line }.values.map { words ->
    val (start, end) = words.first().corners to words.last().corners
    floatArrayOf(start[0], start[1], end[2], end[3], end[4], end[5], start[6], start[7])
}

/** Index of the word closest to a point, or null if none is within [maxDistance]. */
fun List<Word>.nearest(x: Float, y: Float, maxDistance: Float = Float.MAX_VALUE): Int? =
    indices.minByOrNull { distance(this[it].corners, x, y) }?.takeIf { distance(this[it].corners, x, y) <= maxDistance }

/** The place between characters that is closest to a point. There has to be at least one word. */
fun List<Word>.caretAt(x: Float, y: Float): Caret {
    val word = indices.minBy { distance(this[it].corners, x, y) }
    return Caret(word, this[word].charsBefore(x, y))
}

/** Distance from a point to a convex quad, zero inside. */
private fun distance(corners: FloatArray, x: Float, y: Float): Float {
    var inside = true
    var nearest = Float.MAX_VALUE
    for (i in 0 until 4) {
        val ax = corners[2 * i]
        val ay = corners[2 * i + 1]
        val dx = corners[(2 * i + 2) % 8] - ax
        val dy = corners[(2 * i + 3) % 8] - ay
        // Corners go clockwise on screen, so the inside is on the right of every edge.
        if (dx * (y - ay) - dy * (x - ax) < 0) inside = false
        val length = dx * dx + dy * dy
        val t = if (length > 0) (((x - ax) * dx + (y - ay) * dy) / length).coerceIn(0f, 1f) else 0f
        nearest = minOf(nearest, hypot(x - ax - t * dx, y - ay - t * dy))
    }
    return if (inside) 0f else nearest
}
