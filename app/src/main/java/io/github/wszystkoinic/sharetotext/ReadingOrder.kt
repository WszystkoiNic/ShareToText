// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.wszystkoinic.sharetotext

import kotlin.math.abs
import kotlin.math.hypot

// Distances are measured in line heights, so that they fit small print and big headings alike.

/** Lines with a smaller gap between them belong together. */
private const val LINE_GAP = 0.9f

/** The next paragraph of a column is not further away than this. */
private const val COLUMN_GAP = 3f

/** The next entry of a list or menu is not further away than this. */
private const val LIST_GAP = 8f

/** Pieces with a smaller gap between them are one line that was read in parts. */
private const val PIECE_GAP = 0.5f

/** A wider space inside a line is the gap between two columns or cells. Spaces between words stay below 0.9. */
private const val WIDE_SPACE = 1.2f

/** Two long pieces have to overlap by this much instead, because lines of neighboring columns can almost touch. */
private const val LONG_PIECE_OVERLAP = 0.25f

/** Shorter lines are measured too roughly to tell in which direction they run. */
private const val STEADY_LINE = 4f

/** Lines of one row can be a bit higher or lower than each other. */
private const val ROW_SHIFT = 0.5f

/** Longer lines are sentences, shorter ones can be cells of a table. */
private const val LONG_LINE = 12f

/** This many long lines make a paragraph. */
private const val PROSE_LINES = 3

/**
 * Puts recognized lines in the order a person would read them, as paragraphs made of rows. A row has several lines
 * where they belong side by side, like a dish and its price. Columns of text are read one after the other.
 */
fun readingOrder(recognized: List<OcrLine>): List<List<List<OcrLine>>> {
    if (recognized.isEmpty()) return emptyList()
    val lines = recognized.flatMap(::splitAtWideSpaces)
    val turns = quarterTurns(lines)
    val corners = lines.map { turned(it.corners, turns) }
    // In a tilted photo the right end of one row can be lower than the left end of the next.
    val slopes = corners.map(::Direction).filterNot { it.isVertical }.map { it.slope }.sorted()
    val tilt = slopes.getOrElse(slopes.size / 2) { 0f }
    val boxes = joinPieces(lines.mapIndexed { i, line -> boxOf(line, corners[i], tilt) })
    val paragraphs = mutableListOf<MutableList<List<Box>>>()
    var last: Block? = null
    for (block in inOrder(joinTables(stack(boxes)))) {
        // An empty line between all entries of a list would only stretch it.
        if (last?.isListedAbove(block) == true) paragraphs.last() += block.rows else paragraphs += block.rows.toMutableList()
        last = block
    }
    return paragraphs.map { rows -> rows.map { row -> row.flatMap { it.lines } } }
}

/** Undoes that narrow columns next to each other were taken for one line. */
private fun splitAtWideSpaces(line: OcrLine): List<OcrLine> {
    val (text, corners, positions) = Triple(line.text, line.corners, line.positions)
    val width = hypot(corners[2] - corners[0], corners[3] - corners[1])
    val height = hypot(corners[6] - corners[0], corners[7] - corners[1])
    val neighbors = text.indices.filterNot { text[it].isWhitespace() }.zipWithNext()
    fun step(pair: Pair<Int, Int>) = positions[pair.second] - positions[pair.first]
    val (insideWords, betweenWords) = neighbors.partition { (a, b) -> b == a + 1 }
    if (insideWords.isEmpty()) return listOf(line)
    val charWidth = insideWords.map(::step).median()
    val gaps = betweenWords.filter { (step(it) - charWidth) * width > WIDE_SPACE * height }
    if (gaps.isEmpty()) return listOf(line)
    val starts = listOf(0) + gaps.map { it.second }
    val ends = gaps.map { it.first } + text.lastIndex
    return starts.zip(ends) { start, end ->
        val from = if (start == 0) 0f else positions[start] - charWidth / 2
        val to = if (end == text.lastIndex) 1f else positions[end] + charWidth / 2
        val inside = FloatArray(end - start + 1) { (positions[start + it] - from) / (to - from) }
        OcrLine(text.substring(start, end + 1), slice(corners, from, to), inside)
    }
}

