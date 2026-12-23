// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

private class Box(line: OcrLine) {
    val text = line.text.trim()
    val left = min(line.corners, 0)
    val top = min(line.corners, 1)
    val bottom = max(line.corners, 1)
    val height = bottom - top

    fun sharesRowWith(other: Box): Boolean {
        val overlap = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return overlap > 0.5f * minOf(height, other.height)
    }

    private fun min(corners: FloatArray, axis: Int) = minOf(corners[axis], corners[axis + 2], corners[axis + 4], corners[axis + 6])

    private fun max(corners: FloatArray, axis: Int) = maxOf(corners[axis], corners[axis + 2], corners[axis + 4], corners[axis + 6])
}

/** Joins recognized lines top to bottom. Pieces that sit next to each other end up in one row, left to right. */
fun joinLines(lines: List<OcrLine>): String {
    val rows = mutableListOf<MutableList<Box>>()
    for (box in lines.map(::Box).sortedBy { it.top + it.bottom }) {
        // Compared with the row's first box only, otherwise a tilted photo would chain all rows into one.
        val row = rows.lastOrNull()?.takeIf { it.first().sharesRowWith(box) }
        if (row != null) row += box else rows += mutableListOf(box)
    }
    return rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
}
