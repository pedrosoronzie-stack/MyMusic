package com.example.mymusic

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList

data class LyricLine(val timeMs: Long, val text: String)
data class Lyrics(val synced: String = "", val plain: String = "", val source: String = "", val offsetMs: Long = 0) {
    val lines by lazy { parseLrc(synced) }
    val isEmpty get() = lines.isEmpty() && plain.isBlank()
}

fun parseLrc(text: String): List<LyricLine> {
    val stamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    return text.lines().flatMap { line ->
        val words = line.replace(stamp, "").trim()
        stamp.findAll(line).map {
            val (m, s, f) = it.destructured
            LyricLine(m.toLong() * 60_000 + s.toLong() * 1000 + f.padEnd(3, '0').toLong(), words)
        }.toList()
    }.sortedBy { it.timeMs }
}

private fun toLrc(lines: List<LyricLine>) = lines.joinToString("\n") {
    "[%02d:%02d.%02d]%s".format(it.timeMs / 60_000, it.timeMs / 1000 % 60, it.timeMs % 1000 / 10, it.text)
}

private const val TAGS = "slowed|reverb|sped ?up|speed up|nightcore|lyrics?|amv|official|video|audio|visuali[sz]er|" +
        "remix|mashup|tiktok|viral|8d|bass ?boosted|edit|hd|4k|m/?v"
private val bracketed = Regex("""[\(\[\{【][^\)\]\}】]*\b($TAGS)\b[^\)\]\}】]*[\)\]\}】]""", RegexOption.IGNORE_CASE)
private val loose = Regex("""\b(slowed|reverb|sped ?up|nightcore|lyrics|official (music )?(video|audio))\b.*$""",
    RegexOption.IGNORE_CASE)
private val speedEdit = Regex("slowed|sped ?up|speed up|nightcore", RegexOption.IGNORE_CASE)
private val mashupMark = Regex("""\s+(?:x|×|vs\.?|/)\s+""", RegexOption.IGNORE_CASE)

fun cleanTitle(title: String) =
    title.replace(bracketed, "").replace(loose, "").substringBefore('|').trim(' ', '-', '+', '~', '_')

/** "Artist - Song (slowed)" becomes artist and song; otherwise the channel is the artist. */
private fun split(song: SongItem): Pair<String, String> {
    val title = cleanTitle(song.title)
    val channel = song.artist.removeSuffix(" - Topic").removeSuffix("VEVO").trim()
    return if (" - " in title) title.substringBefore(" - ").trim() to title.substringAfter(" - ").trim()
    else channel to title
}

object LyricsRepo {
    private val http = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build()

    private fun file(context: Context, url: String): File {
        val id = Uri.parse(url).getQueryParameter("v") ?: url.hashCode().toString()
        return File(File(context.filesDir, "lyrics").apply { mkdirs() }, "$id.json")
    }

    fun save(context: Context, url: String, l: Lyrics) = file(context, url).writeText(
        JSONObject().put("synced", l.synced).put("plain", l.plain).put("source", l.source)
            .put("offset", l.offsetMs).toString()
    )

    private fun cached(context: Context, url: String) = runCatching {
        val o = JSONObject(file(context, url).readText())
        Lyrics(o.getString("synced"), o.getString("plain"), o.getString("source"), o.getLong("offset"))
    }.getOrNull()

