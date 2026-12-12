@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)

package com.stringpage.app

import alphaTab.collections.List as AlphaList
import alphaTab.midi.MidiFile
import alphaTab.midi.TempoChangeEvent
import alphaTab.synth.BackingTrackSyncPoint

/** Unfolded MIDI tempo map in source time, independent of practice speed. */
internal class PreparedScoreTime(file: MidiFile) {
    private data class Tempo(val tick: Double, val ms: Double, val bpm: Double)
    private val division = file.division
    private val tickShift = file.tickShift
    private val endTick = file.events.lastOrNull()?.tick ?: 0.0
    private val tempos = ArrayList<Tempo>().apply {
        add(Tempo(0.0, 0.0, 120.0))
        for (event in file.events) {
            if (event !is TempoChangeEvent) continue
            val previous = last()
            val ms = previous.ms + (event.tick - previous.tick) * 60_000.0 / (previous.bpm * division)
            if (event.tick == previous.tick) removeAt(lastIndex)
            add(Tempo(event.tick, ms, event.beatsPerMinute.takeIf { it.isFinite() && it > 0.0 } ?: 120.0))
        }
    }

    private fun at(tick: Double): Tempo {
        val index = tempos.binarySearchBy(tick) { it.tick }
        val point = tempos[if (index >= 0) index else (-index - 2).coerceAtLeast(0)]
        return Tempo(tick, point.ms + (tick - point.tick) * 60_000.0 / (point.bpm * division), point.bpm)
    }

    fun timeAt(tick: Double) = at(tick).ms
    fun scoreTimeAt(tick: Double) = timeAt(tick + tickShift)
    fun scoreTempoAt(tick: Double) = at(tick + tickShift).bpm

    /** API positions are score ticks. MIDI renderers add a lead-in for notes before beat one. */
    fun mediaTimeAt(tick: Double, map: MetronomeTimeMap, offsetMs: Double = 0.0): Double =
        map.mediaAt(scoreTimeAt(tick)) + offsetMs

    // When playing synthesized audio there is no live backing-track player. Reconstruct the
    // recording clock from the written anchors, resolving each repeat to its own played visit.
    fun recordingMap(visits: List<ScoreRecording.Visit>, points: List<ScoreRecording.Point>): MetronomeTimeMap {
        val order = visits.associateBy { it.bar to it.occurrence }
        val anchors = points.mapNotNull { point ->
            val visit = order[point.bar to point.occurrence] ?: return@mapNotNull null
            if (point.position !in 0.0..1.0 || point.timeMs < 0.0) return@mapNotNull null
            val tick = visit.start + point.position * (visit.end - visit.start)
            scoreTimeAt(tick) to point.timeMs
        }.sortedBy { it.first }
        return RecordingMetronomeMap(anchors.map { it.first }.toDoubleArray(), anchors.map { it.second }.toDoubleArray())
    }

    fun tickAt(ms: Double): Double {
        val index = tempos.binarySearchBy(ms) { it.ms }
        val point = tempos[if (index >= 0) index else (-index - 2).coerceAtLeast(0)]
        return point.tick + (ms - point.ms) * point.bpm * division / 60_000.0
    }

    fun beatMap(sampleRate: Int) = SourceBeatMap(sampleRate, tempos.map { SourceBeatMap.Tempo(it.ms, it.bpm) })

    fun unmarkedRecordingSyncPoints(duration: Double): AlphaList<BackingTrackSyncPoint> {
        // The external player only converts between media time and speed-adjusted score time
        // when it has sync points. Keep the default 1:1 mapping through both playable ends.
        val endpoint = maxOf(duration, timeAt(endTick)) + 1000.0
        val anchors = AlphaList<BackingTrackSyncPoint>()
        for (point in listOf(at(0.0), at(tickAt(endpoint)))) {
            anchors.push(BackingTrackSyncPoint().apply {
                synthTick = point.tick
                synthTime = point.ms
                syncTime = point.ms
                synthBpm = point.bpm
                syncBpm = point.bpm
            })
        }
        return anchors
    }

    fun syncPoints(offset: Double, duration: Double): AlphaList<BackingTrackSyncPoint> {
        // Adding the tempo boundaries prevents interpolation across tempo changes.
        // Reserve a frame at the end for alphaTab's final interpolation segment.
        val last = at((endTick - 1.0).coerceAtLeast(0.0))
        val points = if (last.tick > 0) tempos.takeWhile { it.tick < last.tick } + last else listOf(tempos.first())
        val anchors = AlphaList<BackingTrackSyncPoint>()
        for (point in points) {
            val sync = point.ms + offset
            if (sync < duration - 0.023 || point.tick == 0.0) anchors.push(BackingTrackSyncPoint().apply {
                synthTick = point.tick
                synthTime = point.ms
                synthBpm = point.bpm
                syncBpm = point.bpm
                syncTime = sync
            })
        }
        return anchors
    }
}
