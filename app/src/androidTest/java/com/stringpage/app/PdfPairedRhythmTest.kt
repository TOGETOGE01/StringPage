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

        fun hollowChord(x: Int) {
            rect(x, 38, x + 1, 104)
            for (head in listOf(38, 50, 62)) {
                for (dy in -6..6) for (dx in -7..7) {
                    if (dx * dx * 36 + dy * dy * 49 <= 36 * 49 && dx * dx * 9 + dy * dy * 25 > 9 * 25) {
                        rect(x + 7 + dx, head + dy, x + 7 + dx, head + dy)
                    }
                }
                rect(x + 22, head - 2, x + 26, head + 2)
            }
        }

        fun courtesy() = PdfPairedRhythm.isCourtesyMargin(image, tab, 320, 350)

        fun read(vararg centers: Int, meter: PdfMeter = PdfMeter(4, 4)) =
            PdfPairedRhythm.read(image, tab, 10, 350, centers.map { it.toDouble() }, meter)

        fun events(vararg centers: Int, meter: PdfMeter? = PdfMeter(4, 4)) =
            PdfPairedRhythm.readEvents(image, tab, 10, 350, centers.map { it.toDouble() }, meter)

        fun shortRest(x: Int, sixteenth: Boolean = false) {
            for (dy in (if (sixteenth) -12 else 0)..17) {
                val tail = x + 5 - dy / 3
                rect(tail - 1, 62 + dy, tail + 1, 62 + dy)
            }
            rect(x - 6, 59, x - 1, 64)
            rect(x - 1, 63, x + 4, 64)
            if (sixteenth) {
                rect(x - 2, 47, x + 3, 52)
                rect(x + 3, 51, x + 8, 52)
            }
        }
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

    @Test fun keepsVisibleRestsAndNeverAddsFillerForMissingDurations() {
        val img = PairImage()
        img.note(100)
        img.note(260)
        assertNull(img.events(103, 263))
        assertEquals(2, checkNotNull(img.events(103, 263, meter = null)).size)
        img.shortRest(48)
        img.shortRest(146)
        img.shortRest(192, sixteenth = true)
        img.shortRest(308, sixteenth = true)
        assertNull(img.events(103, 263))
        val meter = PdfMeter(7, 8)
        val beats = checkNotNull(img.events(103, 263, meter = meter))
        assertEquals(listOf(8, 4, 8, 16, 4, 16), beats.map { it.denominator })
        assertEquals(listOf(true, false, true, true, false, true), beats.map { it.notes.isEmpty() })
        assertNull(img.read(103, 263, meter = meter))
    }

    @Test fun separatesBlockRestsFromHeadsAndBeams() {
        val img = PairImage()
        img.note(45)
        img.rect(156, 61, 172, 68)
        img.note(266)
        val beats = checkNotNull(img.events(47, 268))
        assertEquals(listOf(4, 2, 4), beats.map { it.denominator })
        assertTrue(beats[1].notes.isEmpty())
    }

    @Test fun recognizesDottedRestAndKeepsItsPosition() {
        val img = PairImage()
        img.shortRest(74)
        img.rect(87, 60, 91, 64)
        img.note(180)
        val beats = checkNotNull(img.events(182, meter = PdfMeter(7, 16)))
        assertEquals(listOf(8, 4), beats.map { it.denominator })
        assertEquals(listOf(1, 0), beats.map { it.dots })
        assertTrue(beats.first().notes.isEmpty())
    }

    @Test fun readsQuarterRestZigzagButRejectsSingleSmudge() {
        val img = PairImage()
        img.note(215)
        img.rect(92, 60, 96, 62)
        val meter = PdfMeter(2, 4)
        assertNull(img.events(218, meter = meter))
        img.rect(90, 52, 94, 55)
        img.rect(94, 55, 96, 59)
        img.rect(90, 62, 94, 64)
        img.rect(88, 64, 93, 68)
        img.rect(91, 67, 94, 72)
        img.rect(88, 71, 96, 78)
        img.rect(88, 75, 91, 84)
        val beats = checkNotNull(img.events(218, meter = meter))
        assertTrue(beats.first().notes.isEmpty())
        assertEquals(listOf(4, 4), beats.map { it.denominator })
    }

    @Test fun detachedDoubleFlagIsNotAnEighth() {
        val img = PairImage()
        img.note(90, 92)
        for (dy in listOf(0, 10)) {
            for (i in 0..12) {
                val y = 86 - i * 2 / 3 - dy
                img.rect(90 + i, y - 3, 90 + i, y + 1)
            }
        }
        img.rect(101, 67, 103, 78)
        val beats = checkNotNull(img.events(93, meter = PdfMeter(1, 16)))
        assertEquals(16, beats.single().denominator)
    }

    @Test fun hollowChordWithSeveralDotsStillCountsAsOneDottedHalf() {
        val img = PairImage()
        img.hollowChord(54)
        img.note(236)
        val beats = checkNotNull(img.events(55, 237))
        assertEquals(listOf(2, 4), beats.map { it.denominator })
        assertEquals(listOf(1, 0), beats.map { it.dots })
        assertTrue(beats.all { it.notes.size == 1 })
    }

    @Test fun tripletRestStaysBetweenTheBeamedNotes() {
        val img = PairImage()
        img.note(60, 104)
        img.note(180, 104)
        img.rect(60, 99, 180, 104)
        img.shortRest(120)
        for (y in listOf(114, 120, 126)) img.rect(116, y, 124, y + 1)
        img.rect(123, 114, 124, 126)
        val beats = checkNotNull(img.events(62, 182, meter = PdfMeter(1, 4)))
        assertTrue(beats.all { it.triplet && it.denominator == 8 })
        assertEquals(listOf(false, true, false), beats.map { it.notes.isEmpty() })
    }

    @Test fun ignoresClefLoopButKeepsARealOpeningRest() {
        val img = PairImage()
        img.shortRest(33)
        img.shortRest(112)
        img.note(200)
        assertEquals(3, checkNotNull(img.events(205, meter = null)).size)
        img.rect(33, 28, 39, 40)
        img.rect(33, 95, 39, 106)
        val beats = checkNotNull(img.events(205, meter = PdfMeter(3, 8)))
        assertEquals(listOf(8, 4), beats.map { it.denominator })
        assertTrue(beats.first().notes.isEmpty())
    }

    @Test fun bracketsRequiredForUnequalTripletWhileLedgerLinesAreIgnored() {
        val img = PairImage()
        for (x in 12..300 step 36) img.rect(x, 32, x + 18, 32)
        img.note(60)
        img.note(140)
        img.rect(60, 79, 140, 84)
        img.rect(124, 69, 140, 74)
        for (y in listOf(98, 104, 110)) img.rect(96, y, 104, y + 1)
        img.rect(103, 98, 104, 110)
        val meter = PdfMeter(1, 8)
        assertNull(img.events(60, 140, meter = meter))
        img.rect(60, 103, 90, 104)
        img.rect(110, 103, 140, 104)
        val beats = checkNotNull(img.events(60, 140, meter = meter))
        assertEquals(listOf(8, 16), beats.map { it.denominator })
        assertTrue(beats.all { it.triplet })
    }
}
