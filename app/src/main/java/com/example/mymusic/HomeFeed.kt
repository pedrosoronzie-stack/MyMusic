package com.example.mymusic

import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
private val year = Calendar.getInstance().get(Calendar.YEAR)

// One song, not an hour-long mix
private fun SongItem.isSingle() = durationSeconds in 60L..420L

private suspend fun safeSearch(query: String): List<SongItem> = try {
    YouTubeMusicClient.search(query)
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    emptyList()
}

/** Uploads from the last year, based on the artists played recently. */
suspend fun newMusicForYou(
    recent: List<SongItem>,
    plays: Map<String, Pair<SongItem, Int>>
): List<SongItem> = coroutineScope {
    // Favourite artists = total plays, plus a bonus for recent listening
    val score = mutableMapOf<String, Int>()
    plays.values.forEach { (song, count) -> score.merge(song.artist, count, Int::plus) }
    recent.take(10).forEachIndexed { i, song -> score.merge(song.artist, 10 - i, Int::plus) }
    val queries = score.entries.sortedByDescending { it.value }.map { it.key }.take(4)
        .map { "$it new song $year" }.toMutableList()
    if (recent.any { it.title.contains("phonk", ignoreCase = true) }) queries += "new phonk song $year"
    queries += "lagu indonesia terbaru $year"
    val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(365)
    val heard = recent.map { it.url }.toSet()
    val results = queries.map { q ->
        async { safeSearch(q).filter { it.isSingle() && it.uploadedAt > cutoff && it.url !in heard }.take(4) }
    }.awaitAll()
    // Take turns, so one artist doesn't fill the row
    (0 until 4).flatMap { i -> results.mapNotNull { it.getOrNull(i) } }.distinctBy { it.url }
}

// Apple Music's public most-played chart, updated daily
private suspend fun appleChart(country: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    try {
        val url = "https://rss.marketingtools.apple.com/api/v2/$country/music/most-played/10/songs.json"
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val songs = JSONObject(r.body!!.string()).getJSONObject("feed").getJSONArray("results")
            (0 until songs.length()).map {
                val song = songs.getJSONObject(it)
                song.getString("name") to song.getString("artistName")
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

/** Today's top songs in the Philippines and Indonesia, matched to YouTube. */
suspend fun currentCharts(): List<SongItem> = coroutineScope {
    val ph = async { appleChart("ph") }
    val id = async { appleChart("id") }
    val first = ph.await()
    val second = id.await()
    (0 until 6).flatMap { listOfNotNull(first.getOrNull(it), second.getOrNull(it)) }.distinct()
        .map { (title, artist) ->
            async {
                safeSearch("$artist $title").firstOrNull { it.isSingle() }
                    ?.copy(title = title, artist = artist)
            }
        }.awaitAll().filterNotNull()
}