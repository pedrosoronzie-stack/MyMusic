package com.example.mymusic

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val http = Http.client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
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

/** Unheard songs from the artists played recently. */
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
    val heard = recent.map { it.url }.toSet()
    val results = queries.map { q ->
        async { safeSearch(q).filter { it.isSingle() && it.url !in heard }.take(4) }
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

// Runs the searches together, then takes one from each in turn
private suspend fun mix(queries: List<String>): List<SongItem> = coroutineScope {
    val results = queries.map { q -> async { safeSearch(q).filter { it.isSingle() } } }.awaitAll()
    (0 until 10).flatMap { i -> results.mapNotNull { it.getOrNull(i) } }.distinctBy { it.url }
}

/** Only songs from the picked genres. Up to 6 per load; refresh rotates them. */
suspend fun genreMix(saved: String, query: (String) -> String): List<SongItem> =
    mix(pickedGenres(saved).shuffled().take(6).map(query))

// Words in your song titles and artists, and what to search for them
private val tasteWords = listOf(
    "phonk" to "phonk", "funkot" to "funkot", "remix" to "dj remix", "dj " to "dj remix",
    "slowed" to "slowed reverb", "reverb" to "slowed reverb", "lofi" to "lofi", "kpop" to "kpop"
)

/** Your two most played styles and three top artists, strongest first. */
fun tasteQueries(recent: List<SongItem>, plays: Map<String, Pair<SongItem, Int>>): List<String> {
    val heard = plays.values.map { it.first to it.second } +
            recent.take(10).mapIndexed { i, song -> song to 10 - i }
    val styles = mutableMapOf<String, Int>()
    val artists = mutableMapOf<String, Int>()
    heard.forEach { (song, weight) ->
        val text = "${song.title} ${song.artist} "
        tasteWords.filter { text.contains(it.first, ignoreCase = true) }.map { it.second }.distinct()
            .forEach { styles.merge(it, weight, Int::plus) }
        artists.merge(song.artist, weight, Int::plus)
    }
    fun top(m: Map<String, Int>, n: Int) = m.entries.sortedByDescending { it.value }.take(n).map { it.key }
    val indo = heard.any { (s, _) -> listOf("indo", "lagu", "funkot").any { s.title.contains(it, true) } }
    return top(styles, 2).map { if (indo && it == "dj remix") "dj remix indonesia" else it } + top(artists, 3)
}

suspend fun tasteMix(queries: List<String>): List<SongItem> = mix(queries)

// Most popular kinds of search first, deeper cuts later
private val trendingSearches = listOf<(String) -> String>(
    { "$it trending $year" }, { "$it hits" }, { "popular $it" }, { "top $it" },
    { "viral $it" }, { "new $it $year" }, { "best $it" }, { "$it ${year - 1}" },
    { "$it ${year - 2}" }, { "$it official video" }, { "$it lyrics" },
    { "classic $it" }, { "underrated $it" }
)

// Apple's genre numbers, with the country whose chart is used for each
private val genreCharts = mapOf(
    "anime songs" to ("jp" to 29), "jpop" to ("jp" to 27), "kpop" to ("kr" to 51),
    "pop" to ("us" to 14), "hip hop" to ("us" to 18), "r&b" to ("us" to 15), "rock" to ("us" to 21),
    "country music" to ("us" to 6), "jazz" to ("us" to 11), "classical music" to ("us" to 5),
    "edm" to ("us" to 17), "metal" to ("us" to 1153), "reggae" to ("us" to 24),
    "latin music" to ("us" to 12), "indie" to ("us" to 20)
)

// iTunes top songs for one genre as (title, artist), best seller first
private suspend fun genreChart(country: String, genre: Int): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    try {
        val url = "https://itunes.apple.com/$country/rss/topsongs/limit=100/genre=$genre/json"
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val songs = JSONObject(r.body!!.string()).getJSONObject("feed").getJSONArray("entry")
            (0 until songs.length()).map {
                val song = songs.getJSONObject(it)
                song.getJSONObject("im:name").getString("label") to
                        song.getJSONObject("im:artist").getString("label")
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

/** Which chart orders the genre lists. Chosen in Settings. */
object ChartSettings {
    var source = "itunes" // "itunes", "lastfm" or "views"
        private set
    var lastFmKey = ""
        private set

    fun restore(context: android.content.Context) {
        val prefs = settingsPrefs(context)
        source = prefs.getString("chartSource", "itunes") ?: "itunes"
        lastFmKey = prefs.getString("lastFmKey", "").orEmpty()
    }

    fun save(context: android.content.Context, newSource: String, newKey: String) {
        settingsPrefs(context).edit().putString("chartSource", newSource).putString("lastFmKey", newKey.trim()).apply()
        restore(context)
        trendingCache.clear()
    }

    val label get() = when (source) {
        "lastfm" -> "Last.fm"
        "views" -> "YouTube views"
        else -> "iTunes sales"
    }
}

private suspend fun lastFmChart(genre: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    try {
        val tag = if (genre == "lagu indonesia") "indonesian" else genre.removeSuffix(" songs").removeSuffix(" music")
        val url = "https://ws.audioscrobbler.com/2.0/?method=tag.gettoptracks&format=json&limit=100" +
                "&tag=" + android.net.Uri.encode(tag) + "&api_key=" + android.net.Uri.encode(ChartSettings.lastFmKey)
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val songs = JSONObject(r.body!!.string()).getJSONObject("tracks").getJSONArray("track")
            (0 until songs.length()).map {
                val song = songs.getJSONObject(it)
                song.getString("name") to song.getJSONObject("artist").getString("name")
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

// The chosen chart for one genre, or nothing to sort by views
private suspend fun chartFor(genre: String): List<Pair<String, String>> {
    val apple = genreCharts[genre]
    val hasKey = ChartSettings.lastFmKey.isNotEmpty()
    return when {
        ChartSettings.source == "views" || genre == "songs" -> emptyList()
        ChartSettings.source == "itunes" && apple != null -> genreChart(apple.first, apple.second)
        hasKey -> lastFmChart(genre)
        else -> emptyList()
    }
}

@Composable
fun ChartDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var source by remember { mutableStateOf(ChartSettings.source) }
    var key by remember { mutableStateOf(ChartSettings.lastFmKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Top chart source") },
        text = {
            Column {
                listOf(
                    "itunes" to "iTunes sales (Last.fm for other genres, if a key is added)",
                    "lastfm" to "Last.fm tags (needs a key)",
                    "views" to "YouTube views"
                ).forEach { (value, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(source == value, { source = value })
                        TextButton(onClick = { source = value }) { Text(name) }
                    }
                }
                OutlinedTextField(key, { key = it }, label = { Text("Last.fm API key") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { ChartSettings.save(context, source, key); onDismiss() },
                enabled = source != "lastfm" || key.isNotBlank()
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** A list of songs for some genres: chart songs in rank order first, then more from search. */
class TrendingSongs(genres: List<String>) {
    var songs by mutableStateOf(emptyList<SongItem>())
        private set
    var finished by mutableStateOf(false)
        private set

    private val pages = ArrayDeque(trendingSearches.flatMap { search ->
        genres.map { YouTubeMusicClient.SongPages(search(it)) }
    })
    private val seen = mutableSetOf<String>()
    private val genreList = genres
    private var chart: ArrayDeque<Pair<String, String>>? = null

    // With several genres, all the number ones come first, then all the number twos
    private suspend fun loadChart(): ArrayDeque<Pair<String, String>> = coroutineScope {
        val lists = genreList.map { async { chartFor(it) } }.awaitAll()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        ArrayDeque((0 until longest).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinct())
    }

    // Finds the next ten chart songs on YouTube, keeping their order
    private suspend fun loadRanked(ranked: ArrayDeque<Pair<String, String>>) {
        val batch = ranked.take(10)
        val found = coroutineScope {
            batch.map { (title, artist) ->
                async {
                    safeSearch("$artist $title").firstOrNull { it.isSingle() }?.let {
                        // Use the chart's clean names only when the result is clearly that song
                        if (it.title.contains(title, ignoreCase = true)) it.copy(title = title, artist = artist) else it
                    }
                }
            }.awaitAll()
        }
        repeat(batch.size) { ranked.removeFirst() }
        songs = songs + found.filterNotNull().filter { seen.add(it.url) }
        finished = ranked.isEmpty() && pages.isEmpty()
    }

    suspend fun loadMore() {
        val ranked = chart ?: loadChart().also { chart = it }
        if (ranked.isNotEmpty()) return loadRanked(ranked)
        val batch = pages.take(4)
        val found = coroutineScope {
            batch.map { page ->
                async {
                    try {
                        page.more()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null // this search is dropped
                    }
                }
            }.awaitAll()
        }
        batch.indices.forEach { i ->
            val page = pages.removeFirst()
            if (found[i] != null && !page.finished) pages.addLast(page)
        }
        val lists = found.filterNotNull()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        songs = songs + (0 until longest).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .filter { seen.add(it.url) }
            // No chart position for these, so the most viewed go first
            .sortedByDescending { it.views }
        finished = pages.isEmpty()
    }
}

/** The first batch, for the Top section on Home. */
suspend fun topOfGenres(genres: List<String>): List<SongItem> =
    TrendingSongs(genres).also { it.loadMore() }.songs

// Kept while the app is open, so coming back doesn't search again
private val trendingCache = mutableMapOf<List<String>, TrendingSongs>()

/** Popular songs for the picked genres. More load as you scroll down. */
@Composable
fun TopSongsScreen(
    title: String,
    genres: List<String>,
    onBack: () -> Unit,
    row: @Composable (SongItem, List<SongItem>) -> Unit
) {
    // A list that came back empty (no connection) is tried again
    val list = remember(genres) {
        trendingCache[genres]?.takeUnless { it.finished && it.songs.isEmpty() }
            ?: TrendingSongs(genres).also { trendingCache[genres] = it }
    }
    val scroll = rememberLazyListState()
    BackHandler(onBack = onBack)

    LaunchedEffect(list) {
        while (!list.finished) {
            snapshotFlow {
                list.songs.size < 50 ||
                        (scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.songs.size - 15
            }.first { it }
            list.loadMore()
        }
    }

    SelectableList(list.songs)
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Column(Modifier.padding(start = 4.dp)) {
                Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("${list.songs.size} songs", color = Color.Gray, fontSize = 12.sp)
            }
        }
        if (list.finished && list.songs.isEmpty()) Text("No results", Modifier.padding(16.dp), color = Color.Gray)
        LazyColumn(Modifier.weight(1f), state = scroll, contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + LocalBarHeight.current)) {
            items(list.songs, key = { it.url }) { row(it, list.songs) }
            if (!list.finished) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        }
    }
}