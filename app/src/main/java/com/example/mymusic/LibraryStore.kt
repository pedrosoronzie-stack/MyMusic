package com.example.mymusic

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Saves the library so it survives closing the app. */
class LibraryStore(context: Context) {
    private val prefs = context.getSharedPreferences(libraryName(context), Context.MODE_PRIVATE)

    private fun toJson(s: SongItem) = JSONObject()
        .put("title", s.title).put("artist", s.artist).put("url", s.url)
        .put("thumb", s.thumbnailUrl ?: "").put("duration", s.durationSeconds)

    private fun toSong(o: JSONObject) = SongItem(
        o.getString("title"), o.getString("artist"), o.getString("url"),
        o.optString("thumb").ifEmpty { null }, o.optLong("duration")
    )

    private fun array(key: String): List<JSONObject> {
        val a = JSONArray(prefs.getString(key, "[]"))
        return List(a.length()) { a.getJSONObject(it) }
    }

    private fun put(key: String, items: List<Any>) =
        prefs.edit().putString(key, JSONArray(items).toString()).apply()

    fun songs(key: String) = array(key).map(::toSong)
    fun saveSongs(key: String, songs: List<SongItem>) = put(key, songs.map(::toJson))

    fun playCounts() = array("counts").associate {
        val song = toSong(it)
        song.url to (song to it.getInt("count"))
    }
    fun savePlayCounts(m: Map<String, Pair<SongItem, Int>>) =
        put("counts", m.values.map { toJson(it.first).put("count", it.second) })

    fun playlists(): List<UserPlaylist> {
        if (!prefs.contains("playlists")) return listOf(
            UserPlaylist("fav_mix", "Favorites Mix"),
            UserPlaylist("late_night", "Late Night Vibes")
        )
        return array("playlists").map { p ->
            val a = p.getJSONArray("songs")
            UserPlaylist(p.getString("id"), p.getString("name"),
                List(a.length()) { toSong(a.getJSONObject(it)) },
                p.optString("cover").ifEmpty { null })
        }
    }
    fun savePlaylists(l: List<UserPlaylist>) = put("playlists", l.map {
        JSONObject().put("id", it.id).put("name", it.name).put("cover", it.cover ?: "")
            .put("songs", JSONArray(it.songs.map(::toJson)))
    })

    /** Video ids YouTube had at the last sync, per playlist. */
    fun youtubeSeen(): Map<String, Set<String>> = array("youtubeSeen").associate {
        val ids = it.getJSONArray("ids")
        it.getString("id") to List(ids.length()) { i -> ids.getString(i) }.toSet()
    }
    fun saveYoutubeSeen(seen: Map<String, Set<String>>) = put("youtubeSeen",
        seen.map { JSONObject().put("id", it.key).put("ids", JSONArray(it.value.toList())) })

    fun savePosition(url: String, ms: Long) =
        prefs.edit().putString("lastUrl", url).putLong("lastPosition", ms).apply()
    fun lastUrl() = prefs.getString("lastUrl", null)
    fun lastPosition() = prefs.getLong("lastPosition", 0L)

    fun history(): List<Pair<SongItem, Long>> = array("history").map { toSong(it) to it.getLong("at") }
    fun addHistory(song: SongItem) = put("history",
        (array("history") + toJson(song).put("at", System.currentTimeMillis())).takeLast(1000))
    fun clearHistory() = prefs.edit().remove("history").apply()
    fun listened(day: Long) = prefs.getLong("sec_$day", 0L)
    fun addListened(day: Long, seconds: Long) =
        prefs.edit().putLong("sec_$day", listened(day) + seconds).apply()

    fun searches(): List<String> {
        val a = JSONArray(prefs.getString("searches", "[]"))
        return List(a.length()) { a.getString(it) }
    }
    fun saveSearches(l: List<String>) = put("searches", l)
}