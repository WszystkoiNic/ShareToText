// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import kotlin.math.abs
import kotlin.math.hypot

private class Box(line: OcrLine) {
    val text = line.text.trim()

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

/** Joins recognized lines top to bottom. Pieces that sit next to each other end up in one row, left to right. */
fun joinLines(lines: List<OcrLine>): String {
    val boxes = lines.map(::Box)
    // In a tilted photo the right end of one row can be lower than the left end of the next.
    val tilt = boxes.filterNot { it.isVertical }.map { it.slope }.sorted().let { it.getOrElse(it.size / 2) { 0f } }
    val rows = mutableListOf<MutableList<Box>>()
    for (box in boxes.sortedBy { it.centerY - tilt * it.centerX }) {
        val row = rows.lastOrNull()?.takeIf { it.first().sharesRowWith(box) }
        if (row != null) row += box else rows += mutableListOf(box)
    }
    return rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
}
