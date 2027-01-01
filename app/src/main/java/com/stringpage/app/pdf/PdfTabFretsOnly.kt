package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Read fret numbers even when the publisher drew all stems on a separate notation staff. */
internal object PdfTabFretsOnly {
    const val ESTIMATED = "未读全节奏，时值按拍号估算"
    const val PAIRED = "按上方五线谱推算节奏，请核对"
    private data class Token(val x: Double, val note: PdfTabNote)
    data class Reading(val centers: List<Double>, val groups: List<List<PdfTabNote>>, val unread: List<PdfReviewRegion>)

    fun read(staff: RasterTabStaff, field: RasterPatch, glyphs: PdfRasterGlyphs, image: PdfRasterImage): Reading? {
        val g = staff.gap
        val tokens = ArrayList<Token>()
        val unread = ArrayList<PdfReviewRegion>()
        val half = (g * 0.47).roundToInt()
        val mid = (g * 0.14).roundToInt().coerceAtLeast(1)
        for ((index, y) in staff.rows.withIndex()) {
            val lane = RasterBox(field.box.left, y - half, field.box.right, y + half + 1)
            val raw = field.crop(lane) ?: continue
            // Ignore short fragments of the string between digits when finding
            // columns. Preserve the center stroke of actual digits for OCR.
            val outside = raw.pixels.filter(RasterBox(0, 0, lane.width, lane.height), 90) { _, row ->
                abs(row - half) <= mid
            }
            // A thin "1" can leave a wider gap before the ones digit. Only merge
            // when both shapes fit one fret and the intervening string is interrupted.
            val columns = mutableListOf<RasterBox>()
            for (next in outside.columns((g * .18).roundToInt(), 165)) {
                val prev = columns.lastOrNull()
                if (prev != null && next.left - prev.right <= g * .35 &&
                    next.right - prev.left <= g * 1.48 &&
                    (prev.right until next.left).count { x -> image[x + lane.left, y] >= 95 } < g * .10) {
                    columns[columns.lastIndex] = prev.copy(right = next.right)
                } else columns.add(next)
            }
            for (column in columns) {
                val area = RasterBox(column.left + lane.left, lane.top, column.right + lane.left, lane.bottom)
                val patch = image.filter(area, 94)
                val ink = patch.bounds(105) ?: continue
                if (ink.height / g !in .53..1.03 || ink.width / g !in .12..2.05 ||
                    abs(ink.midY - y) > g * .16 || ink.top > y - mid || ink.bottom < y + mid) continue
                // Exclude vertical barlines and tall connecting strokes.
                if (ink.height >= lane.height - 1 && ink.width < g * .27) continue
                val h = ink.height / g
                val score = if (ink.width < g * .78) glyphs.match(RasterAlphabet.SCORE_DIGIT, patch, h) else null
                val small = glyphs.smallFret(patch)
                val fret = small?.takeIf { it.distance < .55 && it.separation >= .022 }?.value
                    ?: score?.takeIf { it.distance <= .45 && it.separation >= .055 }?.value
                    ?: glyphs.match(RasterAlphabet.FRET, patch, h)?.takeIf {
                        it.distance <= .49 && it.separation >= .045
                    }?.value
                val position = if (fret == "X") 0 else fret?.removeSurrounding("(", ")")?.toIntOrNull()
                if (position == null || position !in 0..36) {
                    unread.add(PdfReviewRegion(PdfBox(ink.left.toDouble(), ink.top.toDouble(),
                        ink.right.toDouble(), ink.bottom.toDouble()), "第 ${index + 1} 弦品位需确认"))
                    continue
                }
                tokens.add(Token(ink.midX, PdfTabNote(staff.rows.size - index, position, dead = fret == "X",
                    tied = fret?.startsWith("(") == true)))
            }
        }
        if (tokens.isEmpty()) return null
        val chords = mutableListOf<MutableList<Token>>()
        for (token in tokens.sortedBy { it.x }) {
            val group = chords.lastOrNull()
            if (group == null || token.x - group.first().x > g * .42) {
                chords.add(mutableListOf(token))
            } else if (group.none { it.note.string == token.note.string }) group.add(token)
            else return null
        }
        if (chords.size > 64) return null
        return Reading(chords.map { group -> group.sumOf { it.x } / group.size },
            chords.map { group -> group.map { it.note }.sortedBy { it.string } }, unread)
    }
}
