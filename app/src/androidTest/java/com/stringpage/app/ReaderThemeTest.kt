package com.stringpage.app

import android.content.Context
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderThemeTest {
    @Test fun irisIsTheDefaultAndAnExplicitThemeChoiceIsPreserved() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        preferences.edit().remove("reader_theme").apply()
        try {
            assertEquals(ReaderTheme.Iris, ReaderTheme.read(context))
            ReaderTheme.Clay.save(context)
            assertEquals(ReaderTheme.Clay, ReaderTheme.read(context))
        } finally {
            preferences.edit().remove("reader_theme").apply()
        }
    }

    @Test fun everyPaletteKeepsLabelsAndScoreGlyphsReadable() {
        for (theme in ReaderTheme.entries) {
            val p = theme.palette
            val pairs = mutableListOf(p.ink to p.panel, p.muted to p.panel, p.ink to p.score,
                p.onAccent to p.accent, p.railInk to p.rail, p.railMuted to p.rail, p.railAccent to p.railActive)
            theme.gradient?.let { gradient ->
                pairs.addAll(listOf(p.onAccent to gradient.accentEnd, p.railInk to gradient.railEnd,
                    p.railMuted to gradient.railEnd, p.accent to p.score, p.muted to p.score,
                    p.ink to p.selected, p.accent to p.selected))
            }
            for ((text, surface) in pairs) {
                val contrast = ColorUtils.calculateContrast(ThemePalette.opaque(text), ThemePalette.opaque(surface))
                assertTrue("${theme.label} contrast $contrast", contrast >= 4.5)
            }
        }
    }
}
