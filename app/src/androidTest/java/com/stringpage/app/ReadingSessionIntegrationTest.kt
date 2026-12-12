@file:OptIn(kotlin.contracts.ExperimentalContracts::class, ExperimentalUnsignedTypes::class)

package com.stringpage.app

import alphaTab.AlphaTabView
import alphaTab.Settings
import alphaTab.StaveProfile
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import alphaTab.synth.IExternalMediaSynthOutput
import alphaTab.synth.PlayerState
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.Rect
import android.net.Uri
import android.media.MediaPlayer
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class ReadingSessionIntegrationTest {
    private val instrument=InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var file: File
    private val api get()=activity.findViewById<AlphaTabView>(R.id.score_view).api
    private fun <T> ui(action: () -> T): T {
        val result=AtomicReference<T>();instrument.runOnMainSync { result.set(action()) };return result.get()
    }
    private fun await(description: String, condition: () -> Boolean) {
        val deadline=SystemClock.uptimeMillis()+15000
        while(SystemClock.uptimeMillis()<deadline) {
            if(ui(condition)) return
            SystemClock.sleep(40)
        }
        fail("Timed out: $description")
    }
    private fun ready()=await("score and playback ready") { activity.findViewById<Button>(R.id.play_pause).isEnabled }
    private fun selectSecondTrack() {
        MainActivity::class.java.getDeclaredMethod("selectTrack",Int::class.javaPrimitiveType).apply { isAccessible=true }.invoke(activity,1)
    }
    private fun recreate(action: () -> Unit = { activity.recreate() }) {
        val previous=activity
        ui(action)
        await("replacement activity") {
            val next=ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().firstOrNull { it!==previous }
            if(next!=null) { activity=next;true } else false
        }
        ready()
    }
    private fun nativePosition(): Int {
        val handler=(api.player!!.output as IExternalMediaSynthOutput).handler as EmbeddedAudio
        val media=EmbeddedAudio::class.java.getDeclaredField("media").apply { isAccessible=true }.get(handler) as MediaPlayer
        return media.currentPosition
    }
    @Before fun launch() {
        activity=instrument.startActivitySync(Intent(instrument.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        file=File.createTempFile("reading-session-",".gp",instrument.targetContext.cacheDir)
        val raw=instrument.practiceScoreBytes()
        val score=ScoreLoader.loadScoreFromBytes(Uint8Array(raw.asUByteArray()),Settings())
        val second=ScoreLoader.loadScoreFromBytes(Uint8Array(raw.asUByteArray()),Settings()).tracks[0]
        second.name="Second part";second.playbackInfo.primaryChannel=1.0;second.playbackInfo.secondaryChannel=2.0
        val firstVoice=second.staves[0].bars[0].voices[0]
        firstVoice.beats=alphaTab.collections.List()
        firstVoice.addBeat(alphaTab.model.Beat().apply { duration=alphaTab.model.Duration.Whole })
        score.addTrack(second);score.finish(Settings())
        file.writeBytes(ScoreExport.guitarProBytes(score))
        ui { activity.openUri(Uri.fromFile(file)) };ready()
    }
    @After fun close() {
        ui { activity.finish() };instrument.waitForIdleSync();file.delete()
    }
    @Test fun changingThemeFromLibraryStaysOnHomeAndBackReturnsToTheSameScore() {
        val context = instrument.targetContext
        val originalTheme = ReaderTheme.read(context)
        val next = if (originalTheme == ReaderTheme.Night) ReaderTheme.Forest else ReaderTheme.Night
        val name = ui { api.score!!.title }
        try {
            ui {
                activity.changeSpeed(.75)
                activity.showHome()
            }
            recreate { activity.changeTheme(next) }
            ui {
                val library = activity.findViewById<LibraryHome>(R.id.library_home)
                assertTrue(library.isShown)
                activity.onBackPressedDispatcher.onBackPressed()
                assertFalse(library.isShown)
                assertEquals(name, api.score!!.title)
                assertEquals(.75, api.playbackSpeed, .001)
            }
        } finally { originalTheme.save(context) }
    }

    @Test fun changingThemeRetainsTheOpenDraftUndoAndPracticePosition() {
        val context = instrument.targetContext
        val originalTheme = ReaderTheme.read(context)
        val next = if (originalTheme == ReaderTheme.Night) ReaderTheme.Forest else ReaderTheme.Night
        val editorAccessor = MainActivity::class.java.getDeclaredMethod("getEditor").apply { isAccessible = true }
        fun editor() = editorAccessor.invoke(activity) as BasicScoreEditor
        try {
            val originalTitle = ui { api.score!!.title }
            ui { assertTrue(editor().updateMetadata("主题切换测试", api.score!!.artist)) }
            ready()
            await("project written") { activity.project?.ready == true }
            ui {
                selectSecondTrack()
                activity.changeSpeed(0.73)
                api.masterVolume = 0.42
                assertTrue(activity.applyLoopRange(4, 6))
                api.tickPosition = 12800.0
            }
            await("initial theme seek") { kotlin.math.abs(api.tickPosition - 12800) < 20 }
            val originalScore = ui { api.score }
            val loop = ui { api.playbackRange!!.let { it.startTick to it.endTick } }
            recreate { activity.changeTheme(next) }
            await("theme seek restored") { kotlin.math.abs(api.tickPosition - 12800) < 20 }
            ui {
                assertEquals(next, ReaderTheme.read(activity))
                val sheet = activity.findViewById<AlphaTabView>(R.id.score_view)
                assertEquals(ThemePalette.opaque(next.palette.score), (sheet.background as ColorDrawable).color)
                assertSame(originalScore, api.score)
                assertEquals("主题切换测试", api.score!!.title)
                assertEquals(1, api.tracks[0].index.toInt())
                assertEquals(0.73, api.playbackSpeed, 0.0)
                assertEquals(0.42, api.masterVolume, 0.001)
                assertTrue(api.isLooping)
                assertEquals(loop, api.playbackRange!!.let { it.startTick to it.endTick })
                assertEquals(PlayerState.Paused, api.playerState)
                assertTrue(editor().undo())
            }
            ready()
            ui { assertEquals(originalTitle, api.score!!.title) }
            // Wait for the undo to reach the same project after the theme restart.
            val io = MainActivity::class.java.getDeclaredField("io").apply { isAccessible = true }
                .get(activity) as java.util.concurrent.ExecutorService
            io.submit {}.get(10, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            originalTheme.save(context)
            activity.project?.saved?.let { ScoreProjects(context).remove(it) }
        }
    }

    @Test fun multipleLocalProjectsReopenAfterSourceRemovalAndRestorePracticeSettings() {
        val context = instrument.targetContext
        val projects = ScoreProjects(context)
        val accessor = MainActivity::class.java.getDeclaredMethod("getEditor").apply { isAccessible = true }
        val ids = mutableSetOf<String>()
        fun rename(title: String) {
            ui {
                assertTrue((accessor.invoke(activity) as BasicScoreEditor).updateMetadata(title, "弦页测试"))
                ids.add(activity.project!!.id)
            }
        }
        try {
            rename("练习甲")
            ready()
            ui {
                selectSecondTrack()
                activity.changeSpeed(0.73)
                assertTrue(activity.applyLoopRange(4, 6))
                api.tickPosition = 12800.0
            }
            await("first project positioned") { kotlin.math.abs(api.tickPosition - 12800) < 20 }
            ui { activity.openUri(Uri.fromFile(file)) }
            await("opened original") { activity.project == null && api.score?.title != "练习甲" }
            ready()
            rename("练习乙")
            val first = projects.list().first { it.id == ids.first() }
            // Switch straight after the edit, before the autosave worker reports completion.
            ui { activity.openProject(first, false) }
            await("first project restored") { activity.project?.id == first.id && api.score?.title == "练习甲" }
            ready()
            await("loop, track, speed and position") {
                api.tracks[0].index == 1.0 && api.isLooping && kotlin.math.abs(api.playbackSpeed - 0.73) < 0.001 &&
                    kotlin.math.abs(api.tickPosition - 12800) < 20
            }
            assertTrue(file.delete())
            val second = projects.list().first { it.id == ids.last() }
            assertNotEquals(first.id, second.id)
            ui { activity.openProject(second, false) }
            await("second project independent of original") { api.score?.title == "练习乙" }
            ready()
            recreate()
            ui {
                assertEquals(second.id, activity.project!!.id)
                assertEquals("练习乙", api.score!!.title)
            }
            ui { activity.openProject(first, true) }
            await("fork ready") { activity.project?.ready == true && activity.project!!.id !in ids }
            ids.add(ui { activity.project!!.id })
            assertEquals(3, ids.size)
            assertTrue(projects.list().contains(first))
            assertTrue(projects.list().contains(second))
        } finally {
            projects.list().filter { it.id in ids }.distinctBy { it.id }.forEach(projects::remove)
            ids.forEach { ProjectPositions(context).remove(it) }
        }
    }

    @Test fun switchingAudioSourcesPreservesTheSelectedPassPositionAndLoop() {
        ui {
            activity.changeSpeed(.73);api.masterVolume=.35;selectSecondTrack()
            assertTrue(activity.applyLoopRange(4,6));api.tickPosition=12800.0
        }
        await("initial seek") { kotlin.math.abs(api.tickPosition-12800.0)<20 }
        val range=ui { api.playbackRange!!.let { it.startTick to it.endTick } }
        ui { activity.switchSource(false) };ready()
        ui {
            assertFalse(api.player!!.output is IExternalMediaSynthOutput)
            assertEquals("Switching to synthesized playback lost the practice position",12800.0,api.tickPosition,20.0)
            assertEquals(.73,api.playbackSpeed,0.0);assertEquals(.35,api.masterVolume,0.0001)
            assertEquals(1,api.tracks[0].index.toInt())
            assertTrue("Switching sources must preserve looping",api.isLooping)
            assertEquals(range.first,api.playbackRange!!.startTick,0.0)
            assertEquals(range.second,api.playbackRange!!.endTick,0.0)
            assertEquals(PlayerState.Paused,api.playerState)
            activity.switchSource(true)
        }
        ready();await("recording returns to the same score position") { kotlin.math.abs(api.tickPosition-12800.0)<20 }
        ui {
            assertTrue(api.isLooping)
            assertEquals(.73, api.playbackSpeed, 0.0)
            assertEquals(PlayerState.Paused, api.playerState)
        }
    }

    @Test fun recordingOffsetPreviewsLiveAndPersistsOnlyForTheSavedScore() {
        val uri = Uri.fromFile(file)
        val other = File.createTempFile("other-alignment-", ".gp", instrument.targetContext.cacheDir)
        val tick = 12800.0
        fun button(id: Int) = activity.findViewById<Button>(id)
        fun offsetLabel() = activity.findViewById<TextView>(R.id.recording_alignment_value).text.toString()
        fun seek() {
            ui { api.tickPosition = tick }
            var previous = -1
            var stable = 0
            await("native recording seek settles") {
                val position = nativePosition()
                stable = if (position > 0 && position == previous && kotlin.math.abs(api.tickPosition - tick) < 20) stable + 1 else 0
                previous = position
                stable >= 3
            }
        }
        try {
            other.writeBytes(file.readBytes())
            ui { activity.changeSpeed(.5); assertTrue(activity.applyLoopRange(4, 6)) }
            seek()
            val base = ui { nativePosition() }
            val unshiftedTime = ui { api.timePosition }
            ui {
                val entry = button(R.id.recording_alignment)
                assertTrue(entry.isShown && entry.isEnabled)
                entry.performClick()
                repeat(4) { button(R.id.recording_alignment_later).performClick() }
                assertEquals("光标延后 200 ms", offsetLabel())
            }
            await("cursor follows the adjusted score clock while the recording remains at the same position") {
                nativePosition() == base && kotlin.math.abs((unshiftedTime - api.timePosition) * .5 - 200) < 30
            }
            await("alignment panel laid out") { button(R.id.recording_alignment_save).width > 0 }
            ui {
                for (id in listOf(R.id.audio_source, R.id.recording_alignment, R.id.recording_alignment_earlier,
                    R.id.recording_alignment_later, R.id.recording_alignment_cancel, R.id.recording_alignment_save, R.id.play_pause)) {
                    val control = button(id)
                    val bounds = Rect()
                    assertTrue("Clipped alignment control: ${control.text}",
                        control.getGlobalVisibleRect(bounds) && bounds.width() == control.width && bounds.height() == control.height)
                    assertEquals("Truncated alignment control: ${control.text}", 0, control.layout.getEllipsisCount(0))
                }
                val score = activity.findViewById<AlphaTabView>(R.id.score_view)
                val visible = Rect()
                assertTrue("Score must remain visible during alignment",
                    score.getGlobalVisibleRect(visible) && visible.height() / activity.resources.displayMetrics.density >= 80)
                button(R.id.play_pause).performClick()
                assertTrue(api.isLooping)
            }
            await("recording advances with the alignment controls open") { nativePosition() > base + 100 }
            ui {
                button(R.id.recording_alignment_earlier).performClick()
                assertEquals("光标延后 150 ms", offsetLabel())
                assertEquals(PlayerState.Playing, api.playerState)
                button(R.id.play_pause).performClick()
                button(R.id.recording_alignment_save).performClick()
            }
            seek()
            ui { assertEquals((base + 150).toDouble(), nativePosition().toDouble(), 24.0) }
            ui {
                button(R.id.recording_alignment).performClick()
                repeat(5) { button(R.id.recording_alignment_earlier).performClick() }
                assertEquals("光标提前 100 ms", offsetLabel())
                button(R.id.recording_alignment_cancel).performClick()
                assertEquals("光标延后 150 ms", offsetLabel())
                activity.switchSource(false)
            }
            ready()
            ui {
                assertEquals(View.GONE, button(R.id.recording_alignment).visibility)
                activity.switchSource(true)
            }
            ready()
            seek()
            ui {
                assertEquals((base + 150).toDouble(), nativePosition().toDouble(), 24.0)
                activity.openUri(Uri.fromFile(other))
            }
            ready()
            ui {
                assertEquals("整首偏移 0 ms", offsetLabel())
                activity.openUri(uri)
            }
            ready()
            ui { assertEquals("光标延后 150 ms", offsetLabel()) }
            seek()
            ui {
                assertEquals((base + 150).toDouble(), nativePosition().toDouble(), 24.0)
                assertEquals(PlayerState.Paused, api.playerState)
            }
        } finally {
            other.delete()
            val reopened = ScoreLoader.loadScoreFromBytes(Uint8Array(file.readBytes().asUByteArray()), Settings())
            val key = RecordingAudio.alignmentKey(uri.toString(), reopened.backingTrack!!.rawAudioFile!!)
            instrument.targetContext.getSharedPreferences("recording-alignment", android.content.Context.MODE_PRIVATE)
                .edit().remove(key).apply()
        }
    }
    @Test fun combinedStavesKeepTheMixAndReopenAfterEditingAndRecreation() {
        ui { activity.switchSource(false) }
        ready()
        val player = ui { api.player }
        val mix = ui { activity.practice.snapshot() }
        fun visible() = api.tracks.toList().map { it.index.toInt() }
        fun edit() = activity.findViewById<Button>(R.id.reader_edit_toggle).performClick()
        ui {
            selectSecondTrack()
            activity.changeSpeed(.7)
            assertTrue(activity.applyLoopRange(2, 5))
            api.tickPosition = 7100.0
        }
        await("synth paused in loop") { kotlin.math.abs(api.tickPosition - 7100.0) < 20 }
        ui {
            activity.saveReadingMarks(mapOf(3 to "进副歌"))
            activity.selectVisibleTracks(setOf(0, 1))
        }
        await("two staves") { visible() == listOf(0, 1) && api.boundsLookup?.isFinished == true }
        ui {
            assertEquals(mix, activity.practice.snapshot())
            assertSame(player, api.player)
            assertTrue(api.isLooping)
            assertEquals(7100.0, api.tickPosition, 20.0)
            edit()
        }
        await("only the active track is editable") { visible() == listOf(1) }
        ui { edit() }
        await("return to the combined score") { visible() == listOf(0, 1) }
        recreate()
        await("combined score restored") { visible() == listOf(0, 1) && api.isLooping }
        ui {
            assertEquals(mapOf(3 to "进副歌"), activity.readingMarks)
            activity.saveReadingMarks(emptyMap())
            assertEquals(.7, api.playbackSpeed, .001)
            assertEquals(7100.0, api.tickPosition, 20.0)
            assertEquals(PlayerState.Paused, api.playerState)
            activity.selectVisibleTracks(setOf(0))
            activity.selectVisibleTracks(emptySet())
            assertEquals(listOf(0), visible())
        }
    }

    @Test fun recreatingTheScreenRestoresTheReadingAndPracticeContextWithoutAutoplay() {
        ui { activity.switchSource(false) };ready()
        ui {
            selectSecondTrack();activity.changeSpeed(.75)
            api.settings.display.scale=1.15;api.settings.display.staveProfile=StaveProfile.Tab
            api.updateSettings();api.render()
            assertTrue(activity.applyLoopRange(3,5));api.tickPosition=9000.0
            activity.findViewById<Button>(R.id.full_screen).performClick()
        }
        await("initial reading position") { kotlin.math.abs(api.tickPosition-9000.0)<20 }
        recreate()
        ui {
            assertFalse("Screen recreation changed the selected audio source",api.player!!.output is IExternalMediaSynthOutput)
            assertEquals("Screen recreation lost the selected track",1,api.tracks[0].index.toInt())
            assertEquals(.75,api.playbackSpeed,0.0)
            assertEquals(1.15,api.settings.display.scale,0.0);assertEquals(StaveProfile.Tab,api.settings.display.staveProfile)
            assertTrue(api.isLooping);assertNotNull(api.playbackRange)
            assertEquals("Screen recreation lost the practice position",9000.0,api.tickPosition,20.0)
            assertEquals(View.GONE,activity.findViewById<View>(R.id.library_panel).visibility)
            assertEquals("退出全屏",activity.findViewById<Button>(R.id.full_screen).contentDescription.toString())
            assertEquals("The screen must reopen paused",PlayerState.Paused,api.playerState)
        }
    }
    @Test fun recreatingEmbeddedAudioRestoresTheActualRecordingPositionAfterPreparation() {
        ui { activity.changeSpeed(.73);api.masterVolume=.4;selectSecondTrack();api.tickPosition=12800.0 }
        var previous=-1;var stable=0
        await("initial physical recording seek settles") {
            val position=nativePosition()
            stable=if(position>0 && position==previous && kotlin.math.abs(api.tickPosition-12800.0)<20) stable+1 else 0
            previous=position;stable>=3
        }
        val position=ui { nativePosition() }
        recreate()
        await("physical recording position restored") { kotlin.math.abs(nativePosition()-position)<30 && kotlin.math.abs(api.tickPosition-12800.0)<20 }
        ui {
            assertTrue(api.player!!.output is IExternalMediaSynthOutput)
            assertEquals(.73,api.playbackSpeed,0.0);assertEquals(.4,api.masterVolume,0.0001)
            assertEquals(1,api.tracks[0].index.toInt());assertEquals(PlayerState.Paused,api.playerState)
        }
        val held=ui { nativePosition() };SystemClock.sleep(200)
        ui { assertTrue("Restoring the screen must not start the recording",kotlin.math.abs(held-nativePosition())<=20) }
    }
    @Test fun recreatingAnImportedSingleTrackKeepsItsPosition() {
        val fixture = instrument.practiceScoreUri()
        ui { activity.openUri(fixture) };ready()
        ui { activity.changeSpeed(.5);api.tickPosition=4200.0 }
        await("exercise seek") { kotlin.math.abs(api.tickPosition-4200.0)<20 }
        recreate()
        await("exercise position restored") { kotlin.math.abs(api.tickPosition-4200.0)<20 }
        ui { assertEquals("Morning Strings",api.score!!.title);assertEquals(.5,api.playbackSpeed,0.0);assertEquals(PlayerState.Paused,api.playerState) }
    }
    @Test fun pausingRecordingInsideAWholeBarRestPreservesThePhysicalAndScorePosition() {
        ui { selectSecondTrack();activity.findViewById<Button>(R.id.play_pause).performClick() }
        await("recording reaches the middle of a whole-bar rest") { nativePosition()>900 && api.timePosition>900 }
        val before=ui {
            val raw=nativePosition();activity.findViewById<Button>(R.id.play_pause).performClick();raw
        }
        SystemClock.sleep(250)
        ui {
            assertEquals(PlayerState.Paused,api.playerState)
            assertTrue("Pause rewound the recording: $before -> ${nativePosition()} ms",kotlin.math.abs(before-nativePosition())<=50)
            assertEquals("Pause rewound the score clock",before.toDouble(),api.timePosition,50.0)
        }
    }
    @Test fun switchingSourceWhileRecordingPlaysPreservesThePositionBeforePauseSnapping() {
        ui { selectSecondTrack();activity.findViewById<Button>(R.id.play_pause).performClick() }
        await("recording advances") { nativePosition()>900 && api.timePosition>900 }
        val before=ui { val tick=api.tickPosition;activity.switchSource(false);tick }
        ready()
        ui {
            assertEquals(PlayerState.Paused,api.playerState)
            assertEquals("Source change must preserve the pre-pause position",before,api.tickPosition,40.0)
        }
    }
}
