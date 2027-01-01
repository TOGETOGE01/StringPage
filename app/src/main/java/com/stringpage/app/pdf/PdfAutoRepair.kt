package com.stringpage.app.pdf

import kotlin.math.abs

/** Builds an export copy. Neither the recognition result nor the user's corrections are changed. */
internal object PdfAutoRepair {
    enum class Kind { ORIGINAL, REPAIRED, UNCERTAIN, PLACEHOLDER }
    data class Repair(val bar: PdfTabBar, val kind: Kind, val reason: String)

    private val denominators = listOf(1, 2, 4, 8, 16, 32, 64)
    private val fullRest = listOf(PdfTabBeat(1, emptyList()))

    fun plan(track: PdfTabTrack): List<Repair> {
        val bars = track.bars
        val cleaned = bars.map { bar ->
            checkCancelled()
            sanitize(bar.beats, track.strings)
        }
        val original = BooleanArray(bars.size) { i ->
            bars[i].issues.isEmpty() && cleaned[i] == bars[i].beats && pdfBeatsFit(cleaned[i], bars[i].meter)
        }
        if (original.all { it }) return bars.map { Repair(it, Kind.ORIGINAL, "") }

        // Index only verified source material. A repair must never become evidence for another.
        val examples = mutableMapOf<Phrase, Example>()
        for ((i, bar) in bars.withIndex()) {
            if (!original[i] || bar.review.isNotEmpty()) continue
            val key = phrase(bar) ?: continue
            val known = examples[key]
            if (known == null) examples[key] = Example(bar)
            else known.include(bar)
        }
        return bars.mapIndexed { i, bar ->
            checkCancelled()
            if (original[i] || bar.invalidCorrection) Repair(bar, Kind.ORIGINAL, "")
            else repair(bar, cleaned[i], examples)
        }
    }

    private data class Fingering(val string: Int, val fret: Int, val dead: Boolean, val tied: Boolean)
    private data class Chord(val grace: PdfGrace?, val notes: List<Fingering>)
    private data class Phrase(val meter: PdfMeter, val chords: List<Chord>)

    private fun phrase(bar: PdfTabBar): Phrase? {
        if (bar.beats.count { it.grace == null && it.notes.isNotEmpty() } < 2) return null
        return Phrase(bar.meter, bar.beats.map { beat ->
            Chord(beat.grace, beat.notes.sortedBy { it.string }.map { Fingering(it.string, it.fret, it.dead, it.tied) })
        })
    }

    private class Example(val source: PdfTabBar) {
        private var repeated = false
        private var conflict = false

        fun include(bar: PdfTabBar) {
            repeated = true
            if (source.beats.indices.any { i ->
                val a = source.beats[i]
                val b = bar.beats[i]
                a.denominator != b.denominator || a.dots != b.dots || a.triplet != b.triplet
            }) conflict = true
        }

        fun timingFor(bar: PdfTabBar): List<PdfTabBeat>? {
            val adjacent = abs(source.number - bar.number) == 1 && abs(source.page - bar.page) <= 1
            if (conflict || !repeated && !adjacent) return null
            return bar.beats.zip(source.beats) { beat, pattern ->
                if (beat.grace != null) beat else beat.copy(
                    denominator = pattern.denominator, dots = pattern.dots, triplet = pattern.triplet)
            }
        }
    }

    private fun repair(bar: PdfTabBar, beats: List<PdfTabBeat>, examples: Map<Phrase, Example>): Repair {
        fun result(output: List<PdfTabBeat>, kind: Kind, reason: String) =
            Repair(bar.copy(beats = output, issues = emptyList()), kind, reason)

        if (beats.none { it.notes.isNotEmpty() }) {
            return result(fullRest, Kind.PLACEHOLDER, "未读到可用指法，以整小节休止占位")
        }
        val changed = beats != bar.beats
        val timingOnly = !changed && bar.issues.all { isPdfMeasureLengthIssue(it, bar.meter) }
        val warning = when {
            changed -> "已略过无效标记或冲突指法"
            !timingOnly -> bar.issues.first { !isPdfMeasureLengthIssue(it, bar.meter) }
            else -> ""
        }
        if (pdfBeatsFit(beats, bar.meter)) {
            return result(beats, Kind.UNCERTAIN, warning.ifEmpty { "保留已识别的音符，请核对原谱" })
        }

        if (timingOnly) {
            val match = phrase(bar)?.let(examples::get)
            if (match != null) {
                val adjusted = match.timingFor(bar)
                if (adjusted != null && pdfBeatsFit(adjusted, bar.meter)) {
                    return result(adjusted, Kind.REPAIRED, "参照第 ${match.source.number} 小节的相同指法修正时值")
                }
            }
        }

        val rests = pdfTrailingRests(beats, bar.meter)
        if (rests.isNotEmpty()) {
            val reason = "末尾补入休止符"
            return if (timingOnly) result(beats + rests, Kind.REPAIRED, reason)
            else result(beats + rests, Kind.UNCERTAIN, "$reason，$warning")
        }

        val adjusted = estimate(beats, bar.meter)
        if (adjusted == null || !pdfBeatsFit(adjusted, bar.meter)) {
            return result(fullRest, Kind.PLACEHOLDER, "音符组超出可表示的时值范围，以整小节休止占位")
        }
        val detail = if (warning.isEmpty()) "" else "，$warning"
        return result(adjusted, Kind.UNCERTAIN, "按拍号估算时值$detail")
    }

