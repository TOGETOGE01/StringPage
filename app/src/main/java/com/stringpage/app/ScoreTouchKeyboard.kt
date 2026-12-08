package com.stringpage.app

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** A persistent, compact keyboard for the current edit location. */
internal class ScoreTouchKeyboard(
    private val context: Context,
    private val onFret: (Int) -> Boolean,
    private val onPitch: (Int) -> Unit
) {
    private var fretMode = true
    private var compact = false
    private var ready = false
    private var digits = ""
    private var octave = 4
    private lateinit var readout: TextView
    private val pitchKeys = mutableListOf<Button>()
    private var write: Button? = null
    private var down: Button? = null
    private var up: Button? = null
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setBackgroundColor(AppUi.canvas)
        setPadding(0, dp(3), 0, dp(2))
    }
    val isOpen get() = view.visibility == View.VISIBLE

    fun open(frets: Boolean, initialOctave: Int, compact: Boolean) {
        fretMode = frets
        octave = initialOctave.coerceIn(-1, 9)
        digits = ""
        this.compact = compact
        view.visibility = View.VISIBLE
        rebuild()
    }

    fun close() {
        view.visibility = View.GONE
        digits = ""
    }

    fun updateReady(value: Boolean) {
        ready = value
        if (isOpen) updateKeys()
    }

    fun setCompact(value: Boolean) {
        if (compact == value) return
        compact = value
        if (isOpen) rebuild()
    }

    fun clearDigits() {
        if (digits.isEmpty()) return
        digits = ""
        if (isOpen) updateKeys()
    }

    fun typeDigit(digit: String) {
        digits = (digits + digit).take(2)
        updateKeys()
    }

    fun deleteDigit() {
        digits = digits.dropLast(1)
        updateKeys()
    }

    fun commitFret() {
        val fret = digits.toIntOrNull()?.takeIf { it in 0..BasicScoreEditor.MAX_FRET } ?: return
        if (ready && onFret(fret)) clearDigits()
    }

    private fun rebuild() {
        view.removeAllViews()
        pitchKeys.clear()
        write = null; down = null; up = null
        readout = TextView(context).apply {
            setTextColor(AppUi.ink)
            typeface = AppUi.medium
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = dp(68)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val keys = if (fretMode) {
            (0..9).map { number -> key(number.toString()) { typeDigit(number.toString()) } }
        } else {
            NOTE_NAMES.mapIndexed { index, name -> key(name, index in ACCIDENTALS) { onPitch((octave + 1) * 12 + index) } }
                .also { pitchKeys.addAll(it) }
        }
        val commands = if (fretMode) {
            val erase = key("回删") { deleteDigit() }
            val commit = key("写入", true) { commitFret() }.also { write = it }
            listOf(readout, erase, commit)
        } else {
            val lower = key("低八度") { octave--; updateKeys() }.also { down = it }
            val higher = key("高八度") { octave++; updateKeys() }.also { up = it }
            listOf(lower, readout, higher)
        }
        if (compact) {
            view.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = true
                addView(line(commands + keys, weighted = false))
            })
        } else {
            val rows = if (fretMode) listOf(keys.take(5) + commands[1], keys.drop(5) + commands[2])
                else listOf(keys.take(6), keys.drop(6))
            if (fretMode) view.addView(readout, LinearLayout.LayoutParams(-1, dp(24)))
            else view.addView(line(commands, weighted = true))
            for (controls in rows) view.addView(line(controls, weighted = true))
        }
        updateKeys()
    }

    private fun updateKeys() {
        if (fretMode) {
            val valid = digits.toIntOrNull()?.let { it in 0..BasicScoreEditor.MAX_FRET } == true
            readout.text = when {
                digits.isEmpty() -> "0–${BasicScoreEditor.MAX_FRET} 品"
                valid -> "$digits 品"
                else -> "品位超出范围"
            }
            write?.let { enable(it, ready && valid) }
        } else {
            readout.text = "C$octave–B$octave"
            down?.let { enable(it, octave > -1) }
            up?.let { enable(it, octave < 9) }
            pitchKeys.forEachIndexed { index, button ->
                button.contentDescription = "${NOTE_NAMES[index]}$octave"
                enable(button, ready && (octave + 1) * 12 + index <= 127)
            }
        }
    }

    private fun enable(button: Button, enabled: Boolean) {
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.45f
    }

    private fun line(controls: List<View>, weighted: Boolean) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        for ((index, control) in controls.withIndex()) {
            addView(control, LinearLayout.LayoutParams(if (weighted) 0 else -2, dp(44), if (weighted) 1f else 0f).apply {
                if (index > 0) marginStart = dp(3)
            })
        }
    }

    private fun key(label: String, highlighted: Boolean = false, action: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setSingleLine()
        minWidth = dp(42)
        minimumWidth = dp(42)
        setPadding(dp(3), 0, dp(3), 0)
        setTextColor(if (highlighted) AppUi.onAccent else AppUi.ink)
        background = AppUi.ripple(context, if (highlighted) AppUi.accent else AppUi.panel, 9)
        stateListAnimator = null
        setOnClickListener { action() }
    }

    private fun dp(value: Int) = AppUi.dp(context, value)

    companion object {
        val NOTE_NAMES = listOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
        private val ACCIDENTALS = setOf(1, 3, 6, 8, 10)
    }
}
