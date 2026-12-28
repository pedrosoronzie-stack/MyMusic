package com.example.mymusic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.util.Calendar
import kotlinx.coroutines.*

private class Genre(val title: String, val query: String, val color: Long, vararg val words: String)

private val year = Calendar.getInstance().get(Calendar.YEAR)

// Listed in the order shown to someone with no history
private val genres = listOf(
    Genre("Music", "new music", 0xFFD12A0A),
    Genre("Phonk", "phonk", 0xFF0D7356, "phonk"),
    Genre("Remix", "remix", 0xFF7D00E0, "remix", "dj "),
    Genre("Love Songs", "love songs", 0xFFD0008A, "love", "cinta", "sayang"),
    Genre("Lo-Fi Chill", "lofi chill", 0xFF233268, "lofi", "lo-fi", "chill"),
    Genre("Hip-Hop", "hip hop", 0xFF8E62AB, "hip hop", "rap"),
    Genre("Indo Hits", "lagu indonesia", 0xFFB5651D, "lagu", "dangdut", "koplo", "indonesia"),
    Genre("Funkot", "funkot", 0xFF1F6FB2, "funkot"),
    Genre("Slowed + Reverb", "slowed reverb", 0xFF4B5563, "slowed", "reverb"),
    Genre("OPM", "opm songs", 0xFF9A3412, "opm", "tagalog"),
    Genre("K-Pop", "kpop", 0xFFBE185D, "kpop", "k-pop"),
    Genre("EDM", "edm", 0xFF0E7490, "edm", "house", "techno"),
    Genre("Rock", "rock songs", 0xFF7F1D1D, "rock", "metal")
)

// Kept while the app is open, so covers don't reload every visit
private val found = mutableStateMapOf<String, List<SongItem>>()

@Composable
fun BrowseScreen(
    plays: Map<String, Pair<SongItem, Int>>,
    onSearch: (String) -> Unit,
    onPlay: (SongItem, List<SongItem>) -> Unit,
    onOpenTop: () -> Unit
) {
    fun matches(g: Genre, s: SongItem) = g.words.any { "${s.title} ${s.artist} ".contains(it, ignoreCase = true) }
    fun score(g: Genre) = plays.values.filter { matches(g, it.first) }.sumOf { it.second }

    // Your most played genres come first
    val ranked = remember(plays) { genres.drop(1).sortedByDescending { score(it) } }
    val cards = listOf(genres.first()) + ranked.take(5)
    val discover = ranked.take(6)
    val top = plays.values.sortedByDescending { it.second }.map { it.first }

    LaunchedEffect(ranked) {
        (cards + discover).distinct().filter { it.query !in found }.forEach { g ->
            launch {
                try {
                    val songs = YouTubeMusicClient.search("${g.query} $year")
                        .filter { it.durationSeconds in 60L..420L }
                    if (songs.isNotEmpty()) found[g.query] = songs
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp + LocalBarHeight.current)) {
        item { Heading("Browse all") }
        items(cards.chunked(2)) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { g ->
                    Tile(g.title, Color(g.color), found[g.query]?.firstOrNull()?.thumbnailUrl, Modifier.weight(1f)) {
                        onSearch(g.query)
                    }
                }
            }
        }
        item { Heading("Discover something new") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(discover) { g ->
                    val songs = found[g.query].orEmpty()
                    val song = songs.firstOrNull { it.url !in plays }
                    Box(Modifier.size(130.dp, 195.dp).clip(RoundedCornerShape(10.dp)).background(Color(g.color))
                        .clickable { if (song != null) onPlay(song, songs) else onSearch(g.query) }) {
                        AsyncImage(model = song?.thumbnailUrl, contentDescription = song?.title,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
                        Text("#${g.title.lowercase()}", Modifier.align(Alignment.BottomStart).padding(10.dp),
                            color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (top.isNotEmpty()) {
            item { Heading("Your $year so far") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("Your Top Songs", Color(0xFF1E3A5F), top.first().thumbnailUrl, Modifier.weight(1f), onOpenTop)
                    val artist = top.groupBy { it.artist }.entries.maxBy { e -> e.value.sumOf { plays[it.url]?.second ?: 0 } }
                    Tile("Top artist: ${artist.key}", Color(0xFF3F2A56), artist.value.first().thumbnailUrl,
                        Modifier.weight(1f)) { onSearch(artist.key) }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp))

/** Colored card with a tilted cover peeking out of the corner. */
@Composable
private fun Tile(title: String, color: Color, art: String?, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(90.dp).clip(RoundedCornerShape(8.dp)).background(color).clickable(onClick = onClick)) {
        AsyncImage(
            model = art, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.align(Alignment.BottomEnd).offset(12.dp, 8.dp).rotate(25f)
                .size(64.dp).clip(RoundedCornerShape(4.dp))
        )
        Text(title, Modifier.padding(12.dp).fillMaxWidth(0.7f), color = Color.White,
            fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2)
    }
}