/** How often the page has to be turned left by 90 degrees until most of its text runs from left to right. */
private fun quarterTurns(lines: List<OcrLine>): Int {
    val votes = FloatArray(4)
    for (line in lines) {
        val x = line.corners[2] + line.corners[4] - line.corners[0] - line.corners[6]
        val y = line.corners[3] + line.corners[5] - line.corners[1] - line.corners[7]
        val turns = if (abs(x) >= abs(y)) (if (x > 0) 0 else 2) else (if (y > 0) 1 else 3)
        votes[turns] += maxOf(abs(x), abs(y))
    }
    return votes.indices.maxBy { votes[it] }
}

/** The [corners] of a line after turning the page left by 90 degrees that many times. */
private fun turned(corners: FloatArray, turns: Int): FloatArray {
    val result = corners.copyOf()
    repeat(turns) {
        for (i in 0 until 8 step 2) {
            val x = result[i]
            result[i] = result[i + 1]
            result[i + 1] = -x
        }
    }
    return result
}

/** The way from the middle of the left edge of a line to the middle of its right edge. */
private class Direction(corners: FloatArray) {
    val startX = (corners[0] + corners[6]) / 2
    val startY = (corners[1] + corners[7]) / 2
    val alongX = (corners[2] + corners[4]) / 2 - startX
    val alongY = (corners[3] + corners[5]) / 2 - startY
    val isVertical = abs(alongY) > abs(alongX)
    val slope = if (isVertical || alongX == 0f) 0f else alongY / alongX
}

/** One line on a page that was turned upright. [lines] are the parts it was read in, [bend] is its slope there if known. */
private class Box(
    val lines: List<OcrLine>,
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float,
    val height: Float,
    val bend: Float?,
    val isVertical: Boolean,
) {
    val middle = (top + bottom) / 2
    val width = right - left
    val isLong = width >= LONG_LINE * height

    /** Positive when one is above the other, negative when they are side by side. */
    fun widthSharedWith(other: Box) = minOf(right, other.right) - maxOf(left, other.left)
    fun isAboveOrBelow(other: Box) = widthSharedWith(other) >= 0.5f * minOf(width, other.width)

    /** Whether [next] can be the next line of the same paragraph. */
    fun isRightAbove(next: Box): Boolean {
        val smaller = minOf(height, next.height)
        return !isVertical && !next.isVertical && isAboveOrBelow(next) && maxOf(height, next.height) < 2 * smaller &&
            next.top - bottom < LINE_GAP * smaller && next.middle - middle > 0.5f * smaller
    }

    /** How much higher or lower [other] is in the same row, or null if it is in another one. */
    fun shiftInRow(other: Box): Float? {
        if (isVertical || other.isVertical || isAboveOrBelow(other)) return null
        val (a, b) = if (left + right < other.left + other.right) this to other else other to this
        // Both lines are extended until they meet, so the row may also bend, like on a bottle.
        val x = (a.right + b.left) / 2
        val shift = (a.heightAt(x, a.bend ?: b.bend) - b.heightAt(x, b.bend ?: a.bend)) / minOf(a.height, b.height)
        return shift.takeIf { abs(it) < ROW_SHIFT }
    }

    private fun heightAt(x: Float, bend: Float?) = middle + (bend ?: 0f) * (x - (left + right) / 2)

    operator fun plus(other: Box): Box {
        val (a, b) = if (left <= other.left) this to other else other to this
        return Box(
            a.lines + b.lines, a.left, maxOf(a.right, b.right), minOf(a.top, b.top), maxOf(a.bottom, b.bottom),
            maxOf(a.height, b.height), if (a.width > b.width) a.bend else b.bend, false,
        )
    }
}

