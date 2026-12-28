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

/** A growing list of songs for some genres. Each [loadMore] reads a few more result pages. */
class TrendingSongs(genres: List<String>) {
    var songs by mutableStateOf(emptyList<SongItem>())
        private set
    var finished by mutableStateOf(false)
        private set

    private val pages = ArrayDeque(trendingSearches.flatMap { search ->
        genres.map { YouTubeMusicClient.SongPages(search(it)) }
    })
    private val seen = mutableSetOf<String>()

    suspend fun loadMore() {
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
        LazyColumn(Modifier.weight(1f), state = scroll, contentPadding = PaddingValues(vertical = 8.dp)) {
            items(list.songs, key = { it.url }) { row(it, list.songs) }
            if (!list.finished) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        }
    }
}