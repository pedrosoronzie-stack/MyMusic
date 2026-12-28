package com.example.mymusic

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException

class HomeGenre(val label: String, val query: String)

val homeGenres = listOf(
    HomeGenre("Pop", "pop"), HomeGenre("Phonk", "phonk"),
    HomeGenre("OPM", "opm"), HomeGenre("Indo", "lagu indonesia"),
    HomeGenre("Funkot", "funkot"), HomeGenre("Remix", "dj remix"),
    HomeGenre("Hip-Hop", "hip hop"), HomeGenre("R&B", "r&b"),
    HomeGenre("K-Pop", "kpop"), HomeGenre("J-Pop", "jpop"),
    HomeGenre("Anime", "anime songs"), HomeGenre("Lo-Fi", "lofi"),
    HomeGenre("Slowed", "slowed reverb"), HomeGenre("Love", "love songs"),
    HomeGenre("Sad", "sad songs"), HomeGenre("EDM", "edm"),
    HomeGenre("House", "house music"), HomeGenre("Rock", "rock"),
    HomeGenre("Metal", "metal"), HomeGenre("Indie", "indie"),
    HomeGenre("Acoustic", "acoustic"), HomeGenre("Jazz", "jazz"),
    HomeGenre("Classical", "classical music"), HomeGenre("Country", "country music"),
    HomeGenre("Reggae", "reggae"), HomeGenre("Latin", "latin music"),
    HomeGenre("Gaming", "gaming music"), HomeGenre("Workout", "workout songs")
)

private val forYou = HomeGenre("For You", "")
private val green = Color(0xFF1DB954)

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

/** Compact pill, same shape as the filter pills: round cover on the left, check when picked. */
@Composable
private fun GenreChip(genre: HomeGenre, selected: Boolean, onClick: () -> Unit) {
    LoadCover(genre)
    val content = if (selected) Color.Black else Color.White
    val hasCover = genre.query.isNotEmpty()
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(50))
            .background(if (selected) green else Color(0xFF242424))
            .clickable(onClick = onClick)
            .padding(start = if (hasCover) 4.dp else 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasCover) AsyncImage(
            model = covers[genre.query], contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.padding(end = 8.dp).size(28.dp).clip(CircleShape).background(Color(0xFF3A3A3A))
        )
        if (selected) Icon(Icons.Filled.Check, "Selected", Modifier.padding(end = 4.dp).size(16.dp), tint = content)
        Text(genre.label, color = content, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 10.dp)) {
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
        FlowRow(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            homeGenres.forEach { g ->
                GenreChip(g, g.query in draft) { draft = toggle(draft, g.query) }
            }
        }
        Button(
            onClick = { onSelect(draft.joinToString("|")); showAll = false },
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp),
            colors = ButtonDefaults.buttonColors(green, Color.Black)
        ) {
            Text(if (draft.isEmpty()) "Surprise me" else "Play my mix (${draft.size})", fontWeight = FontWeight.Bold)
        }
    }
}