@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)
package com.stringpage.app

import alphaTab.Settings
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import com.stringpage.app.pdf.PdfBox
import com.stringpage.app.pdf.PdfConversionException
import com.stringpage.app.pdf.PdfGrace
import com.stringpage.app.pdf.PdfMeter
import com.stringpage.app.pdf.PdfTabBar
import com.stringpage.app.pdf.PdfTabBeat
import com.stringpage.app.pdf.PdfTabGp
import com.stringpage.app.pdf.PdfTabNote
import com.stringpage.app.pdf.PdfTabTrack
import com.stringpage.app.pdf.PdfTabTuning
import org.junit.Assert.*
import org.junit.Test

class PdfDraftExportTest {
    private fun load(bytes: ByteArray) = ScoreLoader.loadScoreFromBytes(Uint8Array(bytes.asUByteArray()), Settings())

    private fun bar(number: Int, beats: List<PdfTabBeat>, marker: String? = null, meter: PdfMeter = PdfMeter(4, 4)) =
        PdfTabBar(number, 2, PdfBox(0.0, 0.0, 300.0, 100.0), beats, emptyList(), emptyList(), meter, draftMarker = marker)

    private val rest = PdfTabBeat(1, emptyList())
    private val note = PdfTabNote(1, 3)
    private val whole = PdfTabBeat(1, listOf(note))

    @Test fun annotationsBelongToIndividualPartsAndSurviveMeterChangesAndEdits() {
        val three = PdfMeter(3, 4)
        val five = PdfMeter(5, 8)
        val quarter = PdfTabBeat(4, listOf(note))
        val treble = PdfTabTrack("吉他", 6, PdfTabTuning.standard(6), listOf(
            bar(17, listOf(rest), "休止占位 · 第 17 小节", three),
            bar(18, List(5) { quarter.copy(denominator = 8) }, meter = five)))
        val bass = PdfTabTrack("贝斯", 4, PdfTabTuning.standard(4), listOf(
            bar(17, List(3) { quarter }, "待核对 · 第 17 小节", three),
            bar(18, listOf(quarter, quarter, PdfTabBeat(8, emptyList())), "已补休止 · 第 18 小节", five)))
        val score = load(PdfTabGp.encodeTracks("草稿", 100, listOf(treble, bass)))
        val guitarBars = score.tracks[0].staves[0].bars
        val bassBars = score.tracks[1].staves[0].bars
        assertTrue(guitarBars[0].voices[0].beats[0].isFullBarRest)
        assertEquals("休止占位 · 第 17 小节", guitarBars[0].voices[0].beats[0].text)
        assertTrue(guitarBars[1].voices[0].beats.all { it.text.isNullOrEmpty() })
        assertEquals("待核对 · 第 17 小节", bassBars[0].voices[0].beats[0].text)
        assertEquals("已补休止 · 第 18 小节", bassBars[1].voices[0].beats[0].text)
        assertEquals(1, bassBars[1].voices[0].beats.count { !it.text.isNullOrEmpty() })
        assertEquals(5.0, score.masterBars[1].timeSignatureNumerator, 0.0)
        assertEquals(8.0, score.masterBars[1].timeSignatureDenominator, 0.0)
        bassBars[0].voices[0].beats[0].text = null
        val saved = load(ScoreExport.guitarProBytes(score))
        assertTrue(saved.tracks[1].staves[0].bars[0].voices[0].beats[0].text.isNullOrEmpty())
        assertEquals("休止占位 · 第 17 小节", saved.tracks[0].staves[0].bars[0].voices[0].beats[0].text)
    }

    @Test fun tiesCannotLeakAcrossClippedRangePlaceholdersOrDeadNotes() {
        val tied = whole.copy(notes = listOf(note.copy(tied = true)))
        val bars = listOf(bar(8, listOf(tied)), bar(9, listOf(tied)), bar(10, listOf(rest), "休止占位"),
            bar(11, listOf(tied)), bar(12, listOf(whole.copy(notes = listOf(note.copy(dead = true))))),
            bar(13, listOf(tied)))
        val result = load(PdfTabGp.encode("延音", 100, bars)).tracks[0].staves[0].bars
        assertFalse(result[0].voices[0].beats[0].notes[0].isTieDestination)
        assertTrue(result[1].voices[0].beats[0].notes[0].isTieDestination)
        assertTrue(result[2].voices[0].beats[0].isRest)
        for (i in listOf(3, 5)) {
            val restored = result[i].voices[0].beats[0].notes[0]
            assertFalse(restored.isTieDestination)
            assertEquals(3.0, restored.fret, 0.0)
        }
    }

    @Test fun annotationsSkipGraceNotes() {
        val grace = whole.copy(denominator = 8, grace = PdfGrace.BEFORE_BEAT)
        val bars = listOf(bar(5, listOf(grace, whole), "待核对"))
        val beats = load(PdfTabGp.encode("装饰音", 100, bars)).tracks[0].staves[0].bars[0].voices[0].beats
        assertTrue(beats[0].text.isNullOrEmpty())
        assertEquals("待核对", beats[1].text)
    }

    @Test fun addingMarkersDoesNotBypassExportChecks() {
        val marked = bar(1, listOf(whole), "待核对")
        for (invalid in listOf(marked.copy(issues = listOf("未处理的品位")),
            marked.copy(beats = listOf(whole.copy(denominator = 4))))) {
            try {
                PdfTabGp.encode("无效草稿", 90, listOf(invalid))
                fail("An unresolved or incomplete bar must not export")
            } catch (_: PdfConversionException) { /* expected */ }
        }
    }
}
