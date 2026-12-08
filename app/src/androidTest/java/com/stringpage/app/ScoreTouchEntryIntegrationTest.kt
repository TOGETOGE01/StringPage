@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)

package com.stringpage.app

import alphaTab.AlphaTabView
import alphaTab.Settings
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ScoreTouchEntryIntegrationTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    @Test fun touchKeyboardWritesAcrossBarsAndBuildsAPianoChordOnTheLowerStaff() {
        val context = instrument.targetContext
        val fixture = File.createTempFile("touch-entry-", ".gp", context.cacheDir)
        val drafts = DraftStore(context)
        val previousDraft = if (drafts.exists()) drafts.read() else null
        val settings = Settings()
        var blank = ScoreStructure.newScore("触屏录入测试", ScoreStructure.Instrument.STEEL, 100, settings,
            ScoreStructure.Meter(1, 4))
        val editor = BasicScoreEditor(context, { blank }, { next, _, _ -> blank = next })
        assertTrue(editor.appendBar())
        assertTrue(editor.addTrack(ScoreStructure.Instrument.PIANO))
        fixture.writeBytes(ScoreExport.guitarProBytes(blank))
        drafts.delete()
        val activity = instrument.startActivitySync(Intent(Intent.ACTION_VIEW, Uri.fromFile(fixture), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val sheet = ui { activity.findViewById<AlphaTabView>(R.id.score_view) }
        val root = ui { activity.window.decorView }
        fun tap(value: String) {
            await(value) { ui { find(root, value)?.isEnabled == true } }
            ui { assertTrue("Clicked $value", find(root, value)!!.performClick()) }
        }
        fun activeVoice(track: Int, staff: Int, bar: Int) =
            sheet.api.score!!.tracks[track].staves[staff].bars[bar].voices[0]
        try {
            tap("编辑")
            tap("输入品位")
            tap("1"); tap("2"); tap("写入")
            await("first fret recorded") { ui { activeVoice(0, 0, 0).beats[0].notes.firstOrNull()?.fret == 12.0 } }
            tap("3"); tap("写入")
            await("next bar recorded") { ui { activeVoice(0, 0, 1).beats[0].notes.firstOrNull()?.fret == 3.0 } }
            ui {
                assertNotNull(find(root, "收起键盘"))
                assertTrue(sheet.getGlobalVisibleRect(Rect()))
                MainActivity::class.java.getDeclaredMethod("selectTrack", Int::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(activity, 1)
            }
            tap("谱表 1")
            val optionBounds = Rect()
            await("bass staff option") {
                val option = instrument.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText("第 2 谱表 · 低音")
                    .orEmpty().firstOrNull()
                option?.getBoundsInScreen(optionBounds)
                !optionBounds.isEmpty
            }
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, optionBounds.exactCenterX(),
                    optionBounds.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                instrument.sendPointerSync(event)
                event.recycle()
            }
            await("lower staff selected") { ui { find(root, "谱表 2") != null } }
            tap("输入音高")
            ui {
                val stay = find(root, "留在本拍") as CheckBox
                stay.performClick()
                assertTrue(stay.isChecked)
            }
            tap("C3"); tap("E3")
            await("two chord notes") { ui { activeVoice(1, 1, 0).beats[0].notes.length == 2.0 } }
            ui {
                assertNotNull(find(root, "导出 GP"))
                val restored = ScoreLoader.loadScoreFromBytes(
                    Uint8Array(ScoreExport.guitarProBytes(sheet.api.score!!).asUByteArray()), settings)
                assertEquals(listOf(12.0, 3.0), restored.tracks[0].staves[0].bars.toList().map { it.voices[0].beats[0].notes[0].fret })
                val piano = restored.tracks[1].staves
                assertEquals(0.0, piano[0].bars[0].voices[0].beats[0].notes.length, 0.0)
                assertEquals(listOf(48.0, 52.0), piano[1].bars[0].voices[0].beats[0].notes.toList().map { it.realValue })
            }
        } finally {
            val io = MainActivity::class.java.getDeclaredField("io").apply { isAccessible = true }.get(activity) as ExecutorService
            io.submit {}.get(10, TimeUnit.SECONDS)
            ui { activity.finish() }
            instrument.waitForIdleSync()
            if (previousDraft != null) drafts.write(previousDraft) else drafts.delete()
            fixture.delete()
        }
    }

    private fun find(view: View, value: String): View? {
        if (!view.isShown) return null
        if (view.contentDescription?.toString() == value || (view as? TextView)?.text?.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            find(view.getChildAt(i), value)?.let { return it }
        }
        return null
    }

    private fun await(description: String, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(40)
        }
        fail("Timed out: $description")
    }

    private fun <T> ui(action: () -> T): T {
        val value = AtomicReference<T>()
        instrument.runOnMainSync { value.set(action()) }
        return value.get()
    }
}
