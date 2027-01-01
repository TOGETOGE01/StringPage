package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class RasterTabStaff(val rows: List<Int>, val edges: List<Int>) {
    val top get() = rows.first()
    val bottom get() = rows.last()
    val gap get() = (bottom - top) / (rows.size - 1).toDouble()
}

/** In outlined web prints the barlines remain strokes, even though note labels are artwork. */
internal class PdfRasterPrintLayout(private val pageWidth: Double, private val lines: List<PdfLine>,
                                   private val outlines: List<PdfBox> = emptyList(), previouslyConfirmed: Boolean = true) {
    var confirmed = previouslyConfirmed
        private set

    fun matches(staves: List<RasterTabStaff>, imageWidth: Int): Boolean {
        if (confirmed) return true
        val scale = imageWidth / pageWidth
        confirmed = staves.any { detected ->
            val staff = align(detected, imageWidth) ?: return@any false
            val g = staff.gap
            val digits = outlinesIn(staff, imageWidth).filter { box ->
                (box.bottom - box.top) / g in 0.62..1.04 && (box.right - box.left) / g in 0.23..0.81 &&
                    staff.rows.any { y -> abs((box.bottom + box.top) / 2 - y) <= g * 0.22 }
            }
            if (digits.size < 4) return@any false
            // Browser prints use the same stem lane below the strings, independent of fret position.
            lines.asSequence().filter { line ->
                val x = line.from.x * scale
                val top = minOf(line.from.y, line.to.y) * scale
                val bottom = maxOf(line.from.y, line.to.y) * scale
                abs(line.to.x - line.from.x) * scale < 0.5 && x > staff.edges.first() && x < staff.edges.last() &&
                    (top - staff.bottom) / g in 0.65..2.15 && (bottom - staff.bottom) / g in 2.13..3.05 &&
                    (bottom - top) / g in 0.65..2.20 &&
                    digits.any { box -> abs((box.left + box.right) / 2 - x) <= g * 0.70 }
            }.map { (it.from.x * scale).roundToInt() }.distinct().take(4).count() == 4
        }
        return confirmed
    }

    fun recoverStaves(detected: List<RasterTabStaff>, imageWidth: Int): List<RasterTabStaff> {
        val scale = imageWidth / pageWidth
        val paintedRows = lines.asSequence().filter { abs(it.from.y - it.to.y) * scale < 0.5 }
            .groupBy({ ((it.from.y + it.to.y) * scale / 2).roundToInt() }) {
                (minOf(it.from.x, it.to.x) * scale)..(maxOf(it.from.x, it.to.x) * scale)
            }
        val frames = lines.asSequence().filter { abs(it.from.x - it.to.x) * scale < 0.5 }
            .map { (minOf(it.from.y, it.to.y) * scale).roundToInt() to (maxOf(it.from.y, it.to.y) * scale).roundToInt() }
            .filter { (top, bottom) -> (bottom - top).toDouble() / imageWidth in 0.027..0.32 }
            .distinct()
        val recovered = detected.toMutableList()
        val aligned = detected.filter { align(it, imageWidth) != null }.toMutableList()
        for ((top, bottom) in frames) {
            checkCancelled()
            if (aligned.any { top <= it.bottom && bottom >= it.top }) continue
            // A frame spans the actual outer strings. Try longer grids first so a
            // broken guitar string cannot turn the system into a bass part.
            val staff = (6 downTo 4).firstNotNullOfOrNull { count ->
                recoverFrame(top, bottom, count, paintedRows, imageWidth)
            } ?: continue
            recovered.removeAll { top <= it.bottom && bottom >= it.top }
            recovered.add(staff)
            aligned.add(staff)
        }
        return recovered.sortedBy { it.top }
    }

    private fun recoverFrame(top: Int, bottom: Int, count: Int,
                             paintedRows: Map<Int, List<ClosedFloatingPointRange<Double>>>, imageWidth: Int): RasterTabStaff? {
        val gap = (bottom - top).toDouble() / (count - 1)
        val rows = List(count) { (top + gap * it).roundToInt() }
        val margin = ceil(gap * 0.19).toInt()
        val fragments = rows.map { y -> (y - margin..y + margin).flatMap { paintedRows[it].orEmpty() } }
        val extents = fragments.mapNotNull { strokes ->
            val left = strokes.minOfOrNull { it.start } ?: return@mapNotNull null
            val right = strokes.maxOf { it.endInclusive }
            (left..right).takeIf { right - left >= imageWidth * 0.26 }
        }
        if (extents.size < minOf(4, count - 1)) return null
        val left = extents.map { it.start }.sorted()[extents.size / 2].roundToInt()
        val right = extents.map { it.endInclusive }.sorted()[extents.size / 2].roundToInt()
        val coverage = fragments.map { coveredWidth(it, left, right) / (right - left) }
        if (coverage.any { it < 0.035 } || coverage.count { it >= 0.72 } < minOf(4, count - 1)) return null
        return align(RasterTabStaff(rows, listOf(left, right)), imageWidth)
    }

    private fun coveredWidth(strokes: List<ClosedFloatingPointRange<Double>>, left: Int, right: Int): Double {
        var end = left.toDouble()
        var total = 0.0
        for (stroke in strokes.sortedBy { it.start }) {
            val next = minOf(stroke.endInclusive, right.toDouble())
            if (next <= end) continue
            total += (next - maxOf(end, stroke.start)).coerceAtLeast(0.0)
            end = next
        }
        return total
    }

    fun outlinesIn(staff: RasterTabStaff, imageWidth: Int, belowStaff: Boolean = false): List<PdfBox> {
        val scale = imageWidth / pageWidth
        val margin = staff.gap * 0.7
        val top = if (belowStaff) staff.bottom + margin else staff.top - margin
        val bottom = staff.bottom + if (belowStaff) staff.gap * 4.2 else margin
        return outlines.asSequence().filter { box ->
            box.left * scale > staff.edges.first() && box.right * scale < staff.edges.last() &&
                box.top * scale >= top && box.bottom * scale <= bottom
        }.map { PdfBox(it.left * scale, it.top * scale, it.right * scale, it.bottom * scale) }.toList()
    }
    fun align(staff: RasterTabStaff, imageWidth: Int): RasterTabStaff? {
        val scale = imageWidth / pageWidth
        val margin = staff.gap * 0.20
        val left = staff.edges.first()
        val right = staff.edges.last()
        val endMargin = staff.gap * 0.78
        val edges = lines.mapNotNull { line ->
            val x = line.from.x * scale
            val top = minOf(line.from.y, line.to.y) * scale
            val bottom = maxOf(line.from.y, line.to.y) * scale
            x.roundToInt().takeIf {
                abs(line.to.x - line.from.x) * scale < 0.5 && x in (left - margin)..(right + endMargin) &&
                    abs(top - staff.top) <= margin && abs(bottom - staff.bottom) <= margin
            }
        }.distinct().sorted()
        // At a final double bar, raster detection may choose the inside stroke.
        val outside = edges.lastOrNull()?.takeIf { it > right + margin }
        val confirmedEnd = outside?.takeIf { x ->
            staff.rows.count { y ->
                lines.any { line ->
                    abs(line.from.y - line.to.y) * scale < 0.5 && abs(line.from.y * scale - y) <= margin &&
                        abs(maxOf(line.from.x, line.to.x) * scale - x) <= margin &&
                        abs(line.to.x - line.from.x) * scale >= staff.gap * 2
                }
            } >= minOf(4, staff.rows.size - 1)
        }
        val end = confirmedEnd ?: edges.lastOrNull { abs(it - right) <= margin } ?: return null
        val start = edges.first().takeIf { abs(it - left) <= margin } ?: left
        val aligned = listOf(start) + edges.filter { it > start + margin && it < end - endMargin } + end
        return staff.copy(edges = aligned)
    }
}

