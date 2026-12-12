package com.stringpage.app

import android.content.Context
import android.os.Bundle
import org.json.JSONObject

/** Reading position changes independently of score revisions and should never re-encode audio. */
internal class ProjectPositions(context: Context) {
    private val preferences = context.getSharedPreferences("project-positions", Context.MODE_PRIVATE)

    fun save(id: String, state: ReaderSession) {
        val data = JSONObject()
        val bundle = state.toBundle()
        for (name in bundle.keySet()) {
            @Suppress("DEPRECATION")
            val value = bundle.get(name)
            if (value is Double && !value.isFinite()) continue
            data.put(name, value)
        }
        preferences.edit().putString(id, data.toString()).apply()
    }

    fun read(id: String, identity: String): ReaderSession? {
        val raw = preferences.getString(id, null) ?: return null
        return runCatching {
            val data = JSONObject(raw)
            val bundle = Bundle()
            for (name in data.keys()) {
                when (name) {
                    "version", "track", "fromBar", "toBar", "barsPerLine" -> bundle.putInt(name, data.getInt(name))
                    "source", "notation", "additionalTracks" -> bundle.putString(name, data.getString(name))
                    "fullScreen", "loopEnabled", "highlight" -> bundle.putBoolean(name, data.getBoolean(name))
                    "tick", "speed", "scale", "masterVolume", "loopStart", "loopEnd" ->
                        bundle.putDouble(name, data.getDouble(name))
                }
            }
            bundle.putString("document", identity)
            ReaderSession.fromBundle(bundle)
        }.getOrNull()
    }

    fun remove(id: String) = preferences.edit().remove(id).apply()
}
