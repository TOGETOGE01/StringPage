package com.stringpage.app

import com.stringpage.app.pdf.PdfBox
import com.stringpage.app.pdf.PdfConversionException
import com.stringpage.app.pdf.PdfRasterRescan
import com.stringpage.app.pdf.PdfTabBar
import com.stringpage.app.pdf.PdfTabBeat
import com.stringpage.app.pdf.PdfTabNote
import com.stringpage.app.pdf.PdfTabResult
import com.stringpage.app.pdf.PdfTabTrack
import com.stringpage.app.pdf.PdfTabFretsOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfRescanPolicyTest {
    private fun note(fret: Int) = PdfTabBeat(4, listOf(PdfTabNote(1, fret)))

    private fun bar(number: Int, vararg frets: Int) = PdfTabBar(
        number, 1, PdfBox(100.0 * number, 40.0, 100.0 * (number + 1), 120.0),
        frets.map(::note), if (frets.size == 4) emptyList() else listOf("识别出的节奏未填满 4/4 小节"), emptyList()
    )

    private fun page(vararg bars: PdfTabBar, width: Int = 2600): PdfTabResult {
        val scale = width / 2600.0
        val sized = bars.map { bar ->
            val box = bar.bounds
            bar.copy(bounds = PdfBox(box.left * scale, box.top * scale, box.right * scale, box.bottom * scale))
        }
        return PdfTabResult(null, listOf(PdfTabTrack("TAB", 4, null, sized)), width.toDouble(), scanned = true)
    }

    @Test fun recoversOnlyCorroboratedMeasuresWhenEveryBarNeedsReview() {
        val first = bar(1, 0, 3).copy(review = listOf("推弦时机按谱面估算"))
        val last = bar(2, 4, 5)
        val original = page(first, last)
        val sizes = mutableListOf<Int>()
        val fixed = PdfRasterRescan.recover(original, emptyList(), outlined = false) { edge ->
            sizes.add(edge)
            page(bar(1, 0, 3, 6, 4), bar(2, 4, 5, 0, sizes.size), width = edge)
        }
        assertEquals(2, sizes.distinct().size)
        assertEquals(listOf(0, 3, 6, 4), fixed.bars.first().beats.map { it.notes.single().fret })
        assertTrue(fixed.bars.first().issues.isEmpty())
        assertEquals(first.review, fixed.bars.first().review)
        assertEquals(first.bounds, fixed.bars.first().bounds)
        assertEquals(last, fixed.bars.last())
        assertEquals(1, PdfRasterRescan.recoveredCount(original, fixed))
    }

    @Test fun weakPageCannotLoseKnownNotesOrRepartitionMeasures() {
        val original = page(bar(1, 1, 2), bar(2, 4, 5))
        val splitA = bar(1, 1, 2, 0, 0).copy(bounds = PdfBox(100.0, 40.0, 150.0, 120.0))
        val splitB = bar(2, 0, 0, 0, 0).copy(bounds = PdfBox(150.0, 40.0, 200.0, 120.0))
        val fixed = PdfRasterRescan.recover(original, emptyList(), outlined = false) { edge ->
            page(splitA, splitB, bar(3, 4, 7, 9, 11), width = edge)
        }
        assertEquals(original, fixed)
        assertEquals(0, PdfRasterRescan.recoveredCount(original, page(splitA, splitB, bar(3, 4, 5, 6, 7))))
    }

    @Test fun doesNotUpscaleNoiseOrReprocessCleanPages() {
        val rest = PdfTabBeat(4, emptyList())
        val chord = PdfTabBeat(4, (1..4).map { PdfTabNote(it, 0) })
        for (original in listOf(
            page(bar(1, 0, 1, 2, 3)), page(bar(1), bar(2)), page(bar(1, 1), bar(2, 2)),
            page(bar(1).copy(beats = listOf(chord, rest, rest, rest)))
        )) {
            val fixed = PdfRasterRescan.recover(original, emptyList(), outlined = false) { error("Unnecessary rescan") }
            assertEquals(original, fixed)
        }
    }

    @Test fun aVerifiedUpperStaffCanImproveAnEstimateButCannotChangeFingeringOrClearTheWarning() {
        val raw = bar(1, 3, 2, 0, 1).copy(issues = listOf(PdfTabFretsOnly.ESTIMATED))
        val rhythm = listOf(2, 4, 8, 8)
        val paired = raw.copy(issues = listOf(PdfTabFretsOnly.PAIRED),
            beats = raw.beats.mapIndexed { i, b -> b.copy(denominator = rhythm[i]) })
        val result = PdfRasterRescan.recover(page(raw), emptyList(), false) { edge -> page(paired, width = edge) }
        assertEquals(paired, result.bars.single())
        val conflict = paired.copy(beats = paired.beats.dropLast(1) + note(7).copy(denominator = 8))
        val skipped = PdfRasterRescan.recover(page(raw), emptyList(), false) { edge -> page(conflict, width = edge) }
        assertEquals(raw, skipped.bars.single())
    }

    @Test fun stopsWhenTwoIndependentReadingsAreNoLongerPossible() {
        val original = page(bar(1, 1, 2), bar(2, 4, 5))
        var attempts = 0
        val fixed = PdfRasterRescan.recover(original, emptyList(), outlined = false) {
            attempts++
            original
        }
        assertEquals(1, attempts)
        assertEquals(original, fixed)
        val partial = PdfRasterRescan.recover(original, emptyList(), outlined = false) { edge ->
            if (++attempts == 3) throw PdfConversionException("无法读取")
            page(bar(1, 1, 2, 3, 4), bar(2, 4, 5, 6, 7), width = edge)
        }
        assertEquals(3, attempts)
        assertEquals(original, partial)
    }

    @Test fun establishedScansCanStillUseAThirdReadingToBreakATie() {
        val first = bar(1, 1, 2, 3, 4)
        val last = bar(3, 4, 5, 6, 7)
        val original = page(first, bar(2, 3, 4), last)
        var attempts = 0
        val fixed = PdfRasterRescan.recover(original, emptyList(), outlined = false) { edge ->
            attempts++
            page(first, bar(2, 3, 4, 5, if (attempts == 2) 7 else 6), last, width = edge)
        }
        assertEquals(3, attempts)
        assertEquals(page(first, bar(2, 3, 4, 5, 6), last), fixed)
    }
}
