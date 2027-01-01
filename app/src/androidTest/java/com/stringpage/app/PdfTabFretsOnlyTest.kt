package com.stringpage.app

import com.stringpage.app.pdf.*
import org.junit.Assert.*
import org.junit.Test

class PdfTabFretsOnlyTest {
    private class Grid {
        private val pixels = ByteArray(300 * 160)
        private val image = PdfRasterImage(300, 160, pixels)
        private val staff = RasterTabStaff(List(6) { 30 + 20 * it }, listOf(10, 290))
        private val templates = mutableListOf<RasterGlyph>()
        fun rect(x: Int, y: Int, w: Int, h: Int) {
            for (iy in y until y + h) for (ix in x until x + w) pixels[iy * 300 + ix] = 255.toByte()
        }
        fun glyph(row: Int, x: Int, value: String, gap: Int = 2) {
            val y = staff.rows[row]
            var at = x
            for (c in value) {
                when(c) {
                    '1' -> {
                        rect(at, y - 6, 3, 3)
                        rect(at + 2, y - 8, 3, 16)
                        at += 5
                    }
                    '4' -> {
                        repeat(11) { rect(at + 5 - it / 2, y - 8 + it, 3, 1) }
                        rect(at, y + 2, 10, 3)
                        rect(at + 6, y - 8, 2, 16)
                        at += 10
                    }
                    '(', ')' -> {
                        for (dy in -9..9) {
                            val offset = (dy * dy) / 25
                            rect(at + if (c == '(') offset else 3 - offset, y + dy, 2, 1)
                        }
                        at += 5
                    }
                    '7' -> {
                        rect(at, y - 8, 10, 2)
                        repeat(14) { rect(at + 7 - it / 2, y - 6 + it, 3, 1) }
                        at += 10
                    }
                }
                at += gap
            }
            val ref = image.filter(RasterBox(x, y - 9, at - gap, y + 10))
            templates.add(RasterGlyph(RasterAlphabet.FRET, value, ref.shape()!!, .8))
        }
        fun read() = PdfTabFretsOnly.read(staff, image.filter(RasterBox(10, 20, 290, 141)),
            PdfRasterGlyphs(templates), image)
    }

    @Test fun nearbyDigitsStaySeparateWhenTheStringResumes() {
        val grid = Grid()
        grid.glyph(1, 40, "1")
        grid.glyph(1, 48, "4")
        grid.rect(45, 50, 3, 1)
        grid.glyph(3, 100, "14", gap = 3)
        val reading = checkNotNull(grid.read())
        assertEquals(listOf(1, 4, 14), reading.groups.map { it.single().fret })
        assertTrue(reading.unread.isEmpty())
    }

    @Test fun matchedParenthesizedNumberStaysInItsChord() {
        val grid = Grid()
        grid.glyph(0, 58, "(14)")
        grid.glyph(1, 68, "7")
        grid.glyph(2, 64, "14")
        val chord = checkNotNull(grid.read()).groups.single()
        assertEquals(listOf(14, 7, 14), chord.map { it.fret })
        assertEquals(listOf(false, false, true), chord.map { it.tied })
        assertEquals(listOf(4, 5, 6), chord.map { it.string })
    }

    @Test fun aThinBarlineCannotBecomeAChordOfOnes() {
        val grid = Grid()
        grid.glyph(0, 30, "1")
        grid.rect(120, 18, 3, 124)
        assertEquals(1, checkNotNull(grid.read()).groups.single().single().fret)
    }
}