internal object PdfRasterLayout {
    private data class Grid(val rows: List<Int>, val strength: Double, val inferred: Boolean = false)

    fun staves(image: PdfRasterImage, recoverFaintStrings: Boolean = false): List<RasterTabStaff> {
        val contrast = DoubleArray(image.height) { y -> (0 until image.width).sumOf { x -> image[x, y] } / 255.0 }
        val peaks = peaks(contrast, image.width * 0.17, 3)
        val grids = ArrayList<Grid>()
        val minGap = (image.width * 0.0055).coerceAtLeast(7.0)
        val maxGap = (image.width * 0.045).coerceAtMost(110.0)
        val patterns = 5 downTo 3
        for ((i, top) in peaks.withIndex()) {
            for (j in i + 1 until peaks.size) {
                val gap = peaks[j] - top
                if (gap > maxGap) break
                if (gap < minGap) continue
                // Use the first and last row to estimate the spacing at subpixel precision.
                for (intervals in patterns) {
                    // Thick lines can shift the first peak by a few pixels.
                    // Don't multiply that rounding error by five and reject
                    // the entire TAB before testing its actual row spacing.
                    val tolerance = if (intervals == 5) maxOf(8.0, gap * intervals / 9.0) else 8.0
                    for (last in peaks.filter { abs(it - top - gap * intervals) <= tolerance }) {
                        val step = (last - top).toDouble() / intervals
                        val rows = (0..intervals).map { row -> peaks.minBy { abs(it - top - step * row) } }
                        val errors = rows.mapIndexed { row, y -> abs(y - top - step * row) }
                        if (rows.distinct().size != intervals + 1 || errors.any { it > maxOf(1.75, step * 0.1) }) continue
                        val strength = rows.sumOf { contrast[it] / image.width } - errors.sum() * 0.15
                        if (hasExtraLine(rows, step, peaks)) continue
                        // Don't sample every other string or bridge unrelated systems.
                        if (intervals < 5 && peaks.any { p -> p in top..last && rows.none { abs(p - it) < step * 0.20 } }) continue
                        grids.add(Grid(rows, strength))
                        if (intervals == 4 && recoverFaintStrings) {
                            val ends = listOf((top - step).roundToInt(), (last + step).roundToInt())
                            for ((endIndex, expected) in ends.withIndex()) {
                                val y = (expected - 1..expected + 1).filter { it in 0 until image.height }
                                    .maxByOrNull { contrast[it] } ?: continue
                                if (contrast[y] < image.width * 0.014) continue
                                val extended = if (endIndex == 0) listOf(y) + rows else rows + y
                                if (!hasExtraLine(extended, step, peaks)) grids.add(Grid(extended, strength, inferred = true))
                            }
                        }
                    }
                }
            }
        }
        val accepted = ArrayList<RasterTabStaff>()
        for (grid in grids.sortedWith(compareByDescending<Grid> { it.rows.size }.thenBy { it.inferred }.thenByDescending { it.strength })) {
            if (accepted.any { it.top <= grid.rows.last() && grid.rows.first() <= it.bottom }) continue
            val edges = edges(image, grid.rows, recoverFaintStrings || grid.rows.size < 6) ?: continue
            val staff = RasterTabStaff(grid.rows, edges)
            // An ordinary five-line staff must never qualify as a six-line TAB system.
            if (grid.inferred && !listOf(edges.first(), edges.last()).all { fullHeightEdge(image, staff, it) }) continue
            if (staff.rows.size == 5 && !hasTabGaps(image, staff)) continue
            accepted.add(staff)
        }
        return accepted.sortedBy { it.top }
    }

