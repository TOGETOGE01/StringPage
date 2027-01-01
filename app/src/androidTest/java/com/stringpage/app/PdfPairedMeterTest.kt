package com.stringpage.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.platform.app.InstrumentationRegistry
import com.stringpage.app.pdf.AndroidRasterGlyphs
import com.stringpage.app.pdf.PdfMeter
import com.stringpage.app.pdf.PdfPairedMeter
import com.stringpage.app.pdf.PdfRasterImage
import com.stringpage.app.pdf.RasterTabStaff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfPairedMeterTest {
    private val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
    private val glyphs = AndroidRasterGlyphs.load(assets)
    private val tab = RasterTabStaff(List(6) { 164 + it * 18 }, listOf(10, 260, 510, 760))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.createFromAsset(assets, "Bravura.otf")
        textSize = 48f
        color = Color.BLACK
    }

    private fun staff(lines: Int = 5, draw: Canvas.() -> Unit): PdfRasterImage {
        val bitmap = Bitmap.createBitmap(780, 280, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val canvas = Canvas(bitmap)
            repeat(lines) { row -> canvas.drawRect(10f, 44f + row * 12, 761f, 45f + row * 12, paint) }
            for (row in tab.rows) canvas.drawRect(10f, row.toFloat(), 761f, row + 1f, paint)
            for (x in tab.edges) canvas.drawRect(x.toFloat(), 44f, x + 1f, 255f, paint)
            canvas.draw()
            return AndroidRasterGlyphs.bitmapToInk(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun Canvas.symbol(token: String, x: Int, y: Int) {
        val box = Rect()
        paint.getTextBounds(token, 0, token.length, box)
        drawText(token, x - box.exactCenterX(), y - box.exactCenterY(), paint)
    }

    private fun Canvas.meter(x: Int, beats: Int, unit: Int) {
        symbol(('\ue080' + beats).toString(), x, 56)
        symbol(('\ue080' + unit).toString(), x, 80)
    }

    private fun read(image: PdfRasterImage, bar: Int) =
        PdfPairedMeter.read(image, tab, tab.edges[bar], tab.edges[bar + 1], glyphs)

    @Test fun readsAfterClefAndAtSubsequentBarlines() {
        val image = staff {
            symbol("\ue050", 40, 70)
            symbol("\ue262", 76, 56)
            meter(124, 4, 4)
            meter(278, 3, 4)
            meter(528, 5, 4)
        }
        assertEquals(PdfMeter(4, 4), read(image, 0))
        assertEquals(PdfMeter(3, 4), read(image, 1))
        assertEquals(PdfMeter(5, 4), read(image, 2))
    }

    @Test fun rejectsCourtesyAtEndAndDoesNotInheritEarlierSignature() {
        val image = staff { meter(108, 6, 8); meter(744, 3, 4) }
        assertEquals(PdfMeter(6, 8), read(image, 0))
        assertNull(read(image, 1))
        assertNull(read(image, 2))
        assertNull(PdfPairedMeter.read(image, tab, 730, 760, glyphs))
    }

    @Test fun rejectsTupletSingleDigitUnsupportedUnitAndSixthLine() {
        val image = staff {
            symbol("\ue883", 102, 35)
            symbol("\ue083", 278, 56)
            meter(528, 5, 3)
        }
        for (bar in 0..2) assertNull(read(image, bar))
        assertNull(read(staff(lines = 6) { meter(108, 3, 4) }, 0))
    }
}
