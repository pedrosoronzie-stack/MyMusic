package com.example.mymusic

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException

class HomeGenre(val label: String, val query: String, val icon: String, val color: Long)

val homeGenres = listOf(
    HomeGenre("Pop", "pop", "🎤", 0xFFE91E63), HomeGenre("Phonk", "phonk", "🏎️", 0xFF6A1B9A),
    HomeGenre("OPM", "opm", "🇵🇭", 0xFF1565C0), HomeGenre("Indo", "lagu indonesia", "🌴", 0xFFC62828),
    HomeGenre("Funkot", "funkot", "🪩", 0xFF00838F), HomeGenre("Remix", "dj remix", "🎛️", 0xFF4527A0),
    HomeGenre("Hip-Hop", "hip hop", "🧢", 0xFFEF6C00), HomeGenre("R&B", "r&b", "💜", 0xFF7B1FA2),
    HomeGenre("K-Pop", "kpop", "💖", 0xFFAD1457), HomeGenre("J-Pop", "jpop", "🌸", 0xFFD81B60),
    HomeGenre("Anime", "anime songs", "⚔️", 0xFF3949AB), HomeGenre("Lo-Fi", "lofi", "🌙", 0xFF283593),
    HomeGenre("Slowed", "slowed reverb", "🌧️", 0xFF455A64), HomeGenre("Love", "love songs", "❤️", 0xFFB71C1C),
    HomeGenre("Sad", "sad songs", "🥀", 0xFF37474F), HomeGenre("EDM", "edm", "⚡", 0xFF0277BD),
    HomeGenre("House", "house music", "🏠", 0xFF00695C), HomeGenre("Rock", "rock", "🎸", 0xFF8E2424),
    HomeGenre("Metal", "metal", "🤘", 0xFF212121), HomeGenre("Indie", "indie", "🌿", 0xFF558B2F),
    HomeGenre("Acoustic", "acoustic", "🪕", 0xFF8D6E63), HomeGenre("Jazz", "jazz", "🎷", 0xFF6D4C41),
    HomeGenre("Classical", "classical music", "🎻", 0xFF5D4037), HomeGenre("Country", "country music", "🤠", 0xFFA1661F),
    HomeGenre("Reggae", "reggae", "🌞", 0xFF2E7D32), HomeGenre("Latin", "latin music", "💃", 0xFFD84315),
    HomeGenre("Gaming", "gaming music", "🎮", 0xFF303F9F), HomeGenre("Workout", "workout songs", "💪", 0xFFF4511E)
)

private val forYou = HomeGenre("For You", "", "✨", 0xFF1DB954)
private val green = Color(0xFF1ED760)

/** Several choices are saved as one string: "pop|phonk". */
fun pickedGenres(saved: String) = saved.split("|").filter { it.isNotEmpty() }

fun genreTitle(saved: String): String? {
    val names = homeGenres.filter { it.query in pickedGenres(saved) }.map { it.label }
    return when (names.size) {
        0 -> null
        1, 2 -> names.joinToString(" & ")
        else -> "${names.size}-Genre Mix"
    }
}

private val covers = mutableStateMapOf<String, String>()

// Cover art from a song in the genre
@Composable
private fun LoadCover(genre: HomeGenre) = LaunchedEffect(genre.query) {
    if (genre.query.isEmpty() || genre.query in covers) return@LaunchedEffect
    try {
        YouTubeMusicClient.search("${genre.query} song").firstOrNull()?.thumbnailUrl
            ?.let { covers[genre.query] = it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}

/** Compact pill for the Home row: small cover and name, a check when picked. */
@Composable
private fun GenreChip(genre: HomeGenre, selected: Boolean, onClick: () -> Unit) {
    LoadCover(genre)
    Row(
        Modifier.height(60.dp).clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF242424))
            .border(2.dp, if (selected) green else Color.Transparent, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick).padding(start = 8.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
            .background(Color(genre.color)), Alignment.Center) {
            // The cover stays visible when picked; only the border changes
            Text(genre.icon, fontSize = 20.sp)
            AsyncImage(model = covers[genre.query], contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
        Text(genre.label, Modifier.padding(start = 10.dp), color = Color.White, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GenreCard(genre: HomeGenre, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    LoadCover(genre) // the colored card shows until it loads
    val shape = RoundedCornerShape(16.dp)
    val color = Color(genre.color)
    Box(
        modifier.height(116.dp).clip(shape).background(color)
            .border(if (selected) 3.dp else 0.dp, if (selected) green else Color.Transparent, shape)
            .clickable(onClick = onClick)
    ) {
        AsyncImage(model = covers[genre.query], contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(
            Brush.verticalGradient(listOf(color.copy(alpha = 0.25f), color.copy(alpha = 0.95f)))))
        Text(genre.icon, Modifier.padding(8.dp), fontSize = 24.sp)
        if (selected) Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(22.dp).background(green, CircleShape),
            Alignment.Center
        ) { Text("✓", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        Text(genre.label, Modifier.align(Alignment.BottomStart).padding(10.dp), color = Color.White,
            fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenrePicker(selected: String, onSelect: (String) -> Unit) {
    var showAll by remember { mutableStateOf(false) }
    val picked = pickedGenres(selected)
    fun toggle(list: List<String>, query: String) = if (query in list) list - query else list + query

    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pick your vibe", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp)
                Text("Mix as many as you like", color = Color.Gray, fontSize = 12.sp)
            }
            TextButton(onClick = { showAll = true }) { Text("See all", color = green) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 10.dp)) {
            item {
                GenreChip(forYou, picked.isEmpty()) { onSelect("") }
            }
            // Your picks sit at the front
            items(homeGenres.sortedByDescending { it.query in picked }) { g ->
                GenreChip(g, g.query in picked) {
                    onSelect(toggle(picked, g.query).joinToString("|"))
                }
            }
        }
    }

    if (showAll) ModalBottomSheet(
        onDismissRequest = { showAll = false },
        containerColor = Color(0xFF181818),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        var draft by remember { mutableStateOf(picked) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("What's your mood?", Modifier.weight(1f), color = Color.White, fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold)
            TextButton(onClick = { draft = emptyList() }) { Text("Clear", color = Color.LightGray) }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(homeGenres) { g ->
                GenreCard(g, g.query in draft, Modifier.fillMaxWidth()) { draft = toggle(draft, g.query) }
            }
        }
        Button(
            onClick = { onSelect(draft.joinToString("|")); showAll = false },
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp),
            colors = ButtonDefaults.buttonColors(green, Color.Black)
        ) {
            Text(if (draft.isEmpty()) "Surprise me ✨" else "Play my mix (${draft.size})", fontWeight = FontWeight.Bold)
        }
    }
}