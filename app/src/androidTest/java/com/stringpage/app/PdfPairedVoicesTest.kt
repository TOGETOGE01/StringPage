package com.stringpage.app

import com.stringpage.app.pdf.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class PdfPairedVoicesTest {
    private class Score {
        private val pixels = ByteArray(400 * 360)
        private val image = PdfRasterImage(400, 360, pixels)
        private val staff = RasterTabStaff(List(6) { 240 + it * 18 }, listOf(10, 390))
        val notes = List(3) { listOf(PdfTabNote(3, it + 1)) }

        private fun rect(x: Int, y: Int, w: Int, h: Int) {
            for (py in y until y + h) for (px in x until x + w) pixels[py * image.width + px] = 255.toByte()
        }

        init {
            repeat(5) { rect(10, 120 + it * 12, 380, 1) }
            for (row in staff.rows) rect(10, row, 380, 1)
        }

        fun note(x: Int, up: Boolean) {
            val cx = x + 7
            val stem = if (up) x + 14 else x
            rect(stem, if (up) 78 else 114, 2, 37)
            for (dy in -6..6) for (dx in -7..7) {
                if (dx * dx * 36 + dy * dy * 49 <= 36 * 49) rect(cx + dx, 114 + dy, 1, 1)
            }
        }

        fun quarterRest(x: Int, y: Int) {
            val path = listOf(-2 to -16, 4 to -7, -3 to -1, 2 to 6, 5 to 9, -3 to 8, -4 to 12, -2 to 15)
            for ((a, b) in path.zipWithNext()) {
                for (step in 0..12) {
                    val dx = a.first + ((b.first - a.first) * step / 12.0).roundToInt()
                    val dy = a.second + ((b.second - a.second) * step / 12.0).roundToInt()
                    rect(x + dx - 2, y + dy - 1, 5, 3)
                }
            }
        }

        fun block(half: Boolean) {
            rect(193, 68, 15, 7)
            rect(189, if (half) 74 else 67, 23, 2)
        }

        fun read(count: Int) = PdfPairedVoices.read(image, staff, 10, 390,
            PdfTabFretsOnly.Reading(List(count) { 80.0 + it * 120 }, notes.take(count), emptyList()), PdfMeter(count, 4))
    }

    @Test fun requiresIndependentRestsInBothLayers() {
        val score = Score()
        score.note(80, true)
        score.note(200, false)
        assertNull(score.read(2))
        score.quarterRest(85, 156)
        assertNull(score.read(2))
        score.quarterRest(205, 72)
        val split = checkNotNull(score.read(2))
        assertEquals(listOf(score.notes[0], emptyList<PdfTabNote>()), split.upper.map { it.notes })
        assertEquals(listOf(emptyList<PdfTabNote>(), score.notes[1]), split.lower.map { it.notes })
        assertEquals(score.notes.take(2), split.timeline.map { it.notes })
    }

    @Test fun readsHalfRestOnALedgerButRejectsAnInvertedWholeRest() {
        for (half in listOf(false, true)) {
            val score = Score()
            score.note(80, true)
            score.note(200, false)
            score.note(320, false)
            score.quarterRest(85, 156)
            score.block(half)
            if (!half) assertNull(score.read(3))
            else {
                val split = checkNotNull(score.read(3))
                assertEquals(listOf(4, 2), split.upper.map { it.denominator })
                assertEquals(listOf(4, 4, 4), split.lower.map { it.denominator })
                assertEquals(score.notes.flatten(), (split.upper + split.lower).flatMap { it.notes })
                assertEquals(score.notes, split.timeline.map { it.notes })
            }
        }
    }

    @Test fun lowerVoiceCanLeadWithoutReorderingTheTab() {
        val score = Score()
        score.note(80, false)
        score.note(200, true)
        score.quarterRest(85, 72)
        score.quarterRest(205, 156)
        val split = checkNotNull(score.read(2))
        assertEquals(score.notes[0], split.lower.first().notes)
        assertEquals(score.notes[1], split.upper.last().notes)
        assertEquals(score.notes.take(2), split.timeline.map { it.notes })
        assertEquals(PdfMeter(2, 4), split.meter)
    }

    @Test fun oppositeStemsAloneNeverAllocateAnotherVoice() {
        val score = Score()
        score.note(80, false)
        score.note(200, true)
        score.note(320, false)
        score.quarterRest(205, 156)
        score.quarterRest(85, 72)
        assertNull(score.read(3))
    }
}
