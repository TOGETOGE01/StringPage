@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)
package com.stringpage.app.pdf

import alphaTab.Settings
import alphaTab.collections.DoubleList
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import alphaTab.model.Automation
import alphaTab.model.Bar
import alphaTab.model.Beat
import alphaTab.model.BendPoint
import alphaTab.model.Clef
import alphaTab.model.Duration
import alphaTab.model.GraceType
import alphaTab.model.HarmonicType
import alphaTab.model.MasterBar
import alphaTab.model.Note
import alphaTab.model.Score
import alphaTab.model.SlideInType
import alphaTab.model.SlideOutType
import alphaTab.model.Track
import alphaTab.model.TremoloPickingEffect
import alphaTab.model.Tuning
import alphaTab.model.Voice
import alphaTab.model.VibratoType
import com.stringpage.app.ScoreExport

internal object PdfTabGp {
    private val durations = mapOf(1 to Duration.Whole, 2 to Duration.Half, 4 to Duration.Quarter,
        8 to Duration.Eighth, 16 to Duration.Sixteenth, 32 to Duration.ThirtySecond,
        64 to Duration.SixtyFourth)

    fun encode(title: String, bpm: Int, bars: List<PdfTabBar>): ByteArray = encodeTracks(
        title, bpm, listOf(PdfTabTrack("吉他", 6, PdfTabTuning.standard(6), bars)))

    fun encodeTracks(title: String, bpm: Int, tracks: List<PdfTabTrack>, verifyAsDraft: Boolean = false): ByteArray {
        pdfRequire(bpm in 20..400, "请输入 20 到 400 之间的 BPM。")
        pdfRequire(tracks.size in 1..15, "一次可导出 1 到 15 个声部。")
        val master = tracks.first().bars
        pdfRequire(master.isNotEmpty() && tracks.all { track ->
            track.bars.size == master.size && track.bars.zip(master).all { (bar, reference) ->
                bar.issues.isEmpty() && bar.beats.isNotEmpty() && bar.number == reference.number && bar.meter == reference.meter
            }
        }, "所选范围含有无法确认的小节，或声部未能对齐。")
        val draft = verifyAsDraft || tracks.any { track -> track.bars.any { it.draftMarker != null } }
        if (draft) for (track in tracks) for (bar in track.bars) {
            pdfRequire(pdfBeatsFit(bar.beats, bar.meter), "${track.name} 第 ${bar.number} 小节的时值与拍号不符，请检查草稿。")
        }
        val bytes = try { writeScore(title, bpm, tracks, draft) }
        catch (_: alphaTab.AlphaTabError) {
            throw PdfConversionException("无法写入这段 GP，请检查所选声部的指法或尝试缩小小节范围。")
        }
        // Release the constructed alphaTab model before opening a second copy for verification.
        if (draft) verifyDraft(bytes, tracks)
        return bytes
    }

    private fun writeScore(title: String, bpm: Int, tracks: List<PdfTabTrack>, draft: Boolean): ByteArray {
        val score = Score().apply { this.title = title }
        val master = tracks.first().bars
        for ((index, measure) in master.withIndex()) {
            score.addMasterBar(MasterBar().apply {
                // GP has an anacrusis flag for the first measure. For a later
                // section opening, keep its actual length as a short measure.
                val pickup = measure.writtenPickupMeter?.takeIf { index == 0 }
                timeSignatureNumerator = (pickup ?: measure.meter).beats.toDouble()
                timeSignatureDenominator = (pickup ?: measure.meter).unit.toDouble()
                isAnacrusis = pickup != null
                val tempo = if (index == 0) bpm else measure.bpm
                if (tempo != null) tempoAutomations.push(Automation.buildTempoAutomation(false, 0.0, tempo.toDouble(), 2.0))
            })
        }
        tracks.forEachIndexed { index, source -> addTrack(score, index, source, draft) }
        score.finish(Settings())
        return ScoreExport.guitarProBytes(score)
    }

