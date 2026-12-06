package com.stringpage.app.pdf

import kotlin.math.abs

/** Reuses only plain fret glyphs that the stock templates read confidently on this page. */
internal class PdfPageFretSamples {
    private data class Sample(val bar: Int, val height: Double, val shape: RasterShape)

    private val byFret = mutableMapOf<Int, MutableList<Sample>>()
    var collecting = true
        private set

    fun canLearn(fret: Int, bar: Int): Boolean = collecting && byFret[fret].orEmpty().let { samples ->
        samples.size < 12 && samples.count { it.bar == bar } < 2
    }

    fun learn(match: PdfRasterGlyphs.Match?, patch: RasterPatch, height: Double, bar: Int, known: Int? = null) {
        if (!collecting || match == null || match.distance > 0.43 || match.separation < 0.065) return
        val fret = match.value.toIntOrNull()?.takeIf { it in 0..36 } ?: return
        if (known != null && known != fret || !canLearn(fret, bar)) return
        val samples = byFret.getOrPut(fret) { ArrayList() }
        val shape = patch.shape() ?: return
        samples.add(Sample(bar, height, shape))
    }

    fun finishLearning(): Boolean {
        collecting = false
        return byFret.values.any { samples -> samples.distinctBy { it.bar }.size >= 2 }
    }

    fun recover(match: PdfRasterGlyphs.Match?, patch: RasterPatch, height: Double, bar: Int): String? {
        if (collecting || match == null || match.distance > 0.64) return null
        val fret = match.value.toIntOrNull() ?: return null
        val samples = byFret[fret].orEmpty()
        if (samples.size < 2) return null
        val shape = patch.shape() ?: return null
        fun distance(sample: Sample): Double = if (sample.bar != bar && abs(sample.height - height) <= 0.10)
            shape.distance(sample.shape) else Double.POSITIVE_INFINITY
        val supporting = samples.filter { distance(it) <= 0.19 }
        if (supporting.distinctBy { it.bar }.size < 2) return null
        val best = supporting.minOf(::distance)
        if (byFret.any { (other, examples) -> other != fret && examples.any { distance(it) < best + 0.06 } }) return null
        return match.value
    }
}
