package com.example.mymusic

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList

data class LyricLine(val timeMs: Long, val text: String)

/** One set of lyrics. A mashup can have several, shown as tabs named by [label]. */
data class Lyrics(
    val synced: String = "", val plain: String = "", val source: String = "",
    val offsetMs: Long = 0, val label: String = ""
) {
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
    "[%02d:%02d.%02d]%s".format(java.util.Locale.US, it.timeMs / 60_000, it.timeMs / 1000 % 60, it.timeMs % 1000 / 10, it.text)
}

// ---------- Title cleaning ----------

private const val TAGS = "slowed|reverb|sped ?up|speed ?up|nightcore|lyrics?|amv|official|video|audio|visuali[sz]er|" +
        "remix|mashup|medley|tik ?tok|viral|8d|bass ?boost(?:ed)?|phonk|hardstyle|funkot|edit|hd|4k|m/?v"
private val bracketed = Regex("""[\(\[\{【][^\(\)\[\]\{\}【】]*\b($TAGS)\b[^\(\)\[\]\{\}【】]*[\)\]\}】]""", RegexOption.IGNORE_CASE)
private val featured = Regex("""[\(\[]\s*(feat|ft)\.?\s[^\)\]]*[\)\]]|\s(feat|ft)\.\s.*$""", RegexOption.IGNORE_CASE)
private val loose = Regex(
    """\b(slowed|reverb|sped ?up|speed up|nightcore|bass ?boosted|lyric video|lyrics|official (music )?(video|audio)|8d audio|tik ?tok (version|remix))\b.*$""",
    RegexOption.IGNORE_CASE
)
// These words can belong to a real title, so they're only removed from the very end
private val trailing = Regex("""[\s\-_+]+(phonk|hardstyle|remix|funkot|mashup|medley)(\s+(remix|version|edit))?\s*$""",
    RegexOption.IGNORE_CASE)
private val slowedMark = Regex("slowed", RegexOption.IGNORE_CASE)
private val fastMark = Regex("sped ?up|speed ?up|nightcore", RegexOption.IGNORE_CASE)
private val mashupWord = Regex("""\b(mashup|medley)\b""", RegexOption.IGNORE_CASE)
private val mashupSplit = Regex("""\s+(?:x|×|vs\.?|/|\+)\s+""", RegexOption.IGNORE_CASE)

fun cleanTitle(title: String): String {
    val cleaned = title.replace(bracketed, " ").replace(featured, "").substringBefore('|').substringBefore("||")
        .replace(loose, "").replace(trailing, "")
        .replace(Regex("""\s{2,}"""), " ").trim(' ', '-', '+', '~', '_', '|')
    return cleaned.ifEmpty { title.trim() }
}

private data class Names(val artist: String, val title: String)

/** "Artist - Song (slowed)" becomes artist and song; otherwise the channel is the artist. */
private fun names(song: SongItem): Names {
    val title = cleanTitle(song.title)
    val channel = song.artist.removeSuffix(" - Topic").removeSuffix("VEVO").trim()
    return if (" - " in title) Names(title.substringBefore(" - ").trim(), title.substringAfter(" - ").trim())
    else Names(channel, title)
}

/** The songs inside a mashup. Only the song part is split, so "Artist x Artist - Song" isn't one. */
private fun mashupParts(song: SongItem): List<String> {
    val parts = names(song).title.split(mashupSplit)
        .map { it.replace(mashupWord, "").trim(' ', '-') }.filter { it.length > 1 }
    return if (parts.size > 1) parts.take(3) else emptyList()
}

fun videoId(url: String): String = Uri.parse(url).getQueryParameter("v") ?: url.hashCode().toString()

// ---------- Storage ----------

/** Lyrics keyed by videoId. Add a Firebase or Rust server store by implementing this. */
interface LyricsStore {
    suspend fun read(videoId: String): List<Lyrics>?
    suspend fun write(videoId: String, tracks: List<Lyrics>)
}

private class DiskStore(context: Context) : LyricsStore {
    private val folder = File(context.filesDir, "lyrics").apply { mkdirs() }
    private fun file(id: String) = File(folder, "$id.json")

    private fun JSONObject.toTrack() = Lyrics(
        optString("synced"), optString("plain"), optString("source"), optLong("offset"), optString("label")
    )

