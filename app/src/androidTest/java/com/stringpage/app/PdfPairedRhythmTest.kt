package com.stringpage.app

import com.stringpage.app.pdf.PdfMeter
import com.stringpage.app.pdf.PdfPairedRhythm
import com.stringpage.app.pdf.PdfRasterImage
import com.stringpage.app.pdf.RasterTabStaff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPairedRhythmTest {
    private class PairImage(upperRows: Int = 5) {
        private val pixels = ByteArray(360 * 280)
        private val image = PdfRasterImage(360, 280, pixels)
        private val tab = RasterTabStaff(List(6) { 160 + it * 18 }, listOf(10, 350))

        init {
            repeat(upperRows) { line -> rect(10, 44 + line * 12, 350, 44 + line * 12) }
            for (row in tab.rows) rect(10, row, 350, row)
        }

        fun rect(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in y0..y1) for (x in x0..x1) pixels[y * image.width + x] = 255.toByte()
        }

        fun note(x: Int, tip: Int = 84, up: Boolean = false) {
            val center = if (up) x - 7 else x + 7
            val head = if (up) 86 else 38
            rect(x, minOf(tip, head), x + 1, maxOf(tip, head))
            for (dy in -6..6) for (dx in -7..7) {
                if (dx * dx * 36 + dy * dy * 49 <= 36 * 49) rect(center + dx, head + dy, center + dx, head + dy)
            }
        }

        fun courtesy() = PdfPairedRhythm.isCourtesyMargin(image, tab, 320, 350)

        fun read(vararg centers: Int, meter: PdfMeter = PdfMeter(4, 4)) =
            PdfPairedRhythm.read(image, tab, 10, 350, centers.map { it.toDouble() }, meter)
    }

    @Test fun trailingMeterNeedsANarrowOpenAndEmptyTabMargin() {
        val frame = PairImage()
        assertTrue(!frame.courtesy())
        frame.rect(334, 45, 338, 63)
        frame.rect(334, 70, 338, 90)
        assertTrue(frame.courtesy())
        frame.rect(334, 170, 338, 184)
        assertTrue(!frame.courtesy())
    }

    @Test fun matchesBothStemDirectionsAndDoesNotTurnStaffLinesIntoBeams() {
        val img = PairImage()
        img.note(50, 80)
        img.note(130, 80)
        img.note(210, 44, up = true)
        img.note(290, 44, up = true)
        val beats = checkNotNull(img.read(53, 134, 205, 285))
        assertEquals(listOf(4, 4, 4, 4), beats.map { it.denominator })
        assertTrue(beats.all { it.notes.isEmpty() && !it.triplet && it.dots == 0 })
    }

    @Test fun followsSlantedBeamsAndShortSecondaryBeam() {
        val img = PairImage()
        img.note(40, 84)
        img.note(100, 90)
        for (x in 40..100) {
            val y = 84 + (x - 40) / 10
            img.rect(x, y - 5, x, y)
            if (x >= 83) img.rect(x, y - 15, x, y - 10)
        }
        img.rect(62, 36, 66, 40)
        val beats = checkNotNull(img.read(40, 100, meter = PdfMeter(1, 4)))
        assertEquals(listOf(8, 16), beats.map { it.denominator })
        assertEquals(listOf(1, 0), beats.map { it.dots })
    }

    @Test fun requiresAVisibleTupletMarkAndABalancedBar() {
        val img = PairImage()
        for (x in listOf(60, 100, 140)) img.note(x)
        img.rect(60, 79, 140, 84)
        val meter = PdfMeter(1, 4)
        assertNull(img.read(60, 100, 140, meter = meter))
        for (y in listOf(98, 104, 110)) img.rect(96, y, 104, y + 1)
        img.rect(103, 98, 104, 110)
        val beats = checkNotNull(img.read(60, 100, 140, meter = meter))
        assertTrue(beats.all { it.denominator == 8 && it.triplet })
        assertNull(img.read(60, 100, 140))
    }

    @Test fun rejectsAbsentOrAmbiguousNotationAndMissingStems() {
        for (rows in listOf(0, 5, 6)) {
            val img = PairImage(rows)
            img.note(55)
            img.note(100)
            if (rows != 5) assertNull(img.read(55, 100, meter = PdfMeter(2, 4)))
            assertNull(img.read(55, 100, 150, meter = PdfMeter(3, 4)))
            assertNull(img.read(55, 55, meter = PdfMeter(2, 4)))
            assertNull(img.read(100, 55, meter = PdfMeter(2, 4)))
        }
    }
}
