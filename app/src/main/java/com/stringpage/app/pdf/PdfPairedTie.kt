package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Some TAB editions omit the second fret under a written tie. Require a second
 * stem with the same head height and an actual curved stroke between the heads. */
internal object PdfPairedTie {
    private data class Head(val x: Double, val y: Double, val sign: Int)
    private fun head(s: PdfPairedRhythm.Stem, g: Double) = Head(s.x + s.sign * g * .63, s.headY, s.sign)

    fun expand(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int,
               columns: List<Double>): List<Pair<Double, Int>>? {
        if (columns.isEmpty() || columns.size >= 64 || right <= left) return null
        val upper = PdfPairedRhythm.findStaff(image, staff, left, right) ?: return null
        val g = upper.gap
        fun stem(x: Double) = PdfPairedRhythm.stem(image, upper, x, left, right, staff.top)
        val output = ArrayList<Pair<Double, Int>>()
        for ((i, x) in columns.withIndex()) {
            output.add(x to i)
            val nextX = columns.getOrNull(i + 1)
            val end = nextX?.minus(g * 1.28) ?: right - g * .78
            if (end - x < g * 1.45) continue
            val first = stem(x) ?: return null
            var prev = head(first, g)
            val seen = mutableSetOf<Int>()
            var previousX = first.x
            for (pos in (x + 1.28 * g).roundToInt()..end.roundToInt() step (g * .27).roundToInt().coerceAtLeast(1)) {
                if (pos - previousX < g * 1.14) continue
                val s = stem(pos.toDouble()) ?: continue
                if (s.x - previousX < g * 1.48 || s.x > end || !seen.add(s.x)) continue
                val h = head(s, g)
                if (h.sign != prev.sign || abs(h.y - prev.y) > g * .62) continue
                // A line crossing the notehead can shift the stem's apparent end.
                val center = if (abs(h.y - prev.y) <= g * .35) h else {
                    val y = prev.y.roundToInt()
                    val x = h.x.roundToInt()
                    val band = (g * .31).roundToInt()
                    val dark = (y - band..y + band).count { py -> image[x, py] > 148 }
                    if (dark < (2 * band + 1) * .80) continue
                    h.copy(y = prev.y)
                }
                if (!curve(image, prev, center, g)) continue
                output.add(s.x.toDouble() to i)
                if (output.size > 64) return null
                previousX = s.x
                prev = center
            }
        }
        return output.takeIf { it.size > columns.size }
    }

    private fun curve(img: PdfRasterImage, a: Head, b: Head, g: Double): Boolean {
        val width = (b.x - a.x) / g
        if (width !in 1.48..10.0) return false
        val radius = (g * .11).roundToInt().coerceAtLeast(1)
        val side = (g * .41).roundToInt().coerceAtLeast(2)
        fun stroke(x: Double, y: Double): Int {
            val px = x.roundToInt()
            val py = y.roundToInt()
            var ink = 0
            for (dy in -radius..radius) ink = maxOf(ink, img[px, py + dy])
            return ink
        }
        // Sample arcs of different heights and end clearances. Requiring the arc
        // to fall away on both sides rejects staff lines, beams and ledger lines.
        for ((inset, ending) in listOf(.06 to .06, .42 to .42, .76 to .76, 1.8 to 1.1)) {
            if (width - inset - ending < 1.15) continue
            for (depth in 2..7) for (lift in 2..5) {
                val offset = depth * .20
                val rise = lift * .19
                if (offset + rise !in .68..2.05) continue
                var score = 0
                var edges = 0
                var mid = 0
                var strong = 0
                for (i in 0..12) {
                    val t = i / 12.0
                    val x = a.x + (inset + t * (width - inset - ending)) * g
                    val y = a.y + (b.y - a.y) * t - a.sign * g * (offset + rise * 4 * t * (1 - t))
                    val ink = stroke(x, y)
                    if (ink >= 99) {
                        score++
                        if (ink >= 160) strong++
                        if (i <= 2 || i >= 10) {
                            if (ink - stroke(x, y - a.sign * side) > 50) edges++
                        } else if (i in 4..8 && ink - stroke(x, y + a.sign * side) > 45) mid++
                    }
                }
                if (score >= 11 && strong >= 6 && edges >= 4 && mid >= 3) return true
            }
        }
        return false
    }
}
