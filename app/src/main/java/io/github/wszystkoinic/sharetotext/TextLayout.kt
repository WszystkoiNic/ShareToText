// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import kotlin.math.hypot

/** [corners] are laid out like in [OcrLine]. Words of one [line] can be highlighted together, a [row] can hold several lines. */
class Word(val text: String, val corners: FloatArray, val line: Int, val row: Int, val paragraph: Int)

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
        Word(word.value, slice(line.corners, from, to), lineIndex, row, paragraph)
    }
}

/** The part of a quad between two positions along the line, where 0 is its left and 1 its right edge. */
private fun slice(corners: FloatArray, from: Float, to: Float): FloatArray {
    fun top(i: Int, at: Float) = corners[i] + (corners[2 + i] - corners[i]) * at
    fun bottom(i: Int, at: Float) = corners[6 + i] + (corners[4 + i] - corners[6 + i]) * at
    return floatArrayOf(
        top(0, from), top(1, from), top(0, to), top(1, to), bottom(0, to), bottom(1, to), bottom(0, from), bottom(1, from),
    )
}

/** Text of consecutive words, one row per line and an empty line between paragraphs. */
fun List<Word>.joinToText(): String = buildString {
    var last: Word? = null
    for (word in this@joinToText) {
        last?.let { append(if (word.row == it.row) " " else if (word.paragraph == it.paragraph) "\n" else "\n\n") }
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
