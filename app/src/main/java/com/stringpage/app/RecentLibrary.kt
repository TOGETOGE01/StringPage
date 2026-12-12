package com.stringpage.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** URI bookmarks only. Removing an entry never opens or deletes its source document. */
class RecentLibrary(private val preferences: SharedPreferences) {
    data class Entry(
        val uri: String, val name: String, val fileName: String = "",
        val artist: String = "", val bars: Int = 0, val tracks: Int = 0, val bpm: Int = 0
    )

    data class Playlist(val name: String, val members: Set<String>)

    var collapsed: Boolean
        get() = preferences.getBoolean("recentCollapsed", false)
        set(value) { preferences.edit().putBoolean("recentCollapsed", value).apply() }

    @Synchronized fun entries() = read("recent")

    // Before 2.0 the recent list was the only catalog. Snapshot it before any history deletion.
    @Synchronized fun catalog() = if (preferences.contains("catalog")) read("catalog") else entries()

    private fun array(key: String) =
        runCatching { JSONArray(preferences.getString(key, "[]")) }.getOrElse { JSONArray() }

    private fun read(key: String): List<Entry> {
        val data = array(key)
        val seen = HashSet<String>()
        return buildList {
            for (index in 0 until data.length()) {
                val item = data.optJSONObject(index) ?: continue
                val uri = item.optString("uri").takeIf { it.isNotBlank() } ?: continue
                if (!seen.add(uri)) continue
                add(Entry(uri, item.optString("name").ifBlank { "本地乐谱" }, item.optString("fileName"),
                    item.optString("artist"), item.optInt("bars"), item.optInt("tracks"), item.optInt("bpm")))
            }
        }
    }

    /** Keep the entire import, in selection order, followed by older distinct entries. */
    @Synchronized fun addBatch(incoming: List<Entry>) {
        if (incoming.isEmpty()) return
        val valid = incoming.filter { it.uri.isNotBlank() }.distinctBy { it.uri }
        val uris = valid.mapTo(HashSet()) { it.uri }
        preferences.edit()
            .putString("recent", json(valid + entries().filter { it.uri !in uris }))
            .putString("catalog", json(valid + catalog().filter { it.uri !in uris })).apply()
    }

    @Synchronized fun remove(uris: Set<String>, fromCatalog: Boolean = false) {
        val edit = preferences.edit()
        if (fromCatalog) {
            edit.putString("catalog", json(catalog().filter { it.uri !in uris }))
            edit.putStringSet("stars", favorites() - uris)
            edit.putString("playlists", encode(playlists().map { it.copy(members = it.members - uris) }))
        } else if (!preferences.contains("catalog")) edit.putString("catalog", json(entries()))
        val remaining = entries().filter { it.uri !in uris }
        edit.putString("recent", json(remaining))
        if (preferences.getString("lastUri", null) in uris) edit.remove("lastUri")
        edit.apply()
    }

    @Synchronized fun clear() {
        remove(entries().mapTo(hashSetOf()) { it.uri })
        preferences.edit().remove("lastUri").apply()
    }

    fun favorites() = preferences.getStringSet("stars", emptySet()).orEmpty().toSet()

    @Synchronized fun toggleFavorite(uri: String) {
        val stars = favorites()
        preferences.edit().putStringSet("stars", if (uri in stars) stars - uri else stars + uri).apply()
    }

    fun playlists(): List<Playlist> = buildList {
        val items = array("playlists")
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val name = item.optString("name").takeIf { it.isNotBlank() } ?: continue
            val members = item.optJSONArray("members") ?: continue
            add(Playlist(name, (0 until members.length()).map { members.optString(it) }.toSet()))
        }
    }

    private fun encode(lists: List<Playlist>) = JSONArray().apply {
        lists.forEach { put(JSONObject().put("name", it.name).put("members", JSONArray(it.members))) }
    }.toString()

    @Synchronized fun savePlaylist(name: String, previous: String? = null, include: String? = null): Boolean {
        val lists = playlists().toMutableList()
        val title = name.trim()
        if (title.isBlank() || lists.any { it.name != previous && it.name.equals(title, true) }) return false
        if (previous == null) lists.add(Playlist(title, setOfNotNull(include)))
        else {
            val index = lists.indexOfFirst { it.name == previous }
            if (index < 0) return false
            lists[index] = lists[index].copy(name = title)
        }
        preferences.edit().putString("playlists", encode(lists)).apply()
        return true
    }

    @Synchronized fun deletePlaylist(name: String) {
        preferences.edit().putString("playlists", encode(playlists().filter { it.name != name })).apply()
    }

    @Synchronized fun setMembership(uri: String, names: Set<String>) {
        val lists = playlists().map {
            it.copy(members = if (it.name in names) it.members + uri else it.members - uri)
        }
        preferences.edit().putString("playlists", encode(lists)).apply()
    }

    private fun json(entries: List<Entry>) = JSONArray().apply {
        entries.forEach { put(JSONObject().put("uri", it.uri).put("name", it.name).put("fileName", it.fileName)
            .put("artist", it.artist).put("bars", it.bars).put("tracks", it.tracks).put("bpm", it.bpm)) }
    }.toString()
}