private fun boxOf(line: OcrLine, corners: FloatArray, tilt: Float): Box {
    val direction = Direction(corners)
    val height = hypot(corners[6] - corners[0], corners[7] - corners[1])
    val centerX = direction.startX + direction.alongX / 2
    val centerY = direction.startY + direction.alongY / 2
    val halfWidth = if (direction.isVertical) height / 2 else abs(direction.alongX) / 2
    val halfHeight = if (direction.isVertical) abs(direction.alongY) / 2 else height / 2
    // Taking the tilt out of both directions keeps rows level and columns upright.
    val x = centerX + tilt * centerY
    val y = centerY - tilt * centerX
    val bend = if (!direction.isVertical && halfWidth * 2 >= STEADY_LINE * height) direction.slope - tilt else null
    return Box(listOf(line), x - halfWidth, x + halfWidth, y - halfHeight, y + halfHeight, height, bend, direction.isVertical)
}

private fun joinPieces(boxes: List<Box>): List<Box> {
    val joined = mutableListOf<Box>()
    for (box in boxes.sortedBy { it.left }) {
        val i = joined.indexOfFirst {
            val gap = if (it.isLong && box.isLong) -LONG_PIECE_OVERLAP else PIECE_GAP
            -it.widthSharedWith(box) < gap * minOf(it.height, box.height) && it.shiftInRow(box) != null
        }
        if (i >= 0) joined[i] += box else joined += box
    }
    return joined
}

/** Lines that belong together. */
private class Block(val boxes: List<Box>) {
    val left = boxes.minOf { it.left }
    val right = boxes.maxOf { it.right }
    val top = boxes.minOf { it.top }
    val bottom = boxes.maxOf { it.bottom }
    val lineHeight = boxes.map { it.height }.median()

    private val isProse = boxes.count { it.isLong } >= PROSE_LINES

    /** Top to bottom, each from left to right. */
    val rows: List<List<Box>> by lazy {
        val level = mutableListOf<MutableList<Box>>()
        for (box in boxes.sortedBy { it.middle }) {
            val row = level.takeLast(3).lastOrNull { row ->
                row.none { it.isAboveOrBelow(box) } && row.maxBy { it.widthSharedWith(box) }.shiftInRow(box) != null
            }
            if (row != null) row += box else level += mutableListOf(box)
        }
        val rows = mutableListOf<MutableList<Box>>()
        for (row in level) {
            // Something halfway between two lines, like a price centered next to a dish, goes to the upper one.
            val above = rows.lastOrNull()?.takeIf { it.isBeside(row) }
            if (above != null) above += row else rows += row
        }
        rows.map { row -> row.sortedBy { it.left } }
    }

    private fun List<Box>.isBeside(row: List<Box>) = all { a ->
        row.all { b ->
            !a.isVertical && !b.isVertical && !a.isAboveOrBelow(b) && b.middle - a.middle < minOf(a.height, b.height)
        }
    }

    private fun isAboveOrBelow(other: Block) = minOf(right, other.right) > maxOf(left, other.left)

    fun isAbove(other: Block) = isAboveOrBelow(other) && top + bottom < other.top + other.bottom &&
        bottom - other.top < 0.5f * minOf(lineHeight, other.lineHeight)

    /** Whether [next] is the next paragraph of the same column. */
    fun continuesWith(next: Block) = isAboveOrBelow(next) &&
        next.top - bottom > -lineHeight && next.top - bottom < COLUMN_GAP * maxOf(lineHeight, next.lineHeight)

    /** Whether both are single rows of a list or menu. */
    fun isListedAbove(next: Block): Boolean {
        if (rows.size != 1 || next.rows.size != 1) return false
        val gap = next.top - bottom
        return maxOf(lineHeight, next.lineHeight) < 1.3f * minOf(lineHeight, next.lineHeight) &&
            gap > 0 && gap < LIST_GAP * lineHeight &&
            (abs(left - next.left) < lineHeight || abs(left + right - next.left - next.right) < 2 * lineHeight)
    }

    /** Whether [other] is a single line next to this block or in a gap of it. */
    private fun hasBeside(other: Block): Boolean {
        val line = other.boxes.singleOrNull()?.takeUnless { it.isVertical || boxes[0].isVertical } ?: return false
        val isInside = left <= line.left && line.right <= right
        return line.middle in top..bottom && (isInside || !isProse) && boxes.none { it.isAboveOrBelow(line) }
    }

