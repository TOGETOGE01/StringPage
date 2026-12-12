@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)
package com.stringpage.app

import alphaTab.AlphaTabView
import alphaTab.ScrollMode
import alphaTab.synth.PlayerState
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class ReaderLayoutIntegrationTest {
    private val instrument=InstrumentationRegistry.getInstrumentation()
    private fun <T> ui(action: () -> T): T {
        val result=AtomicReference<T>();instrument.runOnMainSync { result.set(action()) };return result.get()
    }
    @Test fun theCurrentWindowLeavesReadableScoreSpaceAndVisiblePlaybackControls() {
        val activity=instrument.startActivitySync(Intent(instrument.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try {
            assertFalse(instrument.targetContext.assets.list("").orEmpty().contains("morning.gp"))
            val fixture = instrument.practiceScoreUri()
            ui { activity.openUri(fixture) }
            val deadline=SystemClock.uptimeMillis()+15000
            while(!ui { activity.findViewById<Button>(R.id.play_pause).isEnabled } && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(40)
            instrument.waitForIdleSync()
            ui {
                assertTrue(activity.findViewById<Button>(R.id.play_pause).isEnabled)
                val score=activity.findViewById<AlphaTabView>(R.id.score_view)
                val visible=Rect();val shown=score.getGlobalVisibleRect(visible)
                val density=activity.resources.displayMetrics.density
                val config=activity.resources.configuration
                val brand=activity.findViewById<TextView>(R.id.app_brand)
                if(brand.text.isNotEmpty()) {
                    assertEquals("App name must remain on one line",1,brand.layout.lineCount)
                    assertEquals("App name must fit its header",0,brand.layout.getEllipsisCount(0))
                }
                assertTrue("No readable score viewport: ${config.screenWidthDp}x${config.screenHeightDp}dp, font=${config.fontScale}, visible=$visible, measured=${score.width}x${score.height}",
                    shown && visible.height()/density>=80 && visible.width()/density>=200)
                for(id in listOf(R.id.play_pause,R.id.speed_select,R.id.loop_select,R.id.reader_metronome_toggle,R.id.more_actions)) {
                    val control=activity.findViewById<Button>(id);val bounds=Rect()
                    assertTrue("Playback/import control is clipped: ${control.text}",control.getGlobalVisibleRect(bounds) && bounds.width()==control.width && bounds.height()==control.height)
                    if (id != R.id.more_actions) {
                        assertNotNull("The control has no accessible name", control.contentDescription)
                        assertEquals("Essential playback label is truncated: ${control.text}",0,control.layout?.getEllipsisCount(0) ?: 0)
                    }
                }
                assertTrue(activity.applyLoopRange(2, 3))
            }
            val seekDeadline = SystemClock.uptimeMillis() + 5000
            fun currentBar() = ui { activity.findViewById<TextView>(R.id.reader_bar_number).text.toString() }
            while (!currentBar().startsWith("小节 2 / ") && SystemClock.uptimeMillis() < seekDeadline) SystemClock.sleep(40)
            assertTrue("Paused seeks must update the bar counter: ${currentBar()}", currentBar().startsWith("小节 2 / "))
        } finally { ui { activity.finish() };instrument.waitForIdleSync() }
    }

    @Test fun readerPracticeControlsKeepThePlayerAndPickLoopEndpointsOnTheScore() {
        val activity = instrument.startActivitySync(Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun button(id: Int) = activity.findViewById<Button>(id)
        val sheet = ui { activity.findViewById<AlphaTabView>(R.id.score_view) }
        val api = sheet.api
        try {
            ui { activity.openUri(instrument.practiceScoreUri()) }
            await("score ready") { button(R.id.play_pause).isEnabled && api.boundsLookup?.isFinished == true }
            val player = ui { api.player }
            ui {
                button(R.id.reader_metronome_toggle).performClick()
                assertTrue(activity.practice.metronomeUi().enabled)
                assertTrue(button(R.id.reader_metronome_toggle).isSelected)
                button(R.id.speed_select).performClick()
            }
            await("speed panel opens") { button(R.id.reader_speed_sixty).isShown }
            ui {
                val tabs = activity.findViewById<LinearLayout>(R.id.reader_practice_tabs)
                for ((index, label) in listOf("速度", "循环", "节拍").withIndex()) {
                    val tab = tabs.getChildAt(index) as Button
                    assertEquals(label, tab.text.toString())
                    assertEquals("Practice tab is truncated: $label", 0, tab.layout.getEllipsisCount(0))
                }
                button(R.id.reader_speed_sixty).performClick()
                assertEquals(0.6, api.playbackSpeed, 0.001)
                assertTrue(button(R.id.speed_select).text.contains("60%"))
                assertSame(player, api.player)
                button(R.id.loop_select).performClick()
                button(R.id.reader_loop_select_on_score).performClick()
                assertTrue(activity.findViewById<View>(R.id.reader_loop_selection).isShown)
            }
            await("score ready to pick an endpoint") { api.boundsLookup?.isFinished == true }
            ui {
                val hit = api.boundsLookup!!.findMasterBarByIndex(0.0)!!.realBounds
                val viewport = sheet.findViewById<View>(net.alphatab.R.id.outerScroll)
                val surface = sheet.findViewById<View>(net.alphatab.R.id.renderSurface)
                val origin = IntArray(2).also(surface::getLocationOnScreen)
                val scale = viewport.measuredWidth / api.container.width
                val x = (origin[0] + (hit.x + hit.w / 2) * scale).toFloat()
                val y = (origin[1] + (hit.y + hit.h / 2) * scale).toFloat()
                repeat(2) {
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                        activity.dispatchTouchEvent(event)
                        event.recycle()
                    }
                }
                assertTrue(api.isLooping)
                assertNotNull(api.playbackRange)
                assertFalse(activity.findViewById<View>(R.id.reader_loop_selection).isShown)
                assertTrue(button(R.id.loop_select).text.contains("1–1"))
                assertSame(player, api.player)
            }
            ui { button(R.id.play_pause).performClick() }
            await("the loop plays") { api.playerState == PlayerState.Playing }
            ui {
                val bounds = Rect().also { assertTrue(sheet.getGlobalVisibleRect(it)) }
                val x = bounds.centerX().toFloat()
                val y = bounds.centerY().toFloat()
                val down = SystemClock.uptimeMillis()
                for ((action, position) in listOf(MotionEvent.ACTION_DOWN to y, MotionEvent.ACTION_MOVE to y - 60f,
                    MotionEvent.ACTION_UP to y - 85f)) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, position, 0)
                    activity.dispatchTouchEvent(event)
                    event.recycle()
                }
                assertEquals(ScrollMode.Off, sheet.settings.player.scrollMode)
                assertTrue(api.isLooping)
                assertTrue(button(R.id.reader_scroll_resume).isShown)
                button(R.id.reader_scroll_resume).performClick()
                assertEquals(ScrollMode.Continuous, sheet.settings.player.scrollMode)
                assertFalse(button(R.id.reader_scroll_resume).isShown)
                api.pause()
            }
        } finally { ui { activity.finish() }; instrument.waitForIdleSync() }
    }

    @Test fun focusReflowAndPageTurnsKeepThePlayerAndDoNotSeek() {
        val activity = instrument.startActivitySync(Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun control(id: Int) = activity.findViewById<View>(id)
        val sheet = ui { activity.findViewById<AlphaTabView>(R.id.score_view) }
        val api = sheet.api
        try {
            ui { activity.openUri(instrument.practiceScoreUri()) }
            await("score fully drawn") { control(R.id.play_pause).isEnabled && api.boundsLookup?.isFinished == true }
            val player = ui { api.player }
            val viewport = ui { sheet.height }
            ui {
                assertTrue(activity.jumpToBar(3))
                assertFalse(activity.jumpToBar(0))
                assertFalse(activity.jumpToBar(17))
            }
            await("jumped to third bar") { kotlin.math.abs(api.tickPosition - 7680.0) < 20 }
            ui { control(R.id.full_screen).performClick() }
            await("immersive layout expanded") { control(R.id.focus_play).isShown && sheet.height > viewport }
            ui {
                assertFalse(control(R.id.play_pause).isShown)
                assertTrue(control(R.id.focus_exit).isShown)
                activity.applyDisplay(ReaderDisplay(1.05, alphaTab.StaveProfile.ScoreTab, 1, false))
            }
            await("one measure per row") { api.boundsLookup?.staffSystems?.length == 16.0 && api.boundsLookup?.isFinished == true }
            instrument.waitForIdleSync()
            ui {
                assertSame(player, api.player)
                assertEquals(PlayerState.Paused, api.playerState)
                assertEquals(7680.0, api.tickPosition, 20.0)
                assertTrue(control(R.id.focus_next).isShown)
                control(R.id.focus_next).performClick()
            }
            val scroll = ui { sheet.findViewById<android.widget.ScrollView>(net.alphatab.R.id.innerScroll) }
            await("page turn suspended tracking") { scroll.scrollY > 0 && control(R.id.focus_follow).isShown }
            ui {
                assertEquals(ScrollMode.Off, sheet.settings.player.scrollMode)
                assertEquals(7680.0, api.tickPosition, 20.0)
                control(R.id.focus_follow).performClick()
                assertEquals(ScrollMode.Continuous, sheet.settings.player.scrollMode)
                control(R.id.focus_exit).performClick()
            }
            await("exited focus") { control(R.id.play_pause).isShown && !control(R.id.focus_transport).isShown }
            ui {
                assertSame(player, api.player)
                assertEquals(7680.0, api.tickPosition, 20.0)
            }
        } finally { ui { activity.finish() }; instrument.waitForIdleSync() }
    }

    @Test fun pinchReflowsOnceWithoutSeekingAndCancelLeavesScaleAlone() {
        val activity = instrument.startActivitySync(Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val sheet = ui { activity.findViewById<AlphaTabView>(R.id.score_view) }
        val api = sheet.api
        try {
            ui { activity.openUri(instrument.practiceScoreUri()) }
            await("ready to pinch") { activity.findViewById<View>(R.id.play_pause).isEnabled &&
                api.boundsLookup?.isFinished == true }
            val player = ui { api.player }
            val initial = ui { api.settings.display.scale }
            val at = ui { api.tickPosition }
            fun gesture(cancelled: Boolean) {
                val origin = IntArray(2).also(sheet::getLocationInWindow)
                val x = origin[0] + sheet.width * .54f
                val y = origin[1] + sheet.height * .55f
                val start = SystemClock.uptimeMillis()
                val props = Array(2) { index -> MotionEvent.PointerProperties().apply {
                    id = index
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                fun send(action: Int, fingers: Int, span: Float) {
                    val coords = Array(2) { index -> MotionEvent.PointerCoords().apply {
                        this.x = x + (if (index == 0) -1 else 1) * span * sheet.width
                        this.y = y
                        pressure = 1f
                        size = .5f
                    } }
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, fingers,
                        props, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                    try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                send(MotionEvent.ACTION_DOWN, 1, .10f)
                send(MotionEvent.ACTION_POINTER_DOWN or second, 2, .10f)
                send(MotionEvent.ACTION_MOVE, 2, .12f)
                send(MotionEvent.ACTION_MOVE, 2, .15f)
                assertEquals(initial, api.settings.display.scale, .001)
                if (cancelled) send(MotionEvent.ACTION_CANCEL, 2, .15f)
                else {
                    send(MotionEvent.ACTION_POINTER_UP or second, 2, .15f)
                    send(MotionEvent.ACTION_UP, 1, .15f)
                }
            }
            ui {
                gesture(true)
                assertEquals(initial, api.settings.display.scale, .001)
                gesture(false)
            }
            await("pinch reflowed") { api.boundsLookup?.isFinished == true &&
                kotlin.math.abs(api.settings.display.scale - initial * 1.5) < .011 }
            instrument.waitForIdleSync()
            ui {
                assertSame(player, api.player)
                assertEquals(PlayerState.Paused, api.playerState)
                assertEquals(at, api.tickPosition, 20.0)
                assertTrue(sheet.settings.player.enableUserInteraction)
            }
        } finally { ui { activity.finish() }; instrument.waitForIdleSync() }
    }

    @Test fun choosingTheSecondVisitSeeksToTheSecondPassOfTheWrittenBar() {
        val activity = instrument.startActivitySync(Intent(instrument.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val api = ui { activity.findViewById<AlphaTabView>(R.id.score_view).api }
        val file = java.io.File.createTempFile("repeated-section-", ".gp", activity.cacheDir)
        val uri = android.net.Uri.fromFile(file)
        try {
            val score = alphaTab.importer.AlphaTexImporter().run {
                initFromString("""\tempo 120 . 0.1.4 2.1.4 3.1.4 5.1.4 | 7.1.4 5.1.4 3.1.4 2.1.4""", alphaTab.Settings())
                readScore()
            }
            score.masterBars[0].isRepeatStart = true
            score.masterBars[1].repeatCount = 2.0
            score.rebuildRepeatGroups()
            file.writeBytes(ScoreExport.guitarProBytes(score))
            ui { activity.openUri(uri) }
            await("repeated GP ready") { activity.findViewById<Button>(R.id.play_pause).isEnabled &&
                api.tickCache?.masterBars?.length == 4.0 }
            val expected = ui { api.tickCache!!.masterBars[2].start }
            val automation = instrument.uiAutomation
            ui { assertTrue(activity.jumpToBar(1)) }
            instrument.waitForIdleSync()
            // The platform dialog's label may be a non-clickable child of a ListView.
            // Tap its actual screen coordinates instead of relying on a clickable accessibility node.
            val bounds = Rect()
            val deadline = SystemClock.uptimeMillis() + 6000
            while (bounds.isEmpty && SystemClock.uptimeMillis() < deadline) {
                automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("第 2 次演奏")
                    ?.firstOrNull { it.isVisibleToUser }?.getBoundsInScreen(bounds)
                if (bounds.isEmpty) SystemClock.sleep(80)
            }
            assertFalse("No second pass in navigation dialog", bounds.isEmpty)
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try { instrument.sendPointerSync(event) } finally { event.recycle() }
            }
            await("second pass of first bar") { kotlin.math.abs(api.tickPosition - expected) < 20 }
            ui { assertEquals(PlayerState.Paused, api.playerState) }
        } finally {
            ui { activity.finish() }
            instrument.waitForIdleSync()
            RecentLibrary(activity.getSharedPreferences("library", 0)).remove(setOf(uri.toString()), fromCatalog = true)
            ProjectPositions(activity).remove("library:$uri")
            file.delete()
        }
    }

    @Test fun bookmarkAndLayoutPreferencesAreDocumentScopedAndFollowBarInsertions() {
        assertEquals(-1, ReaderDisplay.effectiveRows(8, 360, 1.0))
        assertEquals(8, ReaderDisplay.effectiveRows(8, 960, 1.0))
        assertEquals(-1, ReaderDisplay.effectiveRows(8, 960, 1.60))
        assertEquals(-1, ReaderDisplay.effectiveRows(7, 1280, 1.0))
        assertEquals(1, ReaderDisplay.effectiveRows(1, 300, 1.60))
        val context = instrument.targetContext
        val marks = ReaderBookmarks(context)
        val store = ProjectPositions(context)
        val key = "test-" + System.nanoTime()
        val expected = mapOf(1 to "开头", 3 to "练习推弦", 9 to "过门")
        val state = ReaderSession("content://test/music", 0, "synth", 120.0, .75, 1.2, "Tab",
            true, .8, null, 4, false)
        try {
            marks.save(key, expected)
            assertEquals(expected, ReaderBookmarks(context).read(key, 9))
            assertEquals(emptyMap<Int, String>(), marks.read("$key-other", 9))
            assertEquals(expected - 9, marks.read(key, 6))
            val inserted = marks.remap(expected, ScoreStructure.BarEdit(2, true))
            assertEquals(mapOf(1 to "开头", 4 to "练习推弦", 10 to "过门"), inserted)
            assertEquals(expected, marks.remap(inserted, ScoreStructure.BarEdit(2, false)))
            store.save(key, state)
            assertEquals(state, ProjectPositions(context).read(key, state.document))
            val legacy = state.toBundle().apply { remove("barsPerLine"); remove("highlight") }
            assertEquals(state.copy(barsPerLine = -1, highlight = true), ReaderSession.fromBundle(legacy))
        } finally { store.remove(key); marks.remove(key) }
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < deadline) {
            if (ui(condition)) return
            SystemClock.sleep(40)
        }
        fail(description)
    }
}
