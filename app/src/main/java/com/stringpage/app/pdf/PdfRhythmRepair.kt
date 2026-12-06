package com.stringpage.app.pdf

/** Transfers only a checked duration change to the same recognized rhythm pattern. */
internal class PdfRhythmRepair private constructor(
    private val meter: PdfMeter,
    private val original: List<PdfTabBeat>,
    private val corrected: List<PdfTabBeat>
) {
    fun applyTo(bar: PdfTabBar): List<PdfTabBeat>? {
        if (bar.meter != meter || !isTimingOnly(bar) || bar.beats.size != original.size) return null
        if (!bar.beats.zip(original).all { (target, source) ->
            target.copy(notes = emptyList(), tremoloMarks = null, whammy = null) ==
                source.copy(notes = emptyList(), tremoloMarks = null, whammy = null) &&
                target.notes.isEmpty() == source.notes.isEmpty()
        }) return null
        val adjusted = bar.beats.mapIndexed { index, beat -> withTiming(beat, corrected[index]) } + corrected.drop(original.size)
        return adjusted.takeIf { pdfBeatsFit(it, meter) }
    }

    companion object {
        fun isTimingOnly(bar: PdfTabBar): Boolean =
            bar.issues.isNotEmpty() && bar.issues.all { isPdfMeasureLengthIssue(it, bar.meter) }

        fun from(bar: PdfTabBar, edited: List<PdfTabBeat>): PdfRhythmRepair? {
            if (!isTimingOnly(bar) || bar.beats.isEmpty() || edited.size < bar.beats.size || !pdfBeatsFit(edited, bar.meter)) return null
            if (bar.beats == edited || bar.beats.indices.any { withTiming(bar.beats[it], edited[it]) != edited[it] }) return null
            if (edited.drop(bar.beats.size).any { it != PdfTabBeat(it.denominator, emptyList(), it.triplet, it.dots) }) return null
            return PdfRhythmRepair(bar.meter, bar.beats, edited)
        }

        private fun withTiming(beat: PdfTabBeat, timing: PdfTabBeat) =
            beat.copy(denominator = timing.denominator, dots = timing.dots, triplet = timing.triplet)
    }
}
