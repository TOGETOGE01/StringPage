@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)

package com.stringpage.app

import alphaTab.model.Beat
import alphaTab.model.BrushType
import alphaTab.model.Duration
import alphaTab.model.FadeType
import alphaTab.model.GraceType
import alphaTab.model.Voice
import kotlin.math.roundToInt

internal object ScoreRhythm {
    const val WHOLE_TICKS = 4 * 960
    private val restDurations = BasicScoreEditor.EDITABLE_DURATIONS +
        listOf(Duration.OneHundredTwentyEighth, Duration.TwoHundredFiftySixth)

    fun isRegular(beat: Beat) = beat.graceType == GraceType.None && !beat.hasTuplet &&
        beat.overrideDisplayDuration == null && beat.dots in 0.0..2.0

    fun ticks(duration: Duration, dots: Int = 0): Int {
        val division = duration.value.toInt()
        val base = if (division < 0) WHOLE_TICKS * -division else WHOLE_TICKS / division
        return when (dots) { 1 -> base + base / 2; 2 -> base + (base / 4) * 3; else -> base }
    }

    fun ticks(beat: Beat): Int = if (beat.isFullBarRest) beat.voice.bar.masterBar.calculateDuration().roundToInt()
        else ticks(beat.duration, beat.dots.toInt())

    fun canReplaceRest(beat: Beat) = beat.isRest && !beat.isEmpty && isRegular(beat) &&
        beat.text.isNullOrBlank() && (beat.lyrics?.length ?: 0.0) == 0.0 && beat.automations.length == 0.0 &&
        beat.chordId == null && beat.fermata == null && beat.style == null && !beat.showTimer &&
        !beat.hasWhammyBar && !beat.isLetRing && !beat.isPalmMute && !beat.slashed &&
        beat.fade == FadeType.None && beat.brushType == BrushType.None

    fun tripletDuration(beat: Beat): Duration? {
        if (beat.isEmpty || !isRegular(beat) || beat.dots != 0.0 || beat.isLegatoOrigin ||
            beat.notes.any { ScoreTechniques.connectedNotes(it).isNotEmpty() }) return null
        val durations = BasicScoreEditor.EDITABLE_DURATIONS
        val index = durations.indexOf(beat.duration)
        return durations.getOrNull(index + 1)?.takeIf { index >= 0 && ticks(beat) == ticks(it) * 2 }
    }

    fun rests(voice: Voice, totalTicks: Int, nextBeatId: () -> Double): List<Beat> {
        var remaining = totalTicks
        val result = buildList {
            for (duration in restDurations) {
                val size = ticks(duration)
                while (remaining >= size) {
                    add(Beat().apply {
                        id = nextBeatId()
                        this.voice = voice
                        this.duration = duration
                    })
                    remaining -= size
                }
            }
        }
        require(remaining == 0) { "剩余时值无法用 GP 休止符准确表示。" }
        return result
    }
}
