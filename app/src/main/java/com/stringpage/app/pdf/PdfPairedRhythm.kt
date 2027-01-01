package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Match TAB columns to the companion five-line staff and read its visible rests. */
internal object PdfPairedRhythm {
    data class Staff(val top: Int, val gap: Double)
    data class Stem(val x: Int, val tip: Int, val headY: Double, val sign: Int, val open: Boolean)
    private data class Event(val x: Double, val beat: PdfTabBeat, val stem: Stem? = null)
    private val placeholder = listOf(PdfTabNote(1, 0))

    fun read(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int, onsets: List<Double>,
             meter: PdfMeter): List<PdfTabBeat>? =
        readEvents(image, staff, left, right, onsets, meter)?.takeIf { it.size == onsets.size }
            ?.map { it.copy(notes = emptyList()) }

    /** Each non-empty event stands for one TAB group. A null meter lets the caller validate a pickup. */
    fun readEvents(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int, onsets: List<Double>,
                   meter: PdfMeter?): List<PdfTabBeat>? {
        if (onsets.isEmpty() || onsets.size > 64 || onsets.any { it <= left || it >= right || !it.isFinite() } ||
            onsets.zipWithNext().any { (a, b) -> a >= b }) return null
        val upper = findStaff(image, staff, left, right) ?: return null
        val g = upper.gap
        val stems = onsets.map { x -> stem(image, upper, x, left, right, staff.top) ?: return null }
        if (stems.zipWithNext().any { (a, b) -> b.x - a.x < g * 1.25 }) return null
        val beams = IntArray(stems.size)
        for ((index, s) in stems.withIndex()) {
            val t = stems.getOrNull(index + 1) ?: break
            if (s.sign != t.sign || abs(t.tip - s.tip) > (t.x - s.x) * 0.42 + g * 0.2) continue
            if (!beam(image, g, s, t, 0.12, 0.88, 0)) continue
            beams[index] = maxOf(beams[index], layers(image, g, s, t, false))
            beams[index + 1] = maxOf(beams[index + 1], layers(image, g, s, t, true))
        }
        val notes = stems.mapIndexed { index, s ->
            val dot = hasDot(image, upper, s, right)
            val duration = when {
                beams[index] > 0 -> 4 shl beams[index]
                s.open -> 2
                hasDoubleFlag(image, s, g) -> 16
                hasFlag(image, s, g) -> 8
                else -> 4
            }
            Event(s.x.toDouble(), PdfTabBeat(duration, placeholder, dots = if (dot) 1 else 0), s)
        }
        val rests = readRests(image, upper, left, right, stems, beams)
        val events = (notes + rests).sortedBy { it.x }
        if (events.size > 64) return null
        val beats = tuplets(image, upper, events)
        return beats.takeIf { meter == null || pdfBeatsFit(it, meter) }
    }