    // Unlike noteheads on a conventional stave, fret numbers interrupt the
    // line on both sides. Look for a digit-sized island between two gaps.
    fun hasTabGaps(image: PdfRasterImage, staff: RasterTabStaff): Boolean {
        val g = staff.gap
        val margin = (g * 0.09).roundToInt().coerceAtLeast(1)
        val band = (g * 0.16).roundToInt().coerceAtLeast(margin)
        for (row in staff.rows) {
            var end = staff.edges.first()
            var before = 0
            var start = end
            var ink = true
            for (x in staff.edges.first()..staff.edges.last()) {
                // A nearby beam may shift the chosen peak. A printed fret
                // must interrupt the full string, including the line edges.
                val dark = (row - band..row + band).any { image[x, it] >= 75 }
                if (ink == dark) continue
                if (dark) {
                    val width = end - start
                    if (before >= margin && x - end >= margin && width / g in 0.07..1.35 &&
                        listOf(-1, 1).all { side ->
                            val y = row + (side * g * 0.23).roundToInt()
                            (start - margin..end + margin).any { image[it, y] >= 75 }
                        }) return true
                    before = x - end
                    start = x
                } else end = x
                ink = dark
            }
        }
        return false
    }

    private fun hasExtraLine(rows: List<Int>, gap: Double, peaks: List<Int>): Boolean =
        peaks.any { abs(it - (rows.first() - gap)) < gap * 0.13 || abs(it - (rows.last() + gap)) < gap * 0.13 }