    private fun verifyDraft(bytes: ByteArray, tracks: List<PdfTabTrack>) {
        checkCancelled()
        val restored = try {
            ScoreLoader.loadScoreFromBytes(Uint8Array(bytes.asUByteArray()), Settings())
        } catch (e: Throwable) {
            if (e is InterruptedException || e !is Exception && e !is alphaTab.AlphaTabError) throw e
            throw PdfConversionException("无法重新打开生成的 GP 草稿，请尝试缩小导出范围。")
        }
        pdfRequire(restored.tracks.length.toInt() == tracks.size &&
            restored.masterBars.length.toInt() == tracks.first().bars.size, "GP 草稿回读后声部或小节数量发生变化。")
        for ((index, track) in tracks.withIndex()) {
            val staff = restored.tracks[index].staves.singleOrNull()
            pdfRequire(staff != null && staff.bars.length.toInt() == track.bars.size, "${track.name} 回读后谱表不完整。")
            for ((position, bar) in track.bars.withIndex()) {
                checkCancelled()
                val master = restored.masterBars[position]
                val voices = staff!!.bars[position].voices.toList()
                val layers = bar.layers
                val pickup = bar.writtenPickupMeter?.takeIf { position == 0 }
                val expectedMeter = pickup ?: bar.meter
                pdfRequire(master.timeSignatureNumerator == expectedMeter.beats.toDouble() &&
                    master.timeSignatureDenominator == expectedMeter.unit.toDouble() && voices.size >= layers.size &&
                    (pickup == null || master.isAnacrusis) &&
                    layers.indices.all { i ->
                        val actual = voices[i].beats.toList()
                        val expected = layers[i]
                        actual.sumOf { it.notes.length.toInt() } == expected.sumOf { it.notes.size } &&
                            (bar.activeSplit == null || actual.size == expected.size && actual.indices.all { j ->
                                val beat = actual[j]
                                val event = expected[j]
                                beat.notes.length.toInt() == event.notes.size && beat.duration == durations[event.denominator] &&
                                    beat.dots.toInt() == event.dots && (beat.tupletNumerator == 3.0) == event.triplet
                            })
                    } && voices.drop(layers.size).all { v -> v.beats.all { it.notes.length.toInt() == 0 } } &&
                    (bar.draftMarker == null || voices.first().beats.any { it.text == bar.draftMarker }),
                    "${track.name} 第 ${bar.number} 小节回读后拍号、节奏、音符数量或校对标记发生变化，请核对原谱。")
            }
        }
    }

    private fun addTrack(score: Score, index: Int, source: PdfTabTrack, draft: Boolean) {
        val tuning = source.tuning
        pdfRequire(tuning != null && tuning.size == source.strings && tuning.all { it in 0..96 }, "请确认 ${source.name} 的调弦。")
        val track = Track().apply {
            name = source.name
            shortName = source.name.take(10)
            playbackInfo.program = if (source.isBass) 33.0 else 24.0
            val channel = if (index >= 9) index + 1 else index
            playbackInfo.primaryChannel = channel.toDouble()
            playbackInfo.secondaryChannel = channel.toDouble()
            ensureStaveCount(1.0)
        }
        score.addTrack(track)
        val staff = track.staves[0].apply {
            val pitches = DoubleList()
            tuning!!.forEach { pitches.push(it.toDouble()) }
            stringTuning = Tuning("", pitches, tuning == source.standardPitches)
            showStandardNotation = false
        }
        val layerCount = if (source.bars.any { it.activeSplit != null }) 2 else 1
        val origins = Array(layerCount) { emptyMap<Int, Int>() }
        for (measure in source.bars) {
            val bar = Bar()
            if (source.isBass) bar.clef = Clef.F4
            staff.addBar(bar)
            val layers = measure.layers
            for (i in origins.indices) {
                val voice = Voice()
                bar.addVoice(voice)
                val events = layers.getOrNull(i)
                // Preserve the voice index without adding an audible rest to a pickup.
                if (events == null) {
                    voice.addBeat(Beat().apply { isEmpty = true; duration = Duration.Whole })
                    origins[i] = emptyMap()
                    continue
                }
                val marker = measure.draftMarker.takeIf { i == 0 }
                origins[i] = addVoice(voice, events, source, marker, origins[i], draft)
            }
        }
    }

