package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Only borrow durations when every TAB column has a corresponding stem and the bar balances. */
internal object PdfPairedRhythm {
    private data class Staff(val top: Int, val gap: Double)
    private data class Stem(val x: Int, val tip: Int, val headY: Double, val sign: Int, val open: Boolean)

    fun read(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int, onsets: List<Double>,
             meter: PdfMeter): List<PdfTabBeat>? {
        if (onsets.isEmpty() || onsets.size > 64 || staff.edges.size < 2 || staff.rows.size !in 4..6 ||
            staff.gap < 6 || left < 0 || right > image.width || right <= left || onsets.any { it <= left || it >= right || !it.isFinite() }) return null
        val upper = findStaff(image, staff, left, right) ?: return null
        val g = upper.gap
        val stems = onsets.map { x -> stem(image, upper, x, left, right, staff.top) ?: return null }
        if (stems.zipWithNext().any { (a, b) -> b.x - a.x < g * 1.25 }) return null
        val beams = IntArray(stems.size)
        val linked = BooleanArray(stems.size)
        for ((index, s) in stems.withIndex()) {
            val t = stems.getOrNull(index + 1) ?: break
            if (s.sign != t.sign || s.open || t.open || abs(t.tip - s.tip) > (t.x - s.x) * 0.42 + g * 0.2) continue
            if (!beam(image, g, s, t, 0.12, 0.88, 0)) continue
            linked[index] = true
            beams[index] = maxOf(beams[index], layers(image, g, s, t, false))
            beams[index + 1] = maxOf(beams[index + 1], layers(image, g, s, t, true))
        }
        val triplet = BooleanArray(stems.size)
        for (i in 0 until stems.size - 2) {
            if ((i > 0 && linked[i - 1]) || !linked[i] || !linked[i + 1] || linked[i + 2]) continue
            if (beams[i] == beams[i + 1] && beams[i] == beams[i + 2] && hasTuplet(image, stems[i], stems[i + 2], g)) {
                for (j in i..i + 2) triplet[j] = true
            }
        }
        val beats = stems.mapIndexed { index, s ->
            val dot = hasDot(image, upper, s, right)
            val duration = when {
                s.open -> 2
                beams[index] == 0 && hasFlag(image, s, g) -> 8
                else -> 4 shl beams[index]
            }
            PdfTabBeat(duration, emptyList(), triplet[index], if (dot) 1 else 0)
        }
        return beats.takeIf { pdfBeatsFit(it, meter) }
    }

    // A courtesy time signature can occupy the very end of the upper staff. Only
    // remove its narrow TAB margin if both halves contain ink and the TAB is blank.
    fun isCourtesyMargin(image: PdfRasterImage, tab: RasterTabStaff, left: Int, right: Int): Boolean {
        val gap = tab.gap
        val inset = (gap * .18).roundToInt()
        val from = left + inset
        val to = right - inset
        if (to - from < gap * .5 || right - left > gap * 1.95) return false
        for (y in tab.top - (gap * .45).roundToInt()..tab.bottom + (gap * 2.4).roundToInt()) {
            if (tab.rows.any { abs(it - y) <= gap * .14 }) continue
            if ((from..to).any { image[it, y] > 110 }) return false
        }
        // Some renderers extend the five ruled lines without drawing an end barline.
        val openEnd = (right - inset..right + inset).none { x ->
            (tab.top..tab.bottom).count { y -> image[x, y] > 75 } >= (tab.bottom - tab.top) * .68
        }
        if (!openEnd) return false
        val start = maxOf(0, tab.top - (gap * 13).roundToInt())
        val height = tab.top - (gap * 1.35).roundToInt() - start
        if (height <= 0) return false
        val rows = DoubleArray(height) { y ->
            (from..to).count { x -> image[x, start + y] >= 92 }.toDouble() / (to - from + 1)
        }
        val peaks = PdfRasterLayout.peaks(rows, .83, (gap * .3).roundToInt())
        return peaks.windowed(5).any { grid ->
            val spacing = (grid.last() - grid.first()) / 4.0
            spacing / gap in .48..1.05 && grid.zipWithNext().all { (y0, y1) ->
                abs(y1 - y0 - spacing) <= maxOf(1.0, spacing * .15) && rows[(y0 + y1) / 2] >= .14
            }
        }
    }

