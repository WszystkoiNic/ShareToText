// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import kotlin.math.abs
import kotlin.math.hypot

/** [corners] are laid out like in [OcrLine]. Words of one [line] can be highlighted together, a [row] can hold several lines. */
class Word(val text: String, val corners: FloatArray, val line: Int, val row: Int)

private class Box(val line: OcrLine) {
    // Middle of the left edge, and the way from there to the middle of the right edge.
    private val startX = (line.corners[0] + line.corners[6]) / 2
    private val startY = (line.corners[1] + line.corners[7]) / 2
    private val alongX = (line.corners[2] + line.corners[4]) / 2 - startX
    private val alongY = (line.corners[3] + line.corners[5]) / 2 - startY
    private val height = hypot(line.corners[6] - line.corners[0], line.corners[7] - line.corners[1])
    val isVertical = abs(alongY) > abs(alongX)
    val slope = alongY / alongX

    val left = minOf(startX, startX + alongX)
    val centerX = startX + alongX / 2
    val centerY = startY + alongY / 2

    /** Whether [other] lies on this line extended in its own direction, which also holds in tilted photos. */
    fun sharesRowWith(other: Box): Boolean {
        if (isVertical || other.isVertical) return false
        val expectedY = startY + slope * (other.centerX - startX)
        return abs(other.centerY - expectedY) < 0.5f * minOf(height, other.height)
    }
}

/**
 * Splits recognized lines into words in reading order: top to bottom, and pieces that sit next to each other
 * in one row left to right.
 */
fun layOutWords(lines: List<OcrLine>): List<Word> {
    val boxes = lines.map(::Box)
    // In a tilted photo the right end of one row can be lower than the left end of the next.
    val tilt = boxes.filterNot { it.isVertical }.map { it.slope }.sorted().let { it.getOrElse(it.size / 2) { 0f } }
    val rows = mutableListOf<MutableList<Box>>()
    for (box in boxes.sortedBy { it.centerY - tilt * it.centerX }) {
        val row = rows.lastOrNull()?.takeIf { it.first().sharesRowWith(box) }
        if (row != null) row += box else rows += mutableListOf(box)
    }
    var line = 0
    return rows.flatMapIndexed { row, pieces ->
        pieces.sortedBy { it.left }.flatMap { splitIntoWords(it.line, line++, row) }
    }
}

private fun splitIntoWords(line: OcrLine, lineIndex: Int, row: Int): List<Word> {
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
        Word(word.value, slice(line.corners, from, to), lineIndex, row)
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

/** Text of consecutive words, one row per line. */
fun List<Word>.joinToText(): String = buildString {
    this@joinToText.forEachIndexed { i, word ->
        if (i > 0) append(if (word.row == this@joinToText[i - 1].row) ' ' else '\n')
        append(word.text)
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
