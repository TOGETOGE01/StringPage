package com.stringpage.app

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ScoreProjectsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun fixture(test: (ScoreProjects, File, DraftStore) -> Unit) {
        val context = instrumentation.targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "project-test").toFile()
        val wrapper = object : ContextWrapper(context) { override fun getFilesDir() = root }
        try {
            test(ScoreProjects(wrapper), File(root, "score-projects"), DraftStore(wrapper))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun workingCopyAndCheckpointsStayIndependentEvenWithIdenticalTitles() = fixture { store, _, _ ->
        val a = ScoreProjects.newId()
        val b = ScoreProjects.newId()
        val one = store.save(a, null, "同名", "content://one", byteArrayOf(1))
        val other = store.save(b, null, "同名", "content://two", byteArrayOf(2))
        val newer = store.save(a, one, "同名", one.source, byteArrayOf(3), checkpoint = true)
        assertTrue(runCatching { store.save(a, one, "过期", null, byteArrayOf(4)) }.isFailure)
        val latest = store.save(a, newer, "新版本", one.source, byteArrayOf(5))
        assertEquals(3, store.list().size)
        assertArrayEquals(byteArrayOf(3), store.read(newer))
        assertArrayEquals(byteArrayOf(5), store.read(latest))
        assertTrue(runCatching { store.remove(newer) }.isFailure)
        store.remove(latest)
        assertEquals(listOf(other), store.list())
        assertArrayEquals(byteArrayOf(2), store.read(other))
    }

    @Test fun boundedHistoryAndCorruptionLeaveTheLastGoodCheckpointReadable() = fixture { store, dir, _ ->
        val id = ScoreProjects.newId()
        var revision: ScoreProjects.Revision? = null
        repeat(9) {
            revision = store.save(id, revision, "版本 $it", null, byteArrayOf(it.toByte()), checkpoint = true)
        }
        assertEquals(listOf(9L, 8L, 7L, 6L, 5L), store.list().map { it.number })
        val latest = store.list().first()
        val file = File(dir, "$id-9.spg")
        val corrupt = file.readBytes().apply { this[lastIndex] = 0 }
        file.writeBytes(corrupt)
        assertTrue(runCatching { store.read(latest) }.isFailure)
        assertArrayEquals(byteArrayOf(7), store.read(store.list()[1]))
        assertTrue(runCatching { store.save(id, latest, "错误", null, byteArrayOf()) }.isFailure)
        assertEquals(5, store.list().size)
    }

    @Test fun migrationKeepsTheExactLegacyScoreAndCanBeRetried() = fixture { store, _, old ->
        val bytes = instrumentation.practiceScoreBytes()
        old.write(bytes)
        val migrated = checkNotNull(store.importLegacy())
        assertFalse(old.exists())
        assertArrayEquals(bytes, store.read(migrated))
        old.write(bytes)
        assertEquals(migrated, store.importLegacy())
        assertNull(store.importLegacy())
        assertEquals(1, store.list().size)
    }
}
