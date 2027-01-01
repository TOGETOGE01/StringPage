package com.stringpage.app.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** Read fret numbers even when the publisher drew all stems on a separate notation staff. */
internal object PdfTabFretsOnly {
    const val ESTIMATED = "未读全节奏，时值按拍号估算"
    const val PAIRED = "已匹配上方五线谱的节奏，请对照原谱试听"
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
            // Find islands before joining digits. A visible stretch of string
            // separates two attacks, even if both together resemble a number.
            val columns = mutableListOf<RasterBox>()
            for (next in outside.columns((g * .08).roundToInt(), 165)) {
                val prev = columns.lastOrNull()
                if (prev != null && joinDigits(prev, next, lane, image, glyphs, y, g)) {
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
                    // A blurred inner loop can make two digits almost indistinguishable.
                    // Require both matchers and a sharper second pass to agree.
                    ?: small?.takeIf { it.value == score?.value && score.distance < .4 && score.separation >= .035 &&
                        it.distance < .35 && it.separation > 0 && confident(image.filter(area, 125), glyphs) == it.value }?.value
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

    private fun confident(patch: RasterPatch, glyphs: PdfRasterGlyphs) =
        glyphs.smallFret(patch)?.takeIf { it.distance < .30 && it.separation >= .08 }?.value

    private fun joinDigits(a: RasterBox, b: RasterBox, lane: RasterBox, image: PdfRasterImage,
                           glyphs: PdfRasterGlyphs, y: Int, gap: Double): Boolean {
        val space = b.left - a.right
        val width = b.right - a.left
        if (space > gap * .35 || width > gap * 2.05) return false
        val bridge = (a.right until b.left).map { it + lane.left }.filter { image[it, y] >= 95 }
        if (bridge.size < gap * .10) return space <= (gap * .18).roundToInt() || width <= gap * 1.48
        // A diagonal or crossbar can enter the suppressed center strip. Only
        // join if it extends off the string and the complete glyph is clear.
        val offset = (gap * .15).roundToInt().coerceAtLeast(2)
        val area = RasterBox(a.left + lane.left, lane.top, b.right + lane.left, lane.bottom)
        if (bridge.none { maxOf(image[it, y - offset], image[it, y + offset]) >= 145 }) return false
        return confident(image.filter(area, 94), glyphs)?.toIntOrNull() in 10..36
    }
}