    // Locate a separate five-line grid. Never treat five of another TAB's six strings as notation.
    private fun findStaff(img: PdfRasterImage, tab: RasterTabStaff, left: Int, right: Int): Staff? {
        val g = tab.gap
        val x0 = maxOf(tab.edges.first(), left - (g * 18).roundToInt(), 0)
        val x1 = minOf(tab.edges.last(), right + (g * 18).roundToInt(), img.width)
        if (x1 - x0 < 6 * g) return null
        val y0 = maxOf(0, tab.top - (g * 13).roundToInt())
        val y1 = tab.top - (g * 1.35).roundToInt()
        if (y1 <= y0) return null
        val ink = DoubleArray(y1 - y0) { y -> (x0 until x1).sumOf { x -> img[x, y + y0] } / (255.0 * (x1 - x0)) }
        val rows = PdfRasterLayout.peaks(ink, 0.35, (g * 0.28).roundToInt()).map { it + y0 }
        for (top in rows.asReversed()) {
            for (bottom in rows.asReversed()) {
                val gap = (bottom - top) / 4.0
                if (gap < 5 || gap / g !in 0.48..1.05) continue
                fun present(i: Int) = rows.any { abs(it - top - i * gap) <= maxOf(1.0, gap * 0.13) }
                if ((1..3).all(::present) && !present(-1) && !present(5)) return Staff(top, gap)
            }
        }
        return null
    }

    private fun stem(img: PdfRasterImage, staff: Staff, x: Double, left: Int, right: Int, tabTop: Int): Stem? {
        val g = staff.gap
        val top = maxOf(0, (staff.top - 6.0 * g).roundToInt())
        val bottom = minOf((tabTop - g).roundToInt(), (staff.top + 8.5 * g).roundToInt())
        var best: Stem? = null
        var bestScore = 0.0
        for (px in maxOf(left + 1, (x - g * 0.87).roundToInt())..minOf(right - 1, (x + g * 0.87).roundToInt())) {
            var start = -1
            var end = -1
            var ink = 0
            for (y in top..bottom + 1) {
                val strength = maxOf(img[px, y], (img[px - 1, y] + img[px + 1, y]) / 2)
                if (y <= bottom && strength >= 50) {
                    if (start < 0) start = y
                    end = y
                    ink += img[px, y]
                } else if (start >= 0 && (y > bottom || y - end > g * 0.13)) {
                    val length = end - start + 1
                    if (length / g in 2.5..9.0) {
                        for (sign in listOf(1, -1)) {
                            val tip = if (sign > 0) end else start
                            val head = (if (sign > 0) start else end) + g * sign * 0.48
                            val shape = density(img, px + sign * g * 0.63, head, 0.98 * g, 0.76 * g)
                            if (shape < 0.43) continue
                            // A staff line can cross the hole in an open notehead.
                            val open = shape < 0.70 && (-1..1).any { offset ->
                                density(img, px + sign * g * 0.64, head + offset * g * 0.15, 0.35 * g, 0.19 * g) < 0.43
                            }
                            if (!open && shape < 0.69) continue
                            val score = shape + ink / (length * 255.0) - abs(px - x) / g * 0.24 +
                                (length / g).coerceAtMost(6.5) * 0.11
                            if (score > bestScore) {
                                best = Stem(px, tip, head, sign, open)
                                bestScore = score
                            }
                        }
                    }
                    start = -1
                    ink = 0
                }
            }
        }
        return best
    }

    private fun density(img: PdfRasterImage, x: Double, y: Double, w: Double, h: Double): Double {
        val x0 = (x - w / 2).roundToInt()
        val y0 = (y - h / 2).roundToInt()
        val width = w.roundToInt().coerceAtLeast(1)
        val height = h.roundToInt().coerceAtLeast(1)
        var sum = 0
        for (py in y0 until y0 + height) for (px in x0 until x0 + width) sum += img[px, py]
        return sum / (255.0 * width * height)
    }

