package com.stringpage.app

import android.content.Context
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Each local revision contains its own metadata and GP payload. No separately committed index. */
internal class ScoreProjects(context: Context) {
    private val directory = File(context.filesDir, "score-projects")
    private val legacy = DraftStore(context)

    data class Revision(
        val id: String, val number: Long, val title: String, val savedAt: Long,
        val stamp: String, val checkpoint: Boolean, val source: String?
    )

    companion object {
        private const val MAGIC = 0x53504701 // SPG format 1
        private const val HISTORY = 5
        private val lock = Any()
        private val fileName = Regex("([a-f0-9-]{36})-([0-9]+)\\.spg")
        fun newId(): String = UUID.randomUUID().toString()
    }

    private fun file(id: String, number: Long): File {
        require(UUID.fromString(id).toString() == id && number > 0)
        return File(directory, "$id-$number.spg")
    }

    private fun header(input: DataInputStream, id: String, number: Long): Revision {
        require(input.readInt() == MAGIC) { "无法读取这个版本的工程。" }
        val data = JSONObject(input.readUTF())
        return Revision(id, number, data.getString("title"), data.getLong("time"),
            data.getString("stamp"), data.getBoolean("checkpoint"), data.optString("source").ifBlank { null })
    }

    private fun versions(id: String): List<Long> = directory.listFiles().orEmpty().mapNotNull {
        val match = fileName.matchEntire(it.name) ?: return@mapNotNull null
        if (match.groupValues[1] == id) match.groupValues[2].toLongOrNull() else null
    }.sortedDescending()

    fun list(): List<Revision> = synchronized(lock) {
        directory.listFiles().orEmpty().mapNotNull { entry ->
            val match = fileName.matchEntire(entry.name) ?: return@mapNotNull null
            val (id, index) = match.destructured
            runCatching {
                DataInputStream(FileInputStream(entry).buffered()).use { header(it, id, index.toLong()) }
            }.getOrNull()
        }.sortedByDescending { it.number }
    }

    fun read(revision: Revision): ByteArray = synchronized(lock) {
        val entry = file(revision.id, revision.number)
        DataInputStream(FileInputStream(entry).buffered()).use { input ->
            require(header(input, revision.id, revision.number) == revision) { "工程已更新，请重新打开。" }
            val size = input.readInt()
            require(size in 1..MainActivity.MAX_FILE && size <= entry.length()) { "工程文件不完整。" }
            val expected = ByteArray(32).also(input::readFully)
            val bytes = ByteArray(size).also(input::readFully)
            require(input.read() == -1 && MessageDigest.isEqual(expected, sha256(bytes))) {
                "工程校验失败，请从历史版本中打开其他副本。"
            }
            bytes
        }
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Repeated autosaves in one editing session replace only its working copy. */
    fun save(id: String, previous: Revision?, title: String, source: String?, bytes: ByteArray,
             checkpoint: Boolean = false, startSession: Boolean = false): Revision = synchronized(lock) {
        require(bytes.size in 1..MainActivity.MAX_FILE) { "工程为空或超过 128 MB。" }
        check(directory.isDirectory || directory.mkdirs()) { "无法创建工程目录。" }
        val versions = versions(id)
        val latest = versions.firstOrNull()
        check(latest == previous?.number && (previous == null || previous.id == id)) {
            "工程已在其他窗口更新，请导出 GP 副本保留本次修改。"
        }
        if (previous != null) {
            val current = DataInputStream(FileInputStream(file(id, previous.number)).buffered()).use {
                header(it, id, previous.number)
            }
            check(current.stamp == previous.stamp) { "工程已更新，请导出 GP 副本保留本次修改。" }
        }
        val append = previous == null || startSession || previous.checkpoint
        val number = if (append) (latest ?: 0L) + 1L else checkNotNull(latest)
        val revision = Revision(id, number, title.take(512).ifBlank { "未命名乐谱" },
            System.currentTimeMillis(), newId(), checkpoint, source)
        val data = JSONObject().put("title", revision.title).put("time", revision.savedAt)
            .put("stamp", revision.stamp).put("checkpoint", checkpoint).put("source", source)
        val temp = File.createTempFile("writing-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { stream ->
                val output = DataOutputStream(stream.buffered())
                output.writeInt(MAGIC)
                output.writeUTF(data.toString())
                output.writeInt(bytes.size)
                output.write(sha256(bytes))
                output.write(bytes)
                output.flush()
                stream.fd.sync()
            }
            Files.move(temp.toPath(), file(id, number).toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        if (append) versions.drop(HISTORY - 1).forEach { file(id, it).delete() }
        revision
    }

    fun remove(latest: Revision) = synchronized(lock) {
        val versions = versions(latest.id)
        check(versions.firstOrNull() == latest.number) { "工程已更新，请重新选择。" }
        val current = DataInputStream(FileInputStream(file(latest.id, latest.number)).buffered()).use {
            header(it, latest.id, latest.number)
        }
        check(current == latest) { "工程已更新，请重新选择。" }
        versions.asReversed().forEach { check(file(latest.id, it).delete()) { "无法删除工程版本。" } }
    }

    /** Only remove the old recovery file once its replacement reads back byte for byte. */
    fun importLegacy(): Revision? = synchronized(lock) {
        if (!legacy.exists()) return null
        val bytes = legacy.read()
        val id = UUID.nameUUIDFromBytes(sha256(bytes)).toString()
        val revision = list().firstOrNull { it.id == id && it.number == 1L }
            ?: save(id, null, "旧版恢复草稿", null, bytes, checkpoint = true)
        check(read(revision).contentEquals(bytes)) { "旧版草稿迁移校验失败。" }
        legacy.delete()
        revision
    }
}
