@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)
package com.stringpage.app

import alphaTab.Settings
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.stringpage.app.pdf.PdfAutoRepair
import com.stringpage.app.pdf.PdfAutoRepair.Kind
import com.stringpage.app.pdf.PdfBox
import com.stringpage.app.pdf.PdfGrace
import com.stringpage.app.pdf.PdfMeter
import com.stringpage.app.pdf.PdfReviewRegion
import com.stringpage.app.pdf.PdfTabBar
import com.stringpage.app.pdf.PdfTabBeat
import com.stringpage.app.pdf.PdfTabGp
import com.stringpage.app.pdf.PdfTabNote
import com.stringpage.app.pdf.PdfTabTrack
import com.stringpage.app.pdf.PdfTabTuning
import com.stringpage.app.pdf.pdfBeatsFit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfAutoRepairTest {
    private val box = PdfBox(10.0, 15.0, 70.0, 30.0)
    private val quarter = PdfTabBeat(4, listOf(PdfTabNote(1, 0)))
    private fun bar(number: Int, beats: List<PdfTabBeat>, meter: PdfMeter = PdfMeter(4, 4)) =
        PdfTabBar(number, 1, box, beats,
            if (pdfBeatsFit(beats, meter)) emptyList() else listOf("识别出的节奏未填满 $meter 小节"),
            emptyList(), meter)
    private fun track(vararg bars: PdfTabBar) = PdfTabTrack("Bass", 4, PdfTabTuning.standard(4), bars.toList())

    @Test fun onlyBorrowsDurationsAndPreservesOriginalCorrectionsAndGraceNotes() {
        val second = quarter.copy(notes = listOf(PdfTabNote(1, 3), PdfTabNote(4, 6, tied = true)))
        val grace = quarter.copy(denominator = 16, grace = PdfGrace.BEFORE_BEAT)
        val good = bar(1, listOf(grace, quarter.copy(denominator = 2, dots = 1), second))
        val target = bar(2, listOf(grace, quarter, second.copy(tremoloMarks = 2, notes = second.notes.reversed()
            .map { it.copy(palmMute = true) }))).copy(review = listOf("技巧待核对"), bpm = 85,
                reviewRegions = listOf(PdfReviewRegion(box, "提示")))
        val result = PdfAutoRepair.plan(track(good, target))
        assertSame(good, result.first().bar)
        assertEquals(Kind.ORIGINAL, result.first().kind)
        val repaired = result.last()
        assertEquals(Kind.REPAIRED, repaired.kind)
        assertTrue(repaired.reason.contains("第 1 小节"))
        assertEquals(target.copy(issues = emptyList(),
            beats = listOf(grace, quarter.copy(denominator = 2, dots = 1), target.beats.last())), repaired.bar)
        assertTrue(target.issues.isNotEmpty())
        assertEquals(4, target.beats[1].denominator)
    }

    @Test fun conflictingExamplesAndDifferentFingeringsCannotOverwriteTheRhythm() {
        val good = bar(1, List(2) { quarter.copy(denominator = 2) })
        val target = bar(2, listOf(quarter, quarter))
        val conflict = bar(3, listOf(quarter.copy(denominator = 2, dots = 1), quarter))
        val other = good.copy(beats = good.beats.map { it.copy(notes = listOf(PdfTabNote(2, 0))) })
        val distant = good.copy(page = 4, number = 19)
        for (source in listOf(track(good, target, conflict), track(other, target), track(distant, target))) {
            val repair = PdfAutoRepair.plan(source)[1]
            assertEquals(Kind.REPAIRED, repair.kind)
            assertEquals(target.beats + PdfTabBeat(2, emptyList()), repair.bar.beats)
        }
        val supported = PdfAutoRepair.plan(track(distant, target, good.copy(number = 5)))
        assertEquals(good.beats, supported[1].bar.beats)
    }

    @Test fun fullBarsWithUncertainSymbolsAreFlaggedAndConflictingFretsAreNotGuessed() {
        val uncertain = bar(1, List(4) { quarter }).copy(issues = listOf("附点待确认"))
        val invalid = quarter.copy(notes = listOf(PdfTabNote(3, 7), PdfTabNote(1, 7), PdfTabNote(1, 8),
            PdfTabNote(4, -1), PdfTabNote(5, 6), PdfTabNote(2, 44)))
        val result = PdfAutoRepair.plan(track(uncertain, bar(2, List(4) { invalid })))
        assertEquals(uncertain.beats, result[0].bar.beats)
        assertTrue(result.all { it.kind == Kind.UNCERTAIN && it.reason.isNotEmpty() && it.bar.issues.isEmpty() })
        assertTrue(result[1].bar.beats.all { it.notes == listOf(PdfTabNote(3, 7)) })
    }

    @Test fun estimatesOverfullBarsWithoutLosingAttacksAndHandlesOddMeters() {
        for (meter in listOf(PdfMeter(3, 4), PdfMeter(6, 8), PdfMeter(7, 16), PdfMeter(1, 32))) {
            val notes = List(3) { quarter.copy(notes = listOf(PdfTabNote(3, it)), denominator = 2) }
            val repair = PdfAutoRepair.plan(track(bar(1, notes, meter))).single()
            assertEquals(Kind.UNCERTAIN, repair.kind)
            assertTrue(pdfBeatsFit(repair.bar.beats, meter))
            assertEquals(notes.flatMap { it.notes }, repair.bar.beats.flatMap { it.notes })
        }
        val corrupt = listOf(quarter.copy(denominator = 0, dots = 6), quarter.copy(grace = PdfGrace.ON_BEAT))
        val repair = PdfAutoRepair.plan(track(bar(1, corrupt))).single()
        assertEquals(Kind.UNCERTAIN, repair.kind)
        assertTrue(pdfBeatsFit(repair.bar.beats, repair.bar.meter))
        assertEquals(corrupt.flatMap { it.notes }, repair.bar.beats.flatMap { it.notes })
        assertNull(repair.bar.beats.last().grace)
    }

    @Test fun placeholdersPreserveMeasureNumbersAndTimeChangesWhenReopenedInGp() {
        val compound = PdfMeter(6, 8)
        val empty = bar(11, emptyList(), compound).copy(page = 2)
        val validRest = bar(12, listOf(PdfTabBeat(1, emptyList())), compound).copy(page = 2)
        val source = track(bar(10, listOf(quarter)), empty, validRest,
            bar(13, List(3) { quarter }, compound).copy(page = 2))
        val plan = PdfAutoRepair.plan(source)
        assertEquals(listOf(Kind.REPAIRED, Kind.PLACEHOLDER, Kind.ORIGINAL, Kind.ORIGINAL), plan.map { it.kind })
        assertTrue(plan.all { it.bar.issues.isEmpty() && pdfBeatsFit(it.bar.beats, it.bar.meter) })
        assertEquals(empty.number, plan[1].bar.number)
        assertEquals(empty.page, plan[1].bar.page)
        val bytes = PdfTabGp.encodeTracks("Draft", 90, listOf(source.copy(bars = plan.map { it.bar })))
        val score = ScoreLoader.loadScoreFromBytes(Uint8Array(bytes.asUByteArray()), Settings())
        assertEquals(4.0, score.masterBars.length, 0.0)
        assertEquals(6.0, score.masterBars[1].timeSignatureNumerator, 0.0)
        assertEquals(8.0, score.masterBars[1].timeSignatureDenominator, 0.0)
        val bars = score.tracks[0].staves[0].bars
        assertTrue(bars[1].voices[0].beats[0].isFullBarRest)
        assertEquals(3.0, bars[3].voices[0].beats.length, 0.0)
    }

    @Test fun missingTripletMarkingsAreEstimatesWithAllAttacksKept() {
        val source = bar(1, List(6) { quarter })
        val result = PdfAutoRepair.plan(track(source)).single()
        assertEquals(Kind.UNCERTAIN, result.kind)
        assertEquals(List(6) { quarter.copy(triplet = true) }, result.bar.beats)
        assertTrue(pdfBeatsFit(result.bar.beats, result.bar.meter))
        assertFalse(source.beats.any { it.triplet })
    }
}