    private fun get(path: String, vararg query: Pair<String, String>): String? {
        val url = "https://lrclib.net/api/$path".toHttpUrl().newBuilder()
        query.forEach { url.addQueryParameter(it.first, it.second) }
        val request = Request.Builder().url(url.build()).header("User-Agent", "FreeFy (Android)").build()
        return http.newCall(request).execute().use { if (it.isSuccessful) it.body!!.string() else null }
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

    fun toLyrics(o: JSONObject) = Lyrics(o.text("syncedLyrics"), o.text("plainLyrics"), "LRCLIB")

    /** Manual search box. */
    suspend fun search(q: String): List<JSONObject> = withContext(Dispatchers.IO) {
        val a = JSONArray(get("search", "q" to q) ?: "[]")
        List(a.length()) { a.getJSONObject(it) }
    }

    private fun lrclib(artist: String, title: String, seconds: Long, edit: Boolean): Lyrics? {
        if (!edit) get("get", "track_name" to title, "artist_name" to artist, "duration" to "$seconds")
            ?.let { return toLyrics(JSONObject(it)) }
        fun results(vararg q: Pair<String, String>): List<JSONObject> {
            val a = JSONArray(get("search", *q) ?: "[]")
            return List(a.length()) { a.getJSONObject(it) }
        }
        var found = results("track_name" to title, "artist_name" to artist)
        // Without a matching artist, only trust a result of nearly the same length
        if (found.isEmpty()) found = results("q" to title)
            .filter { edit || kotlin.math.abs(it.optDouble("duration") - seconds) <= 3 }
        val fits = found.filter { seconds / it.optDouble("duration", 1.0) in 0.65..1.5 }
        val best = fits.firstOrNull { it.text("syncedLyrics").isNotEmpty() } ?: fits.firstOrNull() ?: return null
        val lyrics = toLyrics(best)
        // Slowed or sped-up edit: stretch the timestamps to this track's length
        if (!edit) return lyrics
        val ratio = seconds / best.getDouble("duration")
        return lyrics.copy(synced = toLrc(lyrics.lines.map { it.copy(timeMs = (it.timeMs * ratio).toLong()) }))
    }

    private fun captions(url: String): Lyrics? = runCatching {
        YouTubeMusicClient.init()
        val extractor = ServiceList.YouTube.getStreamExtractor(url)
        extractor.fetchPage()
        val tracks = extractor.getSubtitles(MediaFormat.VTT).filter { !it.isAutoGenerated }
        val track = tracks.firstOrNull { it.languageTag.startsWith("en") } ?: tracks.firstOrNull() ?: return@runCatching null
        val vtt = http.newCall(Request.Builder().url(track.content).build()).execute().use { it.body!!.string() }
        val time = Regex("""^(?:(\d+):)?(\d{2}):(\d{2})\.(\d{3}) -->""")
        val lines = vtt.split(Regex("\r?\n\r?\n")).mapNotNull { block ->
            val rows = block.lines()
            val at = rows.indexOfFirst { time.containsMatchIn(it) }
            if (at < 0) return@mapNotNull null
            val (h, m, s, ms) = time.find(rows[at])!!.destructured
            val words = rows.drop(at + 1).joinToString(" ").replace(Regex("<[^>]+>|♪"), "").trim()
            LyricLine((h.toLongOrNull() ?: 0) * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 + ms.toLong(), words)
        }.filter { it.text.isNotEmpty() }
        if (lines.isEmpty()) null else Lyrics(synced = toLrc(lines), source = "YouTube captions")
    }.getOrNull()

    suspend fun load(context: Context, song: SongItem, seconds: Long): Lyrics = withContext(Dispatchers.IO) {
        cached(context, song.url)?.let { return@withContext it }
        val (artist, title) = split(song)
        val parts = cleanTitle(song.title).split(mashupMark).filter { it.isNotBlank() }
        val mashup = parts.size > 1 || song.title.contains("mashup", true)
        val remix = mashup || song.title.contains("remix", true)
        fun online() = runCatching { lrclib(artist, title, seconds, speedEdit.containsMatchIn(song.title)) }
            .getOrNull()?.takeIf { !it.isEmpty }
        val result = when {
            !remix -> online() ?: captions(song.url)
            else -> captions(song.url) ?: if (mashup) {
                // Plain words of each half, one after the other
                val text = parts.mapNotNull { part ->
                    val first = runCatching { JSONArray(get("search", "q" to part.trim())).getJSONObject(0) }.getOrNull()
                    first?.text("plainLyrics")?.takeIf { it.isNotBlank() }?.let { "— ${part.trim()} —\n\n$it" }
                }.joinToString("\n\n\n")
                Lyrics(plain = text, source = "LRCLIB (mashup)").takeIf { text.isNotEmpty() }
            } else online()?.let { Lyrics(plain = it.plain, source = "LRCLIB (original song)") }
        }
        result?.also { save(context, song.url, it) } ?: Lyrics()
    }
}