    /** Whether the lines of both blocks form rows together, like the names and the prices in a menu. */
    fun isInTableWith(other: Block): Boolean {
        val sharedTop = maxOf(top, other.top)
        val sharedBottom = minOf(bottom, other.bottom)
        if (sharedBottom <= sharedTop) return false
        if (hasBeside(other) || other.hasBeside(this)) return true
        val here = mutableSetOf<Box>()
        val there = mutableSetOf<Box>()
        val shifts = mutableListOf<Float>()
        var bothLong = 0
        for (a in boxes) {
            for (b in other.boxes) {
                shifts += a.shiftInRow(b) ?: continue
                here += a
                there += b
                if (a.isLong && b.isLong) bothLong++
            }
        }
        if (shifts.isEmpty()) return false
        // Sentences next to sentences are columns.
        if (2 * bothLong >= shifts.size || hasSmallNote(here) || other.hasSmallNote(there)) return false
        val hereCount = boxes.count { it.middle in sharedTop..sharedBottom }
        val thereCount = other.boxes.count { it.middle in sharedTop..sharedBottom }
        val inRows = if (hereCount <= thereCount) here.size >= 0.7f * hereCount else there.size >= 0.7f * thereCount
        // Lines are so close to each other that most have a neighbor by chance. In a table all are off by the same amount.
        val typical = shifts.median()
        return inRows && shifts.map { abs(it - typical) }.median() < 0.15f && (shifts.size > 2 || shifts.all { abs(it) < 0.35f })
    }

    /** Whether something small is next to a few sentences of a paragraph, and not next to the short name above them. */
    private fun hasSmallNote(neighbors: Set<Box>) =
        isProse && 2 * neighbors.size < boxes.size && 2 * neighbors.count { it.isLong } >= neighbors.size
}

/** Whether a sentence next to [below] is right below [line] too. */
private fun isAboveColumns(line: Box, below: Box, boxes: List<Box>) =
    below.isLong && boxes.any { it.isLong && it.widthSharedWith(below) < 0 && line.isRightAbove(it) }

/** Collects lines that are right below each other. */
private fun stack(boxes: List<Box>): List<Block> {
    val stacks = mutableListOf<MutableList<Box>>()
    for (box in boxes.sortedBy { it.middle }) {
        val above = stacks.filter { it.last().isRightAbove(box) }
        // A line below several columns belongs to none of them, unless the others are only parts of the widest one.
        val stack = above.maxByOrNull { it.right - it.left }?.takeIf { widest ->
            above.all { it.left >= widest.left - box.height && it.right <= widest.right + box.height } &&
                !isAboveColumns(widest.last(), box, boxes)
        }
        if (stack != null) stack += box else stacks += mutableListOf(box)
    }
    return stacks.map(::Block)
}

private val List<Box>.left get() = minOf { it.left }
private val List<Box>.right get() = maxOf { it.right }

private fun joinTables(blocks: List<Block>): List<Block> {
    val table = IntArray(blocks.size) { it }
    for (i in blocks.indices) {
        for (j in 0 until i) {
            if (table[i] == table[j] || !blocks[i].isInTableWith(blocks[j])) continue
            val old = table[i]
            for (k in table.indices) if (table[k] == old) table[k] = table[j]
        }
    }
    return blocks.indices.groupBy { table[it] }.values.map { group -> Block(group.flatMap { blocks[it].boxes }) }
}

/** Reads down a column as long as there is more of it close by, then goes on with the highest unread block. */
private fun inOrder(blocks: List<Block>): List<Block> {
    val unread = blocks.toMutableList()
    val unreadAbove = blocks.associateWithTo(HashMap()) { block -> blocks.count { it.isAbove(block) } }
    var last: Block? = null
    return List(blocks.size) {
        val free = unread.filter { unreadAbove[it] == 0 }
        val candidates = free.filter { last?.continuesWith(it) == true }.ifEmpty { free }
        val highest = candidates.minBy { it.top }
        val next = candidates.filter { it.top <= highest.top + highest.lineHeight }.minBy { it.left }
        unread -= next
        for (block in unread) if (next.isAbove(block)) unreadAbove.merge(block, -1, Int::plus)
        last = next
        next
    }
}

private fun List<Float>.median(): Float = sorted().let { (it[(size - 1) / 2] + it[size / 2]) / 2 }