    private fun fullHeightEdge(image: PdfRasterImage, staff: RasterTabStaff, edge: Int): Boolean {
        val tolerance = (staff.gap * 0.15).roundToInt().coerceAtLeast(2)
        return (edge - tolerance..edge + tolerance).any { x ->
            val covered = (staff.top..staff.bottom).filter { y -> maxOf(image[x - 1, y], image[x, y], image[x + 1, y]) >= 75 }
            covered.size >= (staff.bottom - staff.top) * 0.77 &&
                covered.first() <= staff.top + tolerance && covered.last() >= staff.bottom - tolerance &&
                covered.zipWithNext().none { (a, b) -> b - a > staff.gap * 0.45 }
        }
    }

    private fun extendsIntoRhythmLane(image: PdfRasterImage, staff: RasterTabStaff, x: Int): Boolean {
        val g = staff.gap
        val from = staff.bottom + (g * 0.14).roundToInt().coerceAtLeast(2)
        val to = staff.bottom + (g * 1.10).roundToInt()
        return (from..to).count { y -> maxOf(image[x - 1, y], image[x, y], image[x + 1, y]) >= 75 } >=
            (to - from + 1) * 0.87
    }

    private fun edges(image: PdfRasterImage, grid: List<Int>, verifyInterior: Boolean): List<Int>? {
        val top = grid.first()
        val bottom = grid.last()
        val gap = (bottom - top).toDouble() / grid.lastIndex
        val offLine = (top + 2 until bottom - 1).filter { y -> grid.none { abs(y - it) <= 1 } }
        if (offLine.size < 15) return null
        val thirds = offLine.chunked((offLine.size + 2) / 3)
        val darkness = DoubleArray(image.width) { x ->
            if (thirds.any { band -> band.sumOf { image[x, it] } < 255 * band.size * 0.21 }) 0.0
            else offLine.sumOf { image[x, it] } / (255.0 * offLine.size)
        }
        val vertical = peaks(darkness, 0.33, (gap * 0.48).roundToInt().coerceAtLeast(3))
        val minimum = (gap * 0.9).roundToInt().coerceAtLeast(8)
        val support = BooleanArray(image.width) { x -> grid.sumOf { y -> maxOf(image[x, y - 1], image[x, y], image[x, y + 1]) } > 250 }
        val staffStart = (0..image.width - minimum).firstOrNull { x ->
            (x until x + minimum).count { support[it] } >= minimum * 0.87
        } ?: return null
        val staffEnd = (image.width - 1 downTo minimum).firstOrNull { x ->
            (x - minimum + 1..x).count { support[it] } >= minimum * 0.87
        } ?: return null
        val left = vertical.minByOrNull { abs(it - staffStart) }?.takeIf { abs(it - staffStart) < gap } ?: staffStart
        val right = vertical.minByOrNull { abs(it - staffEnd) }?.takeIf { abs(it - staffEnd) < gap } ?: staffEnd
        if (right - left < image.width * 0.26) return null
        val staff = RasterTabStaff(grid, listOf(left, right))
        val interior = vertical.filter {
            it >= left + gap * 3.3 && it < right - gap * 0.55 &&
                (!verifyInterior || fullHeightEdge(image, staff, it) && !extendsIntoRhythmLane(image, staff, it))
        }
        return listOf(left) + interior + right
    }

    fun peaks(values: DoubleArray, threshold: Double, separation: Int): List<Int> {
        val result = ArrayList<Int>()
        var x = 0
        while (x < values.size) {
            if (values[x] < threshold) { x++; continue }
            var best = x
            while (++x < values.size && values[x] >= threshold) if (values[x] > values[best]) best = x
            val last = result.lastOrNull()
            if (last != null && best - last < separation) {
                if (values[best] > values[last]) result[result.lastIndex] = best
            } else result.add(best)
        }
        return result
    }
}
