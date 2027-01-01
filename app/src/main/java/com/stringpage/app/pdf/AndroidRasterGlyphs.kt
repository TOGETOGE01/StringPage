package com.stringpage.app.pdf

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface

internal object AndroidRasterGlyphs {
    @Volatile private var cached: PdfRasterGlyphs? = null

    @Synchronized fun load(assets: AssetManager): PdfRasterGlyphs {
        cached?.let { return it }
        val music = Typeface.createFromAsset(assets, "Bravura.otf")
        val sans = listOf(Typeface.SANS_SERIF, Typeface.create("sans-serif-condensed", Typeface.NORMAL))
        val measure = 40f
        val glyphs = ArrayList<RasterGlyph>()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val bounds = Rect()
        fun glyph(alphabet: RasterAlphabet, token: String, name: String, font: Typeface, size: Float) {
            paint.typeface = font
            paint.textSize = size
            paint.getTextBounds(token, 0, token.length, bounds)
            if (bounds.isEmpty) return
            val width = bounds.width() + 6
            val height = bounds.height() + 6
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                Canvas(bitmap).drawText(token, 3f - bounds.left, 3f - bounds.top, paint)
                val patch = bitmapToInk(bitmap).filter(RasterBox(0, 0, width, height))
                val inkBounds = patch.bounds() ?: return
                val shape = patch.shape() ?: return
                glyphs.add(RasterGlyph(alphabet, name, shape, inkBounds.height / measure.toDouble()))
            } finally { bitmap.recycle() }
        }
        val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        for (font in sans + bold) for (value in PdfRasterGlyphs.frets) {
            glyph(RasterAlphabet.FRET, value, if (value == "x") "X" else value, font, measure * 1.1f)
        }
        for (font in sans) for (number in 0..9) {
            val token = number.toString()
            glyph(RasterAlphabet.PRINT_DIGIT, token, token, font, measure * 3.0f)
            glyph(RasterAlphabet.PRINT_DIGIT, token, token, font, measure * 1.15f)
        }
        for (token in (0..9).map(Int::toString) + "X") {
            glyph(RasterAlphabet.PRINT_DIGIT, token, token, bold, measure * 1.15f)
        }
        for (font in listOf(Typeface.SERIF, Typeface.create("serif", Typeface.BOLD)) + sans) {
            for (number in 0..9) {
                val token = number.toString()
                glyph(RasterAlphabet.SCORE_DIGIT, token, token, font, measure * 1.07f)
            }
        }
        for (number in 2..9) {
            val token = number.toString()
            glyph(RasterAlphabet.PRINT_TUPLET, token, token, bold, measure * 0.74f)
        }
        for ((token, value) in PdfRasterGlyphs.rests) glyph(RasterAlphabet.REST, token, value, music, measure * 2.667f)
        for ((token, value) in PdfRasterGlyphs.flags) glyph(RasterAlphabet.FLAG, token, value, music, measure * 2.667f)
        for ((token, value) in PdfRasterGlyphs.meter) glyph(RasterAlphabet.METER, token, value, music, measure * 2.667f)
        glyph(RasterAlphabet.TUPLET, "3", "3", Typeface.create("serif", Typeface.ITALIC), measure * 1.41f)
        for (label in listOf("P.M.", "AH", "PH", "H", "P", "½", "¼", "full")) {
            glyph(RasterAlphabet.TECHNIQUE, label, label, Typeface.create("serif", Typeface.BOLD), measure * if (label == "P.M.") 1.25f else 1.1f)
        }
        for (label in listOf("H", "P")) glyph(RasterAlphabet.TECHNIQUE, label, label, Typeface.SERIF, measure * 0.96f)
        for (font in listOf(Typeface.SERIF, Typeface.create("serif", Typeface.BOLD))) {
            for (kind in PdfHarmonicKind.entries.filterNot { it == PdfHarmonicKind.NATURAL }) {
                glyph(RasterAlphabet.HARMONIC_LABEL, kind.code, kind.code, font, measure * 1.14f)
                glyph(RasterAlphabet.HARMONIC_LABEL, kind.code.map { "$it." }.joinToString(""), kind.code, font, measure * 1.14f)
            }
            glyph(RasterAlphabet.HARMONIC_LABEL, "FDBK", "FB", font, measure * 1.14f)
        }
        for (font in sans) for (value in 0..9) {
            val digit = value.toString()
            glyph(RasterAlphabet.HARMONIC_DIGIT, digit, digit, font, measure * 0.78f)
        }
        for (label in listOf("¼", "½", "¾", "full", "1½", "2", "2½", "3")) {
            glyph(RasterAlphabet.BEND_LABEL, label, label, Typeface.SERIF, measure * 1.1f)
        }
        return PdfRasterGlyphs(glyphs).also { cached = it }
    }

    fun bitmapToInk(bitmap: Bitmap, ignorePlayhead: Boolean = false): PdfRasterImage {
        val width = bitmap.width
        val height = bitmap.height
        val ink = ByteArray(width * height)
        val row = IntArray(width)
        // Screen captures can contain a colored playback cursor running through both staves.
        // Suppress only long, thin, saturated strokes and keep the black notation underneath.
        val runs = if (ignorePlayhead) IntArray(width) else null
        val minimum = (width / 40).coerceAtLeast(20)
        fun colored(c: Int): Boolean {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            return maxOf(r, g, b) - minOf(r, g, b) >= 48
        }
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for ((x, color) in row.withIndex()) {
                val brightness = (Color.red(color) * 54 + Color.green(color) * 183 + Color.blue(color) * 19) shr 8
                ink[y * width + x] = (255 - brightness).toByte()
                if (runs != null) {
                    val margin = (width / 250).coerceAtLeast(3)
                    val thin = colored(color) && x >= margin && x < width - margin &&
                        !colored(row[x - margin]) && !colored(row[x + margin])
                    runs[x] = if (thin) runs[x] + 1 else 0
                    if (runs[x] == minimum) {
                        for (yy in y - minimum + 1..y) ink[yy * width + x] = 0
                    } else if (runs[x] > minimum) ink[y * width + x] = 0
                }
            }
        }
        return PdfRasterImage(width, height, ink)
    }
}
