package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Alternating stem directions alone do not prove that a measure has two voices.
 * Require a written rest in each silent layer and verify its alignment with the other layer. */
internal object PdfPairedVoices {
    fun read(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int,
             digits: PdfTabFretsOnly.Reading, meter: PdfMeter): PdfSplitVoices? {
        val columns = digits.centers
        if (digits.unread.isNotEmpty() || columns.size !in 2..64 || columns.size != digits.groups.size ||
            digits.groups.any { it.size != 1 || it.single().tied || it.single().dead } ||
            staff.rows.size !in 4..6 || staff.edges.size < 2 || staff.gap < 6 ||
            left < 0 || right > image.width || columns.any { !it.isFinite() || it <= left || it >= right }) return null
        val upper = PdfPairedRhythm.findStaff(image, staff, left, right) ?: return null
        val g = upper.gap
        if (columns.zipWithNext().any { (a, b) -> b - a < g * 1.6 }) return null
        // Some engravers align TAB numbers to the left edge of the notehead.
        // The upward stem is on the opposite side, about a notehead width away.
        val stems = columns.map { x ->
            val stem = PdfPairedRhythm.stem(image, upper, x, left, right, staff.top)
                ?: PdfPairedRhythm.stem(image, upper, x + g * 1.2, left, right, staff.top)
                    ?.takeIf { it.sign < 0 } ?: return null
            if (abs(stem.x + stem.sign * .62 * g - x) > .93 * g) return null
            stem
        }
        if (stems.zipWithNext().count { (a, b) -> a.sign != b.sign } != 1) return null
        val rhythm = PdfPairedRhythm.readEvents(image, staff, left, right, stems.map { it.x.toDouble() }, null)
            ?: return null
        if (rhythm.count { it.notes.isNotEmpty() } != columns.size) return null
        val top = ArrayList<PdfTabBeat>()
        val bottom = ArrayList<PdfTabBeat>()
        val downStarts = ArrayList<Pair<Double, Double>>()
        var index = 0
        for (beat in rhythm) {
            if (beat.notes.isEmpty()) {
                // Only the lower passage may contain rests at staff height.
                if (stems.getOrNull(index - 1)?.sign == -1 && stems.getOrNull(index)?.sign != 1 ||
                    index == 0 && stems.first().sign == -1) return null
                bottom.add(beat)
                continue
            }
            val event = beat.copy(notes = digits.groups[index])
            if (stems[index].sign < 0) top.add(event)
            else {
                downStarts.add(pdfBeatLength(bottom) to columns[index])
                bottom.add(event)
            }
            index++
        }
        val upLength = pdfBeatLength(top)
        val downLength = pdfBeatLength(bottom)
        if (abs(upLength + downLength - meter.length) > .0001) return null
        val upFirst = stems.first().sign < 0
        val firstUp = columns[stems.indexOfFirst { it.sign < 0 }]
        val detector = Rests(image, upper, left, right)
        // A single lower rest must be printed below the first upward note.
        val lower = detector.lower(firstUp) ?: return null
        if (abs(pdfBeatLength(listOf(lower)) - upLength) > .0001) return null
        val upperRests = detector.above() ?: return null
        if (upperRests.isEmpty() || upperRests.size > 8) return null
        val silence = ArrayList<PdfTabBeat>()
        for ((x, rest) in upperRests) {
            val t = pdfBeatLength(silence)
            val onset = downStarts.firstOrNull { abs(it.first - t) < .0001 }
            if (onset != null) {
                if (abs(onset.second - x) > g * 1.15) return null
            } else if (t != 0.0 || x >= downStarts.first().second || upFirst) return null
            silence.add(rest)
        }
        if (abs(pdfBeatLength(silence) - downLength) > .0001) return null
        val a = if (upFirst) top + silence else silence + top
        val b = if (upFirst) listOf(lower) + bottom else bottom + lower
        if (!pdfBeatsFit(a, meter) || !pdfBeatsFit(b, meter)) return null
        return PdfSplitVoices(a, b, if (upFirst) top + bottom else bottom + top, meter)
    }

    private class Rests(val image: PdfRasterImage, val upper: PdfPairedRhythm.Staff, val left: Int, val right: Int) {
        private val g = upper.gap
        private val r = (g * .095).roundToInt().coerceAtLeast(1)
        private fun ink(x: Int, y: Int, dx: Double, dy: Double): Double {
            val cx = x + (g * dx).roundToInt()
            val cy = y + (g * dy).roundToInt()
            var count = 0
            for (i in cx - r..cx + r) for (j in cy - r..cy + r) count += image[i, j]
            return count / (255.0 * (2 * r + 1) * (2 * r + 1))
        }
        // Zigzag upper stem, diagonal waist, and the left-facing lower curl.
        private fun quarter(x: Int, y: Int): Boolean =
            ink(x, y, .19, -.58) > .62 && ink(x, y, -.17, -.18) > .50 &&
                ink(x, y, .0, .30) > .36 && ink(x, y, -.22, .67) > .52 &&
                ink(x, y, -.26, 1.2) > .32 && ink(x, y, -.44, -.61) < .25 &&
                ink(x, y, .48, .31) < .25 && ink(x, y, .35, 1.21) < .30

        fun lower(x: Double): PdfTabBeat? {
            val candidates = (2..4).filter { row ->
                val y = upper.top + (row * g).roundToInt()
                ((x - .45 * g).roundToInt()..(x + g).roundToInt()).any { quarter(it, y) }
            }
            return if (candidates.size == 1) PdfTabBeat(4, emptyList()) else null
        }

        fun above(): List<Pair<Double, PdfTabBeat>>? {
            val top = (upper.top - g * 8).roundToInt().coerceAtLeast(0)
            val bottom = (upper.top - g * .8).roundToInt()
            if (bottom <= top) return null
            val region = image.filter(RasterBox(left, top, right, bottom))
            val marks = mutableListOf<Pair<Double, PdfTabBeat>>()
            for (box in region.components(92)) {
                if (box.top <= top || box.bottom >= bottom || box.left <= left || box.right >= right) continue
                val x = box.midX.roundToInt()
                val y = box.midY.roundToInt()
                val rest = when {
                    // Half rests sit on top of a ledger line. A whole rest
                    // hangs from one, so its wider edge is at the top.
                    box.width / g in 1.4..2.5 && box.height / g in 0.43..0.84 &&
                        (-2..2).all { ink(x, y, it * .25, -.05) > .65 } &&
                        ink(x, y, .0, -.66) < .2 && ink(x, y, .0, .54) < .2 &&
                        (box.left until box.right).count { image[it, box.bottom - 2] >= 82 } >
                            (box.left until box.right).count { image[it, box.top + 1] >= 82 } + .15 * g -> 2
                    box.width / g in .76..1.54 && box.height / g in 2.4..3.5 &&
                        (x - 2..x + 2).any { px -> (y - 2..y + 2).any { py -> quarter(px, py) } } -> 4
                    else -> continue
                }
                marks.add(box.midX to PdfTabBeat(rest, emptyList()))
            }
            return marks.sortedBy { it.first }
        }
    }
}
