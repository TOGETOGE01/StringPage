package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Join the two written staves by onset. Only a TAB column can introduce a new pitch. */
internal object PdfPairedTiming {
    data class Reading(val beats: List<PdfTabBeat>, val meter: PdfMeter)

    fun resolve(image: PdfRasterImage, staff: RasterTabStaff, left: Int, right: Int,
                digits: PdfTabFretsOnly.Reading, meter: PdfMeter, openingSignature: Boolean): Reading? {
        val columns = digits.centers
        if (columns.isEmpty() || columns.size != digits.groups.size) return null
        val linked = PdfPairedTie.expand(image, staff, left, right, columns)
        val index = linked?.map { it.second } ?: columns.indices.toList()
        val positions = linked?.map { it.first } ?: columns
        val rhythm = PdfPairedRhythm.readEvents(image, staff, left, right, positions, null) ?: return null
        val beats = join(rhythm, index, digits.groups) ?: return null
        if (pdfBeatsFit(beats, meter)) return Reading(beats, meter)
        // At a written section opening the key signature can take up most of
        // the first measure. Never shorten an interior bar just to make it fit.
        if (!openingSignature || digits.unread.isNotEmpty() || columns.size < 2 ||
            columns.first() - left < staff.gap * 5 || right - columns.last() > staff.gap * 4 ||
            beats.first().notes.isEmpty() || beats.last().notes.isEmpty() ||
            beats.all { it.denominator <= meter.unit } ||
            columns.zipWithNext().any { (a, b) -> b - a > staff.gap * 3.5 }) return null
        val length = pdfBeatLength(beats) * meter.unit
        val units = length.roundToInt()
        if (units !in 1 until meter.beats || units * 2 > meter.beats || abs(length - units) > .0001) return null
        return Reading(beats, PdfMeter(units, meter.unit))
    }

    fun join(rhythm: List<PdfTabBeat>, indices: List<Int>, groups: List<List<PdfTabNote>>): List<PdfTabBeat>? {
        if (rhythm.size !in 1..64 || groups.isEmpty() || indices.size != rhythm.count { it.notes.isNotEmpty() }) return null
        var column = 0
        var previous = -1
        val output = ArrayList<PdfTabBeat>()
        for (beat in rhythm) {
            if (beat.notes.isEmpty()) {
                output.add(beat)
                continue
            }
            val index = indices[column++]
            val notes = groups.getOrNull(index)?.takeIf { it.isNotEmpty() } ?: return null
            val tied = index == previous
            if (tied && (output.lastOrNull()?.notes.isNullOrEmpty() || notes.any { it.dead })) return null
            if (!tied && index != previous + 1) return null
            output.add(beat.copy(notes = if (tied) notes.map { it.copy(tied = true) } else notes))
            previous = index
        }
        return output.takeIf { previous == groups.lastIndex }
    }
}