    /** Keep unambiguous chord members. A conflict never introduces a guess about a fret. */
    private fun sanitize(input: List<PdfTabBeat>, strings: Int): List<PdfTabBeat> {
        // The usual case needs neither a per-beat map nor copies of the score's note objects.
        if (input.all { beat ->
                var used = 0
                beat.denominator in denominators && beat.dots in 0..2 && beat.grace == null &&
                    beat.whammy == null && beat.tremoloMarks == null && beat.notes.all { note ->
                        val bit = 1 shl note.string
                        val unique = used and bit == 0
                        used = used or bit
                        unique && note.string in 1..strings && note.fret in 0..36 && (!note.tied || !note.dead) &&
                            note.harmonic == null && note.bend == null
                    }
            }) return input
        val beats = input.mapNotNull { beat ->
            val notes = beat.notes.filter { it.string in 1..strings && it.fret in 0..36 }
                .groupBy { it.string }.values.mapNotNull { group ->
                    val note = group.first()
                    if (group.any { it.fret != note.fret || it.dead != note.dead }) null
                    else note.copy(
                        tied = note.tied && !note.dead,
                        bend = note.bend?.takeIf { !note.dead && it.levels.all { v -> v in 0..PdfBend.MAX_PITCH } },
                        harmonic = note.harmonic?.takeIf { !note.dead && it.node > 0 && it.node <= 36 }
                    )
                }
            if (beat.grace != null && notes.isEmpty()) return@mapNotNull null
            beat.copy(
                notes = notes,
                denominator = beat.denominator.takeIf { it in denominators } ?: 4,
                dots = beat.dots.coerceIn(0, 2),
                tremoloMarks = beat.tremoloMarks?.takeIf { it in 1..3 && notes.isNotEmpty() && beat.grace == null },
                whammy = beat.whammy?.takeIf { whammy ->
                    beat.grace == null && notes.any { !it.dead } &&
                        listOfNotNull(whammy.start, whammy.middle, whammy.end).all { it in -24..24 }
                }
            )
        }
        // A grace note must lead to a sounding beat. Keep its pitch when its main note is missing.
        return beats.mapIndexed { i, beat ->
            if (beat.grace != null && beats.getOrNull(i + 1)?.notes.isNullOrEmpty()) beat.copy(grace = null)
            else beat
        }
    }

    // All supported meters can be represented in 64ths. Prefer existing relative lengths.
    // Only use dotted values that lie exactly on this grid. Reserve one unit per future event.
    private val grid = denominators.flatMap { denominator ->
        val units = 64 / denominator
        buildList {
            add(units to PdfTabBeat(denominator, emptyList()))
            if (units % 2 == 0) add(units * 3 / 2 to PdfTabBeat(denominator, emptyList(), dots = 1))
            if (units % 4 == 0) add(units * 7 / 4 to PdfTabBeat(denominator, emptyList(), dots = 2))
        }
    }

    fun estimate(beats: List<PdfTabBeat>, meter: PdfMeter): List<PdfTabBeat>? {
        val units = meter.beats * 64 / meter.unit
        var count = beats.count { it.grace == null }
        // Three 64th triplets fit into two grid units. Drop rests only when they crowd out notes.
        val events = if (count > units * 3 / 2) beats.filter { it.notes.isNotEmpty() } else beats
        count = events.count { it.grace == null }
        if (count == 0 || count > units * 3 / 2) return null
        if (count > units) {
            var triplets = (count - units) * 3
            return events.map { beat ->
                if (beat.grace != null) beat
                else beat.copy(denominator = 64, dots = 0, triplet = triplets-- > 0)
            }
        }

        val weightTotal = pdfBeatLength(events)
        // Preserve the grouping of an entire run whose triplet marking was missed.
        if (count % 3 == 0 && events.none { it.triplet } &&
            abs(weightTotal * 2 / 3 - meter.length) < 0.0001 &&
            events.filter { it.grace == null }.chunked(3).all { group ->
                group.all { it.denominator == group.first().denominator && it.dots == group.first().dots }
            }) {
            return events.map { if (it.grace == null) it.copy(triplet = true) else it }
        }

        var remaining = units
        var weight = weightTotal
        val output = events.map { beat ->
            if (beat.grace != null) return@map beat
            val length = pdfBeatLength(listOf(beat))
            val desired = remaining * length / weight
            count--
            val (size, timing) = grid.minBy { (size, _) ->
                if (size > remaining - count) Double.POSITIVE_INFINITY else abs(size - desired)
            }
            remaining -= size
            weight -= length
            beat.copy(denominator = timing.denominator, dots = timing.dots, triplet = false)
        }
        if (remaining == 0) return output
        // The manual editor caps its helpers at 64 rows. A dense but otherwise readable
        // passage may exceed that limit, so emit the residual grid units as exact rests.
        return buildList {
            addAll(output)
            for (denominator in denominators) {
                val size = 64 / denominator
                repeat(remaining / size) { add(PdfTabBeat(denominator, emptyList())) }
                remaining %= size
            }
        }
    }
}