    // Test the ink between note columns, sampling in the spaces, not on the staff
    // lines. A shortfall in the bar length alone is never evidence of a rest.
    private fun readRests(img: PdfRasterImage, staff: Staff, left: Int, right: Int,
                          stems: List<Stem>, beams: IntArray): List<Event> {
        val g = staff.gap
        val candidates = ArrayList<Pair<Event, Double>>()
        val inset = (g * .85).roundToInt()
        // The loop of a treble clef can resemble an eighth rest. It spans
        // beyond both outer staff lines, unlike an isolated rest.
        val clef = stems.first().x - left > 4 * g &&
            density(img, left + 2 * g, staff.top - .8 * g, 3 * g, .8 * g) > .10 &&
            density(img, left + 2 * g, staff.top + 4.65 * g, 3 * g, .7 * g) > .10
        val start = left + if (clef) (3.5 * g).roundToInt() else inset
        for (x in start..right - inset) {
            if (stems.any { abs(x - it.x) < g * 1.15 || abs(x - it.x - it.sign * g * .6) < g * 1.15 }) continue
            fun ink(dx: Double, dy: Double, w: Double = .38, h: Double = .36) =
                density(img, x + dx * g, staff.top + dy * g, w * g, h * g)
            fun candidate(denominator: Int, score: Double, y: Double) {
                val dot = dotNear(img, staff, x + 1.24 * g, staff.top + y * g, right)
                candidates.add(Event(x.toDouble(), PdfTabBeat(denominator, emptyList(), dots = if (dot) 1 else 0)) to score)
            }
            // A half rest sits on the middle line with air on either side.
            val block = ink(0.0, 1.69, 1.24, .36)
            if (block >= .76 && ink(0.0, 1.21, 1.1, .19) < .23 && ink(0.0, 2.34, 1.1, .31) < .15 &&
                ink(-.93, 1.67) < .18 && ink(.93, 1.67) < .18) candidate(2, block, 1.5)
            // The zigzag of a quarter rest changes direction above and below
            // the middle line and curls to the left under the fourth line.
            val knee = ink(.20, 1.36)
            if (knee > .44 && ink(-.48, 1.34) < .18 && ink(.48, 1.80) < .25 && ink(.38, 3.29) < .22) {
                val turn = ink(-.16, 1.78)
                val curl = ink(-.25, 2.65)
                val end = ink(-.27, 3.24)
                val hook = ink(-.1, .78)
                if (turn > .46 && curl > .42 && end > .22 && hook > .18 && ink(.05, 2.34) > .25) {
                    candidate(4, (knee + turn + curl + end + hook) / 5, 1.5)
                }
            }
            // An eighth rest has a filled bulb on the left and a thin sloping
            // tail. A sixteenth rest adds another bulb one space higher.
            for (row in -2..2) {
                val y = row + .5
                val bulb = ink(-.27, y)
                if (bulb < .60 || ink(-.28, y + .82) > .19 || ink(.89, y + .30) > .19) continue
                val tail = ink(.43, y, .42, .40)
                val middle = ink(.21, y + .79, .40, .27)
                val end = ink(.05, y + 1.28, .40, .28)
                if (tail < .23 || middle < .21 || end < .23 || ink(-.20, y + 1.95) > .25) continue
                val second = ink(.02, y - 1) > .50 && ink(.72, y - 1) > .23
                // At the cropped top of a system only the start of the
                // second hook may survive. Require two beams across the rest.
                val clipped = !second && y < 0 && ink(.56, y - .40, .28, .20) > .32 &&
                    stems.zipWithNext().withIndex().any { (i, adjacent) ->
                        val (a, b) = adjacent
                        a.x < x && x < b.x && beams[i] == 2 && beams[i + 1] == 2 && a.sign == b.sign &&
                            beam(img, g, a, b, .12, .88, 1)
                    }
                if (!second && (row !in -2..1 || ink(.02, y - 1) > .23)) continue
                candidate(if (second || clipped) 16 else 8, (bulb + tail + middle + end) / 4, y)
            }
        }
        val rests = ArrayList<Event>()
        for ((event, _) in candidates.sortedByDescending { it.second }) {
            if (rests.none { abs(it.x - event.x) < g }) rests.add(event)
        }
        return rests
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

    // Thick rules on printed scores can have a beam or a notehead on either
    // edge. Use the centre of each continuous rule, not the darkest edge.
    // Require a barline joining the staves so adjacent independent TAB parts
    // aren't mistaken for a single system.
    fun joinedNotation(img: PdfRasterImage, tab: RasterTabStaff): Staff? {
        val g = tab.gap
        val edge = tab.edges.first()
        val margin = (g * .4).roundToInt()
        val x0 = edge + margin
        val x1 = tab.edges.last() - margin
        if (x1 - x0 < g * 6) return null
        val rows = ArrayList<Int>()
        val last = tab.top - (g * 1.35).roundToInt()
        var first = -1
        for (y in maxOf(0, tab.top - (g * 13).roundToInt())..last) {
            var gaps = 0
            val continuous = y < last && (x0..x1).all { x -> img[x, y] >= 58 || ++gaps <= 2 }
            if (continuous && first < 0) first = y
            if (!continuous && first >= 0) {
                rows.add((first + y - 1) / 2)
                first = -1
            }
        }
        for (i in rows.lastIndex downTo 4) {
            val top = rows[i - 4]
            val gap = (rows[i] - top) / 4.0
            if (gap < 5 || gap / g !in 0.48..0.88) continue
            if ((1..3).any { abs(rows[i - 4 + it] - top - it * gap) > maxOf(1.5, gap * .1) }) continue
            if (rows.any { abs(it - top + gap) < gap * .18 || abs(it - rows[i] - gap) < gap * .18 }) continue
            val radius = (g * .15).roundToInt()
            if ((edge - radius..edge + radius).any { x ->
                    (rows[i]..tab.top).count { y -> img[x, y] >= 58 } >= (tab.top - rows[i]) * .97
                }) return Staff(top, gap)
        }
        return null
    }

    // Locate a separate five-line grid. Never treat five of another TAB's six strings as notation.
    fun findStaff(img: PdfRasterImage, tab: RasterTabStaff, left: Int, right: Int): Staff? {
        if (tab.edges.size < 2 || tab.rows.size !in 4..6 || tab.top < 0 || tab.bottom >= img.height ||
            tab.gap < 6 || left < 0 || right > img.width || right <= left) return null
        val g = tab.gap
        val x0 = maxOf(tab.edges.first(), left - (g * 18).roundToInt(), 0)
        val x1 = minOf(tab.edges.last(), right + (g * 18).roundToInt(), img.width)
        if (x1 - x0 < 6 * g) return null
        val y0 = maxOf(0, tab.top - (g * 13).roundToInt())
        val y1 = tab.top - (g * 1.35).roundToInt()
        if (y1 <= y0) return null
        val ink = DoubleArray(y1 - y0) { y -> (x0 until x1).sumOf { x -> img[x, y + y0] } / (255.0 * (x1 - x0)) }
        // Dense chords produce peaks from short ledger lines. They do not run
        // continuously across the system like a sixth ruled line would.
        val rows = PdfRasterLayout.peaks(ink, 0.30, (g * 0.28).roundToInt()).map { it + y0 }.filter { y ->
            (x0 until x1).count { x -> maxOf(img[x, y - 1], img[x, y], img[x, y + 1]) >= 58 } >= (x1 - x0) * .70
        }
        for (top in rows.asReversed()) {
            for (bottom in rows.asReversed()) {
                val gap = (bottom - top) / 4.0
                if (gap < 5 || gap / g !in 0.48..1.05) continue
                fun present(i: Int) = rows.any { abs(it - top - i * gap) <= maxOf(1.0, gap * 0.13) }
                if ((1..3).all(::present) && !present(-1) && !present(5)) return Staff(top, gap)
            }
        }
        return joinedNotation(img, tab)
    }

    fun stem(img: PdfRasterImage, staff: Staff, x: Double, left: Int, right: Int, tabTop: Int): Stem? {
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
                            val anchor = (if (sign > 0) start else end) + g * sign * 0.48
                            val cx = px + sign * g * .63
                            var head = anchor
                            var shape = density(img, cx, head, 0.98 * g, 0.76 * g)
                            // A slur crossing the stem or a clipped head can move its
                            // endpoint by half a space. Require a solid oval nearby.
                            if (shape in .30..0.78) for (dy in listOf(-.48, -.25, .25, .48)) {
                                val shifted = anchor + g * dy
                                val fill = density(img, cx, shifted, .98 * g, .76 * g)
                                if (fill > maxOf(shape, .78)) {
                                    head = shifted
                                    shape = fill
                                }
                            }
                            // A white vertical stripe in a captured score can mask
                            // a section of the notehead as well as the ruled lines.
                            if (shape in .50..0.69 && head in staff.top.toDouble()..staff.top + 4 * g &&
                                density(img, cx - .30 * g, head, .24 * g, .65 * g) > .8 &&
                                density(img, cx + .42 * g, head, .24 * g, .45 * g) > .6 &&
                                (-2..2).any { d -> density(img, cx + d * .1 * g, head, .16 * g, 1.40 * g) < .05 }) shape = .71
                            if (shape in .42..0.65 && sign > 0 && head < staff.top - g &&
                                density(img, cx, start + g * .15, g * .86, g * .28) >= .79 &&
                                density(img, cx, start - g * .20, g * .86, g * .28) < .10 &&
                                density(img, cx, start + g * .75, g * .86, g * .26) < .15) {
                                head = start.toDouble()
                                shape = .81
                            }
                            if (shape < 0.43) continue
                            // A staff line can cross the hole in an open notehead.
                            val open = shape < 0.70 && (-2..2).any { offset ->
                                density(img, px + sign * g * 0.64, head + offset * g * 0.15, 0.35 * g, 0.19 * g) < 0.43
                            }
                            if (!open && shape < 0.69) continue
                            // When TAB is aligned to head centres the far end of
                            // a double beam can look like an upside-down head.
                            val misaligned = if (abs(px - x) > .30 * g && abs(cx - x) > .90 * g) .42 else 0.0
                            val score = shape + ink / (length * 255.0) - abs(px - x) / g * 0.24 - misaligned +
                                (length / g).coerceAtMost(6.5) * 0.11
                            // At a chord, a thick column through stacked heads can
                            // end before the real (thinner) stem does.
                            val sameHead = best?.takeIf { it.sign == sign && abs(it.x - px) < .32 * g &&
                                abs(it.headY - head) < .35 * g && abs(tip - it.tip) > 1.5 * g }
                            val better = if (sameHead != null) sign * (tip - sameHead.tip) > 0 else score > bestScore
                            if (better) {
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

    // A printed 3 can span equal notes, a group containing a rest or two
    // unequal values (e.g. quarter + eighth). Do not infer it from bar length.
    private fun tuplets(img: PdfRasterImage, staff: Staff, events: List<Event>): List<PdfTabBeat> {
        val beats = events.map { it.beat }.toMutableList()
        var i = 0
        while (i < beats.lastIndex) {
            val a = beats[i].denominator
            val b = beats[i + 1].denominator
            val count = when {
                a == b && beats.getOrNull(i + 2)?.denominator == a -> 3
                a == 2 * b || b == 2 * a -> 2
                else -> 0
            }
            if (count > 0 && (i until i + count).none { beats[it].dots != 0 } &&
                hasTuplet(img, staff, events.subList(i, i + count))) {
                for (k in i until i + count) beats[k] = beats[k].copy(triplet = true)
                i += count
            } else i++
        }
        return beats
    }

    private fun hasTuplet(img: PdfRasterImage, staff: Staff, group: List<Event>): Boolean {
        val g = staff.gap
        val x = (group.first().x + group.last().x) / 2.0
        val stems = group.mapNotNull { it.stem }
        val sign = stems.firstOrNull()?.sign ?: return false
        if (stems.any { it.sign != sign }) return false
        val edge = if (sign > 0) staff.top + 4 * g else staff.top.toDouble()
        val outer = maxOf(0.0, (stems.map { it.tip }.average() - edge) * sign)
        val y0 = edge + sign * g * .14
        val y1 = edge + sign * (outer + g * 3.45)
        val zone = RasterBox((x - g * 1.65).roundToInt(), minOf(y0, y1).roundToInt(),
            (x + g * 1.65).roundToInt(), maxOf(y0, y1).roundToInt())
        return img.filter(zone).components(91).any { box ->
            if (box.width / g !in .50..1.45 || box.height / g !in .90..1.85 ||
                abs(box.midX - x) > g * (if (group.size == 2 || group.size > stems.size) .94 else .66) ||
                (box.midY - edge) * sign !in outer - g * .12..outer + g * 2.35) return@any false
            val w = box.width.toDouble()
            val h = box.height.toDouble()
            // A three has lobes at both ends with an indentation at the left.
            if (density(img, box.midX, box.top + h * .12, w * .70, h * .23) < .24 ||
                density(img, box.midX, box.top + h * .87, w * .70, h * .24) < .20 ||
                density(img, box.left + w * .13, box.midY, w * .24, h * .30) > .55) return@any false
            if (group.size == 3) return@any true
            // Mixed values require a bracket on both sides of the 3.
            listOf(-1, 1).all { side ->
                val bx = box.midX + side * g * 1.25
                (-4..4).any { dy ->
                    density(img, bx, box.midY + dy * g * .09, g * .60, g * .16) > .26
                }
            }
        }
    }

    // A detached eighth has a horizontal hook near the tip and a rising stroke on the right.
    private fun hasFlag(img: PdfRasterImage, s: Stem, g: Double): Boolean {
        val hook = density(img, s.x + g * 0.52, s.tip - s.sign * 0.33 * g, g * 0.73, g * 0.48)
        val raised = density(img, s.x + g * 0.40, s.tip - s.sign * .90 * g, g * .36, g * .40)
        if (hook < 0.24 && raised < .52) return false
        val inside = if (raised >= .52) .50 else .86
        val length = (g * 1.10).roundToInt()
        return (0..length).count { dy ->
            val y = s.tip - s.sign * ((g * 0.86).roundToInt() + dy)
            ((s.x + g * inside).roundToInt()..(s.x + g * 1.72).roundToInt()).any { x -> img[x, y] >= 90 }
        } >= length * 0.70
    }

    private fun hasDoubleFlag(img: PdfRasterImage, s: Stem, g: Double): Boolean {
        // Look for both curved strokes with a light valley between them. Staff
        // lines are thinner and do not run up along the outside of the flag.
        fun ink(dx: Double, distance: Double, width: Double, height: Double) =
            density(img, s.x + dx * g, s.tip - s.sign * distance * g, g * width, g * height)
        if (ink(1.02, 1.52, .38, 1.10) < .29) return false
        for (d in listOf(.88, .78, .68, .98)) {
            if (ink(.54, d, .25, .30) > .58 && ink(.54, d + .79, .25, .30) > .58 &&
                ink(.61, d + .40, .18, .16) < .45) return true
        }
        return false
    }

    private fun hasDot(img: PdfRasterImage, staff: Staff, stem: Stem, right: Int): Boolean {
        val g = staff.gap
        val x = stem.x + g * (0.65 * stem.sign + 1.35)
        return dotNear(img, staff, x, stem.headY, right)
    }

    private fun dotNear(img: PdfRasterImage, staff: Staff, x: Double, y: Double, right: Int): Boolean {
        val g = staff.gap
        if (x + g * 0.35 > right) return false
        val zone = RasterBox((x - g * 0.7).roundToInt(), (y - g * 1.4).roundToInt(),
            (x + g * 0.7).roundToInt(), (y + g * 1.4).roundToInt())
        val dots = img.filter(zone) { _, py ->
            val line = ((py - staff.top) / g).roundToInt()
            line in 0..4 && abs(py - staff.top - line * g) < g * 0.12
        }
        return dots.components(120).any { box ->
            box.left > zone.left && box.right < zone.right && box.top > zone.top && box.bottom < zone.bottom &&
                box.width / g in 0.24..0.7 && box.height / g in 0.24..0.7 && abs(box.midY - y) < g * 0.96 &&
                density(img, box.midX + 0.5, box.midY + 0.5, box.width.toDouble(), box.height.toDouble()) >= 0.52
        }
    }
}