    private fun layers(img: PdfRasterImage, g: Double, a: Stem, b: Stem, end: Boolean): Int {
        val from = minOf(0.12, g * 0.31 / (b.x - a.x))
        val to = minOf(0.48, g * 1.25 / (b.x - a.x))
        for (layer in 1..2) {
            if (!beam(img, g, a, b, if (end) 1 - to else from, if (end) 1 - from else to, layer)) return layer
        }
        return 3
    }

    // Follow the slope between stem tips, so an ordinary thin staff line cannot look like a beam.
    private fun beam(img: PdfRasterImage, g: Double, a: Stem, b: Stem, from: Double, to: Double, layer: Int): Boolean {
        val distance = b.x - a.x
        val start = (distance * from).roundToInt().coerceAtLeast(1)
        val end = (distance * to).roundToInt().coerceAtMost(distance - 1)
        if (end <= start) return false
        for (offset in listOf(0.25, 0.10, 0.40)) {
            var good = 0
            for (dx in start..end) {
                val y = a.tip + (b.tip - a.tip) * dx.toDouble() / distance - a.sign * g * (layer * 0.81 + offset)
                if (density(img, a.x + dx + 0.5, y + 0.5, 1.0, g * 0.46) > 0.55) good++
            }
            if (good >= (end - start + 1) * 0.80) return true
        }
        return false
    }

    private fun hasTuplet(img: PdfRasterImage, a: Stem, b: Stem, g: Double): Boolean {
        val x = (a.x + b.x) / 2.0
        val y = (a.tip + b.tip) / 2.0 + a.sign * g * 1.55
        val zone = RasterBox((x - g).roundToInt(), (y - g * 1.1).roundToInt(),
            (x + g).roundToInt(), (y + g * 1.1).roundToInt())
        return img.filter(zone).components(91).any { box ->
            box.width / g in 0.48..1.44 && box.height / g in 0.86..1.85 && abs(box.midX - x) < 0.57 * g
        }
    }

    // A detached eighth has a horizontal hook near the tip and a rising stroke on the right.
    private fun hasFlag(img: PdfRasterImage, s: Stem, g: Double): Boolean {
        val hook = density(img, s.x + g * 0.52, s.tip - s.sign * 0.33 * g, g * 0.73, g * 0.48)
        if (hook < 0.24) return false
        val length = (g * 1.10).roundToInt()
        return (0..length).count { dy ->
            val y = s.tip - s.sign * ((g * 0.86).roundToInt() + dy)
            ((s.x + g * 0.86).roundToInt()..(s.x + g * 1.72).roundToInt()).any { x -> img[x, y] >= 90 }
        } >= length * 0.70
    }

    private fun hasDot(img: PdfRasterImage, staff: Staff, stem: Stem, right: Int): Boolean {
        val g = staff.gap
        val x = stem.x + g * (0.65 * stem.sign + 1.35)
        if (x + g * 0.35 > right) return false
        val zone = RasterBox((x - g * 0.7).roundToInt(), (stem.headY - g * 1.4).roundToInt(),
            (x + g * 0.7).roundToInt(), (stem.headY + g * 1.4).roundToInt())
        val dots = img.filter(zone) { _, y ->
            val line = ((y - staff.top) / g).roundToInt()
            line in 0..4 && abs(y - staff.top - line * g) < g * 0.12
        }
        return dots.components(120).any { box ->
            box.left > zone.left && box.right < zone.right && box.top > zone.top && box.bottom < zone.bottom &&
                box.width / g in 0.24..0.7 && box.height / g in 0.24..0.7 && abs(box.midY - stem.headY) < g * 0.96 &&
                density(img, box.midX + 0.5, box.midY + 0.5, box.width.toDouble(), box.height.toDouble()) >= 0.52
        }
    }
}