    override suspend fun read(videoId: String): List<Lyrics>? = runCatching {
        val o = JSONObject(file(videoId).readText())
        val a = o.optJSONArray("tracks") ?: return@runCatching listOf(o.toTrack()) // older app versions
        List(a.length()) { a.getJSONObject(it).toTrack() }.filter {
            // Old automatic LRCLIB results may belong to another artist
            o.optInt("match") >= 2 || !it.source.startsWith("LRCLIB") || it.offsetMs != 0L
        }.ifEmpty { null }
    }.getOrNull()

    /** False for old plain-only results, which the new search may improve. */
    fun isCurrent(videoId: String) = runCatching {
        val o = JSONObject(file(videoId).readText())
        o.has("tracks") || o.optString("synced").isNotBlank() || o.optString("source") == "Your file"
    }.getOrDefault(false)

    override suspend fun write(videoId: String, tracks: List<Lyrics>) {
        val a = JSONArray()
        tracks.forEach {
            a.put(JSONObject().put("synced", it.synced).put("plain", it.plain).put("source", it.source)
                .put("offset", it.offsetMs).put("label", it.label))
        }
        file(videoId).writeText(JSONObject().put("tracks", a).put("match", 2).toString())
    }
}

object LyricsRepo {
    private val http = Http.client.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()

    /** Checked after the phone's copy and before searching online. Not set up yet. */
    var community: LyricsStore? = null

    suspend fun save(context: Context, url: String, tracks: List<Lyrics>) = withContext(Dispatchers.IO) {
        DiskStore(context).write(videoId(url), tracks)
    }

    private fun get(path: String, vararg query: Pair<String, String>): String? {
        val url = "https://lrclib.net/api/$path".toHttpUrl().newBuilder()
        query.forEach { url.addQueryParameter(it.first, it.second) }
        val request = Request.Builder().url(url.build()).header("User-Agent", "FreeFy (Android)").build()
        return http.newCall(request).execute().use { if (it.isSuccessful) it.body!!.string() else null }
    }

