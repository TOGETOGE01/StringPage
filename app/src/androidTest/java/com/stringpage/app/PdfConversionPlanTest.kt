@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)
package com.stringpage.app

import alphaTab.Settings
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import com.stringpage.app.pdf.*
import org.junit.Assert.*
import org.junit.Test

class PdfConversionPlanTest {
    private val note = PdfTabBeat(4, listOf(PdfTabNote(1, 2)))
    private val box = PdfBox(0.0, 1.0, 2.0, 3.0)
    private val good = PdfTabBar(1, 1, box, List(4) { note }, emptyList(), emptyList())
    private val missing = good.copy(number = 2, beats = emptyList(), issues = listOf("未识别的音符"))
    private val short = good.copy(number = 3, beats = List(3) { note }, issues = listOf("识别出的节奏未填满 4/4 小节"))
    private fun track(vararg bars: PdfTabBar) = PdfTabTrack("Bass", 4, PdfTabTuning.standard(4), bars.toList())

    @Test fun preservesTheHealthyPartAndCannotSaveAnAllPlaceholderRange() {
        val source = track(good, missing, short)
        val entries = listOf(1 to source, 4 to track(good, good.copy(number = 2), good.copy(number = 3)))
        val auto = PdfConversionPlan.create(entries, 0..2, 115, false, true)
        assertTrue(auto.problems.toString(), auto.problems.isEmpty())
        assertTrue(auto.draft)
        assertEquals(2, auto.findings.size)
        assertSame(good, auto.tracks[0].bars[0])
        assertEquals(PdfAutoRepair.Kind.PLACEHOLDER, auto.finding(1, 2)?.kind)
        assertNull(auto.finding(4, 2))
        assertEquals(PdfAutoRepair.Kind.REPAIRED, auto.finding(1, 3)?.kind)
        val bytes = PdfTabGp.encodeTracks("Study", auto.bpm, auto.tracks)
        val loaded = ScoreLoader.loadScoreFromBytes(Uint8Array(bytes.asUByteArray()), Settings())
        assertTrue(loaded.tracks[0].staves[0].bars[1].voices[0].beats[0].isFullBarRest)
        assertFalse(loaded.tracks[1].staves[0].bars[1].voices[0].beats[0].isRest)
        assertEquals(3.0, loaded.masterBars.length, 0.0)
        assertTrue(PdfConversionPlan.create(entries.take(1), 1..1, 115, false, true).problems.single().contains("没有可播放"))
        val strict = PdfConversionPlan.create(entries, 0..2, 115, false, false)
        assertFalse(strict.draft)
        assertTrue(strict.problems.single().contains("第 2 小节"))
        assertSame(missing, strict.tracks[0].bars[1])
        val clean = PdfConversionPlan.create(entries, 0..0, 115, false, true)
        assertFalse(clean.draft)
        assertTrue(clean.problems.isEmpty())
    }

    @Test fun neverCollapsesMissingPagesOrMismatchedParts() {
        val pages = track(good, short.copy(page = 3))
        assertTrue(PdfConversionPlan.create(listOf(0 to pages), 0..1, 90, false, true)
            .problems.single().contains("跳过"))
        val parts = listOf(0 to track(good, short), 1 to track(good, short.copy(meter = PdfMeter(3, 4))))
        assertTrue(PdfConversionPlan.create(parts, 0..1, 90, false, true).problems.single().contains("对齐"))
        val incomplete = listOf(0 to track(good, short), 1 to track(good))
        val plan = PdfConversionPlan.create(incomplete, 0..1, 90, false, true)
        assertTrue(plan.problems.single().contains("对齐"))
        assertEquals("暂时无法转换", plan.summary)
    }

    @Test fun changedMeterRetainsManualFretsAndBrokenEditsCannotFallBackToTheScan() {
        val text = PdfTabCorrection.format(List(4) { note.copy(notes = listOf(PdfTabNote(3, 9))) }, 4)
        val edited = PdfTabCorrection.restore(good.copy(meter = PdfMeter(3, 4)), 4, text, true)
        assertTrue(edited.issues.isNotEmpty())
        val plan = PdfConversionPlan.create(listOf(0 to track(edited)), 0..0, 90, false, true)
        assertTrue(plan.problems.isEmpty())
        val result = plan.tracks.single().bars.single()
        assertTrue(pdfBeatsFit(result.beats, result.meter))
        assertEquals(List(4) { 9 }, result.beats.flatMap { it.notes }.map { it.fret })
        val bad = PdfTabCorrection.restore(good, 4, "!", true)
        val blocked = PdfConversionPlan.create(listOf(0 to track(bad)), 0..0, 90, false, true)
        assertTrue(blocked.problems.single().contains("手动修改"))
    }

    @Test fun canExportWhenAllBarsAreFlaggedWithoutInventingNotesOrPersistingGuesses() {
        val entries = listOf(0 to track(short, short.copy(number = 4, issues = listOf("未识别的音符"))).copy(tuning = null))
        val auto = PdfConversionPlan.create(entries, 0..1, null, true, true)
        assertTrue(auto.problems.isEmpty())
        assertEquals(3, auto.assumptions.size)
        assertEquals(100, auto.bpm)
        assertEquals(2, auto.findings.size)
        assertTrue(auto.tracks.single().bars.all { it.draftMarker != null && it.beats.flatMap { b -> b.notes }.size == 3 })
        assertNull(entries.single().second.tuning)
        assertTrue(entries.single().second.bars.all { it.issues.isNotEmpty() })
    }
}
