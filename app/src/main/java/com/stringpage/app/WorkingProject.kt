@file:OptIn(kotlin.contracts.ExperimentalContracts::class)

package com.stringpage.app

import alphaTab.model.Score
import java.util.concurrent.atomic.AtomicLong

/** Shared across a theme restart. A stale worker may never publish over a newer edit. */
internal class WorkingProject(
    val source: String?,
    initial: ScoreProjects.Revision? = null,
    val edit: Boolean = false
) {
    val id: String = initial?.id ?: ScoreProjects.newId()
    @Volatile var saved = initial
        private set
    private var startSession = initial != null
    private val requested = AtomicLong()
    @Volatile private var written = 0L
    @Volatile var failure: Throwable? = null
        private set
    val ready get() = saved != null && requested.get() == written
    val status get() = when {
        ready -> "本机已保存"
        failure != null -> "保存失败"
        else -> "保存中…"
    }

    fun request(): Long {
        failure = null
        return requested.incrementAndGet()
    }

    @Synchronized
    fun write(store: ScoreProjects, ticket: Long, title: String, score: Score, checkpoint: Boolean) {
        if (ticket <= written || !checkpoint && ticket < requested.get()) return
        try {
            val bytes = ScoreExport.guitarProBytes(score)
            saved = store.save(id, saved, title, source, bytes, checkpoint, startSession)
            startSession = false
            written = ticket
        } catch (error: Throwable) {
            if (error !is Exception && error !is alphaTab.AlphaTabError) throw error
            if (ticket == requested.get()) failure = error
            throw error
        }
    }
}
