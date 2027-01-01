@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)
package com.stringpage.app

import alphaTab.Settings
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import com.stringpage.app.pdf.*
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class PdfPairedTimingTest {
    private val one = listOf(PdfTabNote(1, 2))
    private val two = listOf(PdfTabNote(2, 1), PdfTabNote(3, 3))
    private val hit = PdfTabBeat(4, listOf(PdfTabNote(1, 0)))
    private val rest = PdfTabBeat(4, emptyList())
    private val meter = PdfMeter(4, 4)
    private val box = PdfBox(0.0, 0.0, 400.0, 200.0)
    private fun readBack(bars: List<PdfTabBar>) = ScoreLoader.loadScoreFromBytes(
        Uint8Array(PdfTabGp.encode("Timing test", 110, bars).asUByteArray()), Settings())

    @Test fun restsDoNotConsumeTabColumnsAndContinuationsKeepTheirOriginalChord() {
        val beats = checkNotNull(PdfPairedTiming.join(listOf(hit, rest, hit, hit), listOf(0,1,1), listOf(one, two)))
        assertEquals(one, beats[0].notes)
        assertEquals(rest, beats[1])
        assertEquals(two, beats[2].notes)
        assertEquals(two.map { it.copy(tied = true) }, beats[3].notes)
        val bar = PdfTabBar(1, 1, box, beats, emptyList(), emptyList(), draftMarker = "检查")
        val loaded = readBack(listOf(bar)).tracks[0].staves[0].bars[0].voices[0].beats
        assertTrue(loaded[1].isRest)
        assertEquals(2, loaded[3].notes.toList().count { it.isTieDestination })
        assertNull(PdfPairedTiming.join(listOf(hit, rest, hit), listOf(0,0), listOf(one)))
        assertNull(PdfPairedTiming.join(listOf(hit, hit), listOf(0,0), listOf(one, two)))
        assertNull(PdfPairedTiming.join(listOf(hit, hit), listOf(0,0), listOf(listOf(PdfTabNote(2,0,dead=true)))))
    }

    @Test fun upperPrintedStaffNeedsAConnectorAndFiveContinuousLines() {
        val width = 800
        val height = 530
        val ink = ByteArray(width * height)
        val image = PdfRasterImage(width, height, ink)
        val tab = RasterTabStaff((0..5).map { 300 + 32 * it }, listOf(50, 750))
        fun line(y: Int) {
            for (i in y..y + 3) for (x in 50..750) ink[i * width + x] = -1
        }
        tab.rows.forEach(::line)
        for (i in 0..4) line(80 + 22 * i)
        assertNull(PdfPairedRhythm.joinedNotation(image, tab))
        for (y in 80..300) ink[y * width + 50] = -1
        val companion = checkNotNull(PdfPairedRhythm.joinedNotation(image, tab))
        assertEquals(81, companion.top)
        assertEquals(22.0, companion.gap, 0.001)
        for (y in 124..127) for (x in 245..255) ink[y * width + x] = 0
        assertNull(PdfPairedRhythm.joinedNotation(image, tab))
        line(124)
        line(190)
        assertNull(PdfPairedRhythm.joinedNotation(image, tab))
    }

    @Test fun thickStringLinesUseSpacingFromBothEndsOfTheStaff() {
        fun grids(offsets: List<Int>): List<RasterTabStaff> {
            val width = 1100
            val height = 300
            val ink = ByteArray(width * height)
            for (y in offsets) for (x in 100..1000) ink[y * width + x] = -1
            for (x in listOf(100, 550, 1000)) for (y in offsets.first()..offsets.last()) ink[y * width + x] = -1
            return PdfRasterLayout.staves(PdfRasterImage(width, height, ink))
        }
        for (firstGap in listOf(35, 41)) {
            val rows = listOf(40, 40 + firstGap, 116, 154, 192, 230)
            assertEquals(rows, grids(rows).single().rows)
        }
        assertFalse(grids(listOf(40, 81, 122, 154, 192, 230)).any { it.rows.size == 6 })
    }

    @Test fun changingOnlyUncertainMetersKeepsNotationAndPickups() {
        val short = PdfMeter(2, 4)
        val opening = PdfTabBar(1, 1, box, listOf(hit, hit), listOf(PdfTabFretsOnly.PAIRED),
            emptyList(), short, scanned = true, writtenPickupMeter = meter)
        assertSame(opening, opening.withMeterOverride(meter, true))
        val preserved = opening.copy(writtenPickupMeter = null)
        assertSame(preserved, preserved.withMeterOverride(meter, true))
        val changed = opening.withMeterOverride(meter, false)
        assertNull(changed.writtenPickupMeter)
        assertTrue(isPdfMeasureLengthIssue(changed.issues.single(), meter))
        assertNull(opening.withMeterOverride(short, false).writtenPickupMeter)
        assertTrue(changed.copy(provisionalMeter = true).withMeterOverride(short, true).issues.isEmpty())
        assertEquals(short, preserved.copy(scanned = false).withMeterOverride(meter, false).meter)
    }

    @Test fun alternatingVoicesSurviveExportButNeverMaskAManualChange() {
        val half = hit.copy(denominator = 2, notes = one)
        val silence = rest.copy(denominator = 2)
        val timeline = listOf(hit, rest, half)
        val split = PdfSplitVoices(listOf(hit, rest, silence), listOf(silence, half), timeline, meter)
        val source = PdfTabBar(1, 1, box, timeline, emptyList(), emptyList(),
            draftMarker = "检查", splitVoices = split)
        val edited = source.copy(number = 2, beats = listOf(hit, hit, half))
        assertNull(edited.activeSplit)
        assertNull(source.copy(meter = PdfMeter(2, 2)).activeSplit)
        val bars = readBack(listOf(source, edited)).tracks[0].staves[0].bars
        val layers = bars[0].voices.toList()
        assertEquals(2, layers.size)
        assertEquals(listOf(false, true, true), layers[0].beats.toList().map { it.isRest })
        assertEquals(listOf(true, false), layers[1].beats.toList().map { it.isRest })
        assertEquals(1920, layers[1].beats[1].playbackDuration.toInt())
        assertEquals(3, bars[1].voices[0].beats.sumOf { it.notes.length.toInt() })
        assertTrue(bars[1].voices.toList().drop(1).all { v -> v.beats.all { it.notes.length.toInt() == 0 } })
    }

    @Test fun shortOpeningPlaysOnlyItsWrittenBeatsAndPreservesFollowingTimeChanges() {
        val pickup = PdfTabBar(1, 1, box, List(4) { hit.copy(denominator=8) }, emptyList(), emptyList(),
            PdfMeter(2,4), writtenPickupMeter = meter, draftMarker = "弱起")
        val regular = PdfTabBar(2, 1, box, List(4) { hit }, emptyList(), emptyList())
        val changed = regular.copy(number = 3, meter = PdfMeter(3,4), beats = List(3) { hit })
        val later = pickup.copy(page = 2, number = 4)
        val score = readBack(listOf(pickup, regular, changed, later, regular.copy(number=5)))
        val bars = score.masterBars.toList()
        assertTrue(bars.first().isAnacrusis)
        assertEquals(listOf(4,4,3,2,4), bars.map { it.timeSignatureNumerator.toInt() })
        assertEquals(listOf(1920,3840,2880,1920,3840), bars.map { it.calculateDuration().toInt() })
    }

    @Test fun onlyACurvedTieAtTheSamePitchCanSupplyAnUnprintedContinuation() {
        val data = ByteArray(360 * 280)
        val img = PdfRasterImage(360, 280, data)
        fun mark(x: Int, y: Int) { data[y * 360 + x] = 255.toByte() }
        val tab = RasterTabStaff(List(6) { 160 + it * 18 }, listOf(10, 350))
        for (x in 10..350) for (line in 0..4) mark(x,44+line*12)
        for (x in listOf(60,105,190,285)) {
            for (y in 38..84) { mark(x,y); mark(x+1,y) }
            for (dy in -6..6) for (dx in -7..7) if (dx*dx*36 + dy*dy*49 <= 36*49) mark(x+7+dx,38+dy)
        }
        val digits = PdfTabFretsOnly.Reading(listOf(60.0,190.0,285.0), listOf(one,two,one), emptyList())
        fun resolve() = PdfPairedTiming.resolve(img, tab, 10, 350, digits, meter, false)
        assertNull(resolve())
        for(x in 67..112) mark(x,20)
        assertNull(resolve())
        for(x in 67..112) {
            val t=(x-67)/45.0
            val y=(28-7*4*t*(1-t)).roundToInt()
            for (dy in -1..1) mark(x,y+dy)
        }
        val timing = checkNotNull(resolve())
        assertEquals(4, timing.beats.size)
        assertEquals(one.single().copy(tied=true), timing.beats[1].notes.single())
    }

    @Test fun rescanCanRecoverInternalRestWithoutAddingANewAttack() {
        val raw = PdfTabBar(1,1,box,List(3){hit},listOf(PdfTabFretsOnly.ESTIMATED),emptyList())
        fun page(bar:PdfTabBar) = PdfTabResult(110,listOf(PdfTabTrack("TAB",6,null,listOf(bar))),360.0,true)
        val withRest = raw.copy(beats=listOf(hit,rest,hit,hit),issues=listOf(PdfTabFretsOnly.PAIRED))
        val extra = withRest.copy(beats=List(4){hit})
        assertEquals(withRest,PdfRasterRescan.combine(page(raw),listOf(page(withRest)),emptyList(),true).bars.single())
        assertEquals(raw,PdfRasterRescan.combine(page(raw),listOf(page(extra)),emptyList(),true).bars.single())
    }
}
