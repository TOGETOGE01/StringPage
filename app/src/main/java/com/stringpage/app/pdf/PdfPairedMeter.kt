package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Read only an explicit time signature on the notation staff paired with this TAB bar. */
internal object PdfPairedMeter {
    fun read(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int,
             glyphs: PdfRasterGlyphs): PdfMeter? {
        if (staff.edges.size < 2 || staff.rows.size !in 4..6 || staff.gap < 6 ||
            left < 0 || right > image.width || right <= left) return null
        val upper = PdfPairedRhythm.findStaff(image, staff, left, right) ?: return null
        val g = upper.gap
        // Allow for a clef and key signature at the start of a system. A courtesy
        // signature at the very end of a line has no room for a beat after it.
        val start = left + (g * .30).roundToInt()
        val maxOffset = if (left == staff.edges.first()) 16.0 else 2.5
        val end = minOf(right - (g * 1.6).roundToInt(), left + (g * (maxOffset + 2.5)).roundToInt())
        if (end - start < g) return null
        val bounds = RasterBox(start, upper.top, end, upper.top + (4 * g).roundToInt() + 1)
        // Preserve the vertical parts of digits as they cross the five horizontal rules.
        val reach = (g * .21).roundToInt()
        val strip = image.filter(bounds, 85) { x, y ->
            val offset = (y - upper.top) / g
            abs(offset - offset.roundToInt()) < .17 &&
                image[x, y - reach] < 85 && image[x, y + reach] < 85
        }
        for (column in strip.columns((g * .08).roundToInt(), (g * 22).roundToInt())) {
            if (column.left > left + g * maxOffset || column.right == end || column.width / g !in 1.0..2.35) continue
            fun digitAt(top: Int): Int? {
                val region = RasterBox(column.left, top, column.right, top + (2 * g).roundToInt())
                val patch = strip.crop(region) ?: return null
                val ink = patch.bounds() ?: return null
                if (ink.height / g < 1.6 || ink.width / g < .85 || abs(ink.midX - column.midX) > .28 * g) return null
                // The same font in TAB uses 2/3 of the standard notation size.
                val match = glyphs.match(RasterAlphabet.METER, patch, ink.height / (1.5 * g)) ?: return null
                return match.takeIf { it.distance <= .45 && it.separation >= .06 }?.value?.toIntOrNull()
            }
            // Rounding a rasterized staff line can move the cut by one pixel.
            // Require all confident readings around that cut to agree.
            fun digit(row: Int): Int? {
                val top = upper.top + (row * g).roundToInt()
                var result: Int? = null
                for (y in top - 1..top + 1) {
                    val value = digitAt(y) ?: continue
                    if (result != null && value != result) return null
                    result = value
                }
                return result
            }
            val unit = digit(2) ?: continue
            if (unit != 2 && unit != 4 && unit != 8) continue
            val beats = digit(0) ?: continue
            if (beats in 1..9) return PdfMeter(beats, unit)
        }
        return null
    }
}
