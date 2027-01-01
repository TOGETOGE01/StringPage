package com.stringpage.app.pdf

import com.stringpage.app.pdf.PdfAutoRepair.Kind

/** A preview and its saved copy share an immutable plan. Raw OCR and manual edits stay separate. */
internal class PdfConversionPlan private constructor(
    val tracks: List<PdfTabTrack>,
    val bpm: Int,
    val assumptions: List<String>,
    val findings: List<Finding>,
    val problems: List<String>,
    val automatic: Boolean
) {
    data class Finding(
        val trackIndex: Int, val trackName: String, val source: PdfTabBar,
        val kind: Kind, val reason: String, val output: PdfTabBar
    ) {
        // In a long scan, put missing notes ahead of repeated timing estimates.
        val priority get() = when {
            output.issues.isNotEmpty() -> 5
            kind == Kind.PLACEHOLDER -> 4
            kind == Kind.UNCERTAIN && reason != PdfTabFretsOnly.ESTIMATED && reason != PdfTabFretsOnly.PAIRED -> 3
            kind == Kind.UNCERTAIN && reason == PdfTabFretsOnly.ESTIMATED -> 2
            kind == Kind.UNCERTAIN -> 1
            kind == Kind.REPAIRED -> 1
            else -> 0
        }
        val label get() = when (kind) {
            Kind.PLACEHOLDER -> "休止占位"
            Kind.UNCERTAIN -> when (reason) {
                PdfTabFretsOnly.ESTIMATED -> "时值估算"
                PdfTabFretsOnly.PAIRED -> "五线谱匹配"
                else -> "建议核对"
            }
            Kind.REPAIRED -> "自动修复"
            Kind.ORIGINAL -> if (source.issues.isNotEmpty()) "待校对" else "技巧提示"
        }
        val detail get() = when {
            reason != PdfTabFretsOnly.PAIRED -> reason
            output.activeSplit != null -> "已分别匹配上下声部的音符和休止符"
            output.writtenPickupMeter != null -> "识别为弱起，按实际时值保留短小节"
            else -> reason
        }
    }

    val draft = automatic && (assumptions.isNotEmpty() || findings.any { it.kind != Kind.ORIGINAL })
    val count = tracks.firstOrNull()?.bars?.size ?: 0
    private val byMeasure = findings.associateBy { it.trackIndex to it.source.number }
    fun finding(trackIndex: Int, number: Int) = byMeasure[trackIndex to number]

    // A measure with multiple tracks is counted only once, at the highest severity.
    val summary: String = run {
        val counts = findings.groupBy { it.source.number }.values.map { group ->
            group.maxBy { it.priority }.label
        }.groupingBy { it }.eachCount()
        val categories = listOf("休止占位", "建议核对", "待校对", "时值估算", "五线谱匹配", "自动修复", "技巧提示")
        categories.mapNotNull { label -> counts[label]?.let { "$label $it" } }
            .joinToString(" · ").ifEmpty { if (tracks.isEmpty()) "暂时无法转换" else "未发现需校对的小节" }
    }

    companion object {
        fun create(entries: List<Pair<Int, PdfTabTrack>>, range: IntRange?, bpm: Int?, needsMeter: Boolean,
                   automatic: Boolean, emptyMessage: String? = null): PdfConversionPlan {
            val source = entries.firstOrNull()?.second?.bars.orEmpty()
            fun unavailable(message: String) =
                PdfConversionPlan(emptyList(), bpm ?: 100, emptyList(), emptyList(), listOf(message), automatic)
            if (source.isEmpty()) return unavailable(emptyMessage ?: "没有识别到可导出的小节。请换一页或使用清晰的 TAB 谱。")
            if (entries.size > 15) return unavailable("一次最多导出 15 个声部，请减少所选声部。")
            val span = range ?: source.indices
            if (span.isEmpty() || span.first < 0 || span.last !in source.indices) return unavailable("请选择有效的小节范围。")
            if (pdfRangeHasPageGap(source, span)) return unavailable("范围中间有跳过的谱页。请选择一段连续的谱页导出。")
            if (entries.any { (_, track) ->
                    track.bars.size != source.size || span.any {
                        val bar = track.bars[it]
                        bar.number != source[it].number || bar.page != source[it].page || bar.meter != source[it].meter
                    }
                }) return unavailable("所选声部的小节或拍号无法对齐，请单独选择声部。")

            val problems = mutableListOf<String>()
            val assumptions = mutableListOf<String>()
            val untuned = entries.map { it.second }.filter { it.tuning == null }
            if (bpm == null) {
                if (automatic) assumptions.add("暂用 100 BPM")
                else problems.add("缺少速度。请点击「设置速度」输入原谱的 BPM。")
            }
            if (untuned.isNotEmpty()) {
                val names = untuned.joinToString("、", limit = 3) { it.name }
                if (automatic) assumptions.add("$names 暂用标准调弦")
                else problems.add("$names 缺少调弦。请点击「设置调弦」确认各弦音高。")
            }
            if (needsMeter) {
                val provisional = span.firstOrNull { source[it].provisionalMeter } ?: span.first
                if (automatic) assumptions.add("未确认拍号，暂按 ${source[provisional].meter}")
                else problems.add("扫描谱的拍号尚未确认。请点击「确认拍号」核对原谱。")
            }

            val findings = mutableListOf<Finding>()
            val tracks = entries.map { (index, track) ->
                val repairs = if (automatic) PdfAutoRepair.plan(track) else null
                val output = span.map { i ->
                    val raw = track.bars[i]
                    val repair = repairs?.get(i)
                    val kind = repair?.kind ?: Kind.ORIGINAL
                    val marker = when (kind) {
                        Kind.ORIGINAL -> null
                        Kind.REPAIRED -> "自动修复"
                        Kind.UNCERTAIN -> "待核对"
                        Kind.PLACEHOLDER -> "休止占位"
                    }
                    val bar = if (marker == null) raw else checkNotNull(repair).bar.copy(
                        draftMarker = "$marker · 第 ${raw.number} 小节")
                    if (kind != Kind.ORIGINAL || raw.issues.isNotEmpty() || raw.review.isNotEmpty()) {
                        val reason = repair?.reason?.takeIf { it.isNotBlank() }
                            ?: (raw.issues + raw.review).firstOrNull().orEmpty()
                        findings.add(Finding(index, track.name, raw, kind, reason, bar))
                    }
                    bar
                }
                track.copy(bars = output, tuning = track.tuning ?: track.standardPitches.takeIf { automatic })
            }
            findings.sortWith(compareByDescending<Finding> { it.priority }.thenBy { it.source.number }.thenBy { it.trackIndex })
            val blocked = findings.firstOrNull { it.output.issues.isNotEmpty() }
            if (blocked != null) {
                val bar = blocked.source
                val issue = blocked.output.issues.first().trimEnd('。', '！', '？')
                problems.add("第 ${bar.number} 小节待校对。$issue。请在第 ${bar.page} 页点击「修正小节」，或调整范围。")
            } else if (tracks.none { t -> t.bars.any { bar -> bar.beats.any { it.notes.isNotEmpty() } } }) {
                problems.add("所选范围没有可播放的音符。请检查原谱是否有清晰的品位和节奏标记，或改选范围。")
            } else if (tracks.any { t -> t.bars.any { it.beats.isEmpty() || !pdfBeatsFit(it.beats, it.meter) } }) {
                problems.add("所选范围仍有小节时值异常。请在转换报告中核对。")
            } else if (range == null) problems.add("还未选择导出范围。请点击「选择小节范围」。")
            return PdfConversionPlan(tracks, bpm ?: 100, assumptions, findings, problems, automatic)
        }
    }
}