    private fun results(query: String): List<JSONObject> = runCatching {
        val a = JSONArray(get("search", "q" to query) ?: "[]")
        List(a.length()) { a.getJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

    fun toLyrics(o: JSONObject) = Lyrics(o.text("syncedLyrics"), o.text("plainLyrics"), "LRCLIB")

    /** Manual search box. */
    suspend fun search(q: String): List<JSONObject> = withContext(Dispatchers.IO) { results(q) }

    // Title AND artist must both match
    private fun sameSong(found: JSONObject, names: Names, channel: String): Boolean {
        val title = cleanTitle(found.text("trackName"))
        val artist = found.text("artistName")
        return LyricsMatch.matches(names.title, names.artist, title, artist) ||
                LyricsMatch.matches(names.title, channel, title, artist)
    }

    private fun exact(names: Names, channel: String, seconds: Long): Lyrics? = runCatching {
        get("get", "track_name" to names.title, "artist_name" to names.artist, "duration" to "$seconds")
            ?.let { JSONObject(it) }?.takeIf { sameSong(it, names, channel) }?.let(::toLyrics)
    }.getOrNull()

    private fun matches(names: Names, channel: String): List<JSONObject> {
        fun find(q: String) = results(q).filter { sameSong(it, names, channel) }
        // The second search is wider, but its results must still match the artist
        return find("${names.title} ${names.artist}").ifEmpty { find(names.title) }
    }

    /** Synced lyrics for one song, or null. Only slowed and sped-up edits have their times stretched. */
    private fun synced(found: List<JSONObject>, title: String, seconds: Long): Lyrics? {
        val timed = found.filter { it.text("syncedLyrics").isNotBlank() && it.optDouble("duration", 0.0) > 0 }
        fun gap(o: JSONObject) = abs(o.optDouble("duration") - seconds)
        val slowed = slowedMark.containsMatchIn(title)
        val fast = fastMark.containsMatchIn(title)
        if (slowed || fast) {
            // Someone may have timed this exact edit already
            timed.filter { gap(it) <= 3 && (slowedMark.containsMatchIn(it.text("trackName")) || fastMark.containsMatchIn(it.text("trackName"))) }
                .minByOrNull { gap(it) }?.let { return toLyrics(it) }
            val range = if (slowed) 1.0..2.0 else 0.5..1.0
            val originals = timed.filter {
                !slowedMark.containsMatchIn(it.text("trackName")) && !fastMark.containsMatchIn(it.text("trackName")) &&
                        seconds / it.optDouble("duration") in range
            }.sortedBy { it.optDouble("duration") }
            // The middle length is the least likely to be an extended or cut version
            val best = originals.getOrNull(originals.size / 2) ?: return null
            val ratio = seconds / best.optDouble("duration")
            val lyrics = toLyrics(best)
            return lyrics.copy(
                synced = toLrc(lyrics.lines.map { it.copy(timeMs = (it.timeMs * ratio).toLong()) }),
                source = "LRCLIB, stretched ×%.2f".format(ratio)
            )
        }
        // Same speed: never stretch. Small intros or outros are fixed with the offset buttons
        return timed.filter { gap(it) <= 45 }.minByOrNull { gap(it) }?.let(::toLyrics)
    }

    // The title's writing system is the best guess at the song's own language
    private fun likelyLanguage(title: String) = when {
        title.any { it in '\u3040'..'\u30ff' } -> "ja"
        title.any { it in '\uac00'..'\ud7a3' } -> "ko"
        title.any { it in '\u4e00'..'\u9fff' } -> "zh"
        title.any { it in '\u0e00'..'\u0e7f' } -> "th"
        else -> "en"
    }

    // Uploaded captions only: auto-generated ones are unreliable on music
    private fun captions(song: SongItem): Lyrics? = runCatching {
        YouTubeMusicClient.init()
        val extractor = ServiceList.YouTube.getStreamExtractor(song.url)
        extractor.fetchPage()
        val tracks = extractor.getSubtitles(MediaFormat.VTT).filter { !it.isAutoGenerated }
        val wanted = likelyLanguage(song.title)
        val track = tracks.firstOrNull { it.languageTag.startsWith(wanted) } ?: tracks.firstOrNull()
        ?: return@runCatching null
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

    private fun single(song: SongItem, seconds: Long): Lyrics? {
        val names = names(song)
        val channel = song.artist
        val edit = slowedMark.containsMatchIn(song.title) || fastMark.containsMatchIn(song.title)
        // 1. Exact match
        val exactMatch = if (edit) null else exact(names, channel, seconds)
        if (exactMatch != null && exactMatch.synced.isNotBlank()) return exactMatch
        // 2 and 3. Cleaned-title search, stretched for speed edits
        val found = matches(names, channel)
        synced(found, song.title, seconds)?.let { return it }
        // 4. Last resorts
        captions(song)?.let { return it }
        val plain = exactMatch?.plain?.takeIf { it.isNotBlank() }
            ?: found.firstNotNullOfOrNull { o -> o.text("plainLyrics").takeIf { it.isNotBlank() } }
        return plain?.let { Lyrics(plain = it, source = "LRCLIB (not synced)") }
    }

    private fun mashup(song: SongItem, parts: List<String>): List<Lyrics> {
        // Captions are timed to this exact video, so they come first
        val own = captions(song)?.copy(label = "Mashup")
        // Each song's timestamps don't fit a mashup, so these are plain text
        val songs = parts.mapNotNull { part ->
            fun key(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
            val video = key(song.title + song.artist)
            val found = results(part).firstOrNull {
                val artist = key(it.text("artistName"))
                it.text("plainLyrics").isNotBlank() && key(cleanTitle(it.text("trackName"))) == key(part) &&
                        artist.isNotEmpty() && artist in video
            } ?: return@mapNotNull null
            Lyrics(plain = found.text("plainLyrics"), source = "LRCLIB (original song)",
                label = found.text("trackName").ifBlank { part })
        }
        return listOfNotNull(own) + songs
    }

    suspend fun load(context: Context, song: SongItem, seconds: Long): List<Lyrics> = withContext(Dispatchers.IO) {
        val disk = DiskStore(context)
        val id = videoId(song.url)
        val saved = disk.read(id)
        if (saved != null && disk.isCurrent(id)) return@withContext saved
        community?.let { store -> runCatching { store.read(id) }.getOrNull() }?.let {
            disk.write(id, it)
            return@withContext it
        }
        val parts = mashupParts(song)
        var tracks = if (parts.isNotEmpty() || mashupWord.containsMatchIn(song.title)) mashup(song, parts) else emptyList()
        if (tracks.isEmpty()) tracks = listOfNotNull(single(song, seconds))
        // Offline or nothing found: keep what we had, and don't save an empty result
        if (tracks.isEmpty()) return@withContext saved.orEmpty()
        disk.write(id, tracks)
        tracks
    }
}