    private fun addVoice(voice: Voice, events: List<PdfTabBeat>, source: PdfTabTrack, label: String?,
                         initial: Map<Int, Int>, draft: Boolean): Map<Int, Int> {
        var previous = initial
        // GP FreeText belongs to a beat, so simultaneous tracks can carry different warnings.
        var marker = label
        for (event in events) {
            val beat = Beat().apply {
                if (marker != null && event.grace == null) {
                    text = marker
                    marker = null
                }
                duration = durations.getValue(event.denominator)
                dots = event.dots.toDouble()
                graceType = when (event.grace) {
                    PdfGrace.BEFORE_BEAT -> GraceType.BeforeBeat
                    PdfGrace.ON_BEAT -> GraceType.OnBeat
                    null -> GraceType.None
                }
                if (event.triplet) { tupletNumerator = 3.0; tupletDenominator = 2.0 }
                event.tremoloMarks?.let { count ->
                    tremoloPicking = TremoloPickingEffect().apply { marks = count.toDouble() }
                }
                event.whammy?.let {
                    addWhammyBarPoint(BendPoint(0.0, it.start.toDouble()))
                    // GP stores intermediate points even for a straight line. Repeat the end
                    // there to keep the exporter from rounding a fractional midpoint.
                    addWhammyBarPoint(BendPoint(if (it.middle == null) 60.0 else 30.0,
                        (it.middle ?: it.end).toDouble()))
                    addWhammyBarPoint(BendPoint(60.0, it.end.toDouble()))
                }
            }
            voice.addBeat(beat)
            for (fretted in event.notes) {
                pdfRequire(fretted.string in 1..source.strings)
                beat.addNote(Note().apply {
                    string = fretted.string.toDouble()
                    fret = fretted.fret.toDouble()
                    isDead = fretted.dead
                    isPalmMute = fretted.palmMute
                    isTieDestination = fretted.tied && (!draft || !fretted.dead) && previous[fretted.string] == fretted.fret
                    isGhost = fretted.ghost
                    slideInType = when (fretted.slideIn) {
                        PdfSlideIn.BELOW -> SlideInType.IntoFromBelow
                        PdfSlideIn.ABOVE -> SlideInType.IntoFromAbove
                        null -> SlideInType.None
                    }
                    slideOutType = when (fretted.slideOut) {
                        PdfSlideOut.SHIFT -> SlideOutType.Shift
                        PdfSlideOut.LEGATO -> SlideOutType.Legato
                        PdfSlideOut.UP -> SlideOutType.OutUp
                        PdfSlideOut.DOWN -> SlideOutType.OutDown
                        null -> SlideOutType.None
                    }
                    vibrato = when (fretted.vibrato) {
                        PdfVibrato.SLIGHT -> VibratoType.Slight
                        PdfVibrato.WIDE -> VibratoType.Wide
                        null -> VibratoType.None
                    }
                    isHammerPullOrigin = fretted.hammerPull
                    isLetRing = fretted.letRing
                    fretted.harmonic?.let {
                        harmonicType = when (it.kind) {
                            PdfHarmonicKind.NATURAL -> HarmonicType.Natural
                            PdfHarmonicKind.ARTIFICIAL -> HarmonicType.Artificial
                            PdfHarmonicKind.PINCH -> HarmonicType.Pinch
                            PdfHarmonicKind.TAP -> HarmonicType.Tap
                            PdfHarmonicKind.SEMI -> HarmonicType.Semi
                            PdfHarmonicKind.FEEDBACK -> HarmonicType.Feedback
                        }
                        harmonicValue = it.node
                    }
                    fretted.bend?.let { bend ->
                        addBendPoint(BendPoint(0.0, bend.start.toDouble()))
                        bend.middle?.let { addBendPoint(BendPoint(30.0, it.toDouble())) }
                        addBendPoint(BendPoint(60.0, bend.end.toDouble()))
                    }
                })
            }
            // A clipped range starts with no origin. Inserted rests must also break ties.
            val origins = if (draft) event.notes.filterNot { it.dead } else event.notes
            previous = origins.associate { it.string to it.fret }
        }
        return previous
    }
}
