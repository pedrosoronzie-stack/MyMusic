package com.example.mymusic

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

private val green = Color(0xFF1DB954)

/** 2x2 collage of the songs inside, or one cover for small playlists. */
@Composable
fun PlaylistCover(songs: List<SongItem>, size: Dp, cover: String? = null) {
    val art = songs.mapNotNull { it.thumbnailUrl }.distinct().take(4)
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color(0xFF282828)), Alignment.Center) {
        if (cover != null) Art(cover, Modifier.fillMaxSize())
        else if (art.size == 4) Column {
            art.chunked(2).forEach { pair ->
                Row { pair.forEach { Art(it, Modifier.size(size / 2)) } }
            }
        } else if (art.isNotEmpty()) Art(art.first(), Modifier.fillMaxSize())
        else Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = green)
    }
}

@Composable
private fun Art(url: String?, modifier: Modifier) =
    AsyncImage(model = url, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)

@Composable
fun TrackRow(song: SongItem, icon: @Composable () -> Unit, holdSelects: Boolean = true, onClick: () -> Unit) {
    // Downloads uses holding to move songs, so there it only selects after tapping "Select"
    val click = if (holdSelects || Selection.active) Modifier.songClick(song, onClick) else Modifier.clickable(onClick = onClick)
    Row(Modifier.fillMaxWidth().then(click).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Art(song.thumbnailUrl, Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            val current = song.url == NowPlaying.url
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current) NowBars()
                Text(song.title, color = if (current) green else Color.White, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Text(song.artist, color = Color.Gray, fontSize = 12.sp, maxLines = 1)
        }
        if (Selection.active) SelectionMark(song) else icon()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetail(
    playlist: UserPlaylist,
    onBack: () -> Unit,
    onPlay: (SongItem, List<SongItem>) -> Unit,
    onShuffle: () -> Unit,
    onAddSongs: () -> Unit,
    onAdd: (SongItem) -> Unit,
    onOptions: (SongItem) -> Unit,
    onChange: (UserPlaylist) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    onQueueAll: () -> Unit
) {
    val context = LocalContext.current
    val owner = remember { context.getSharedPreferences("account", 0)
        .let { it.getString("customName", null) ?: it.getString("name", null) } ?: "You" }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var recommended by remember(playlist.id) { mutableStateOf(emptyList<SongItem>()) }
    var refresh by remember { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) try {
            // Keep our own copy, so the cover survives restarts
            val file = File(context.filesDir, "cover_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)!!.use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            onChange(playlist.copy(cover = Uri.fromFile(file).toString()))
        } catch (_: Exception) {
            Toast.makeText(context, "Couldn't use that photo", Toast.LENGTH_SHORT).show()
        }
    }
    fun pickCover() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    fun share() {
        val text = playlist.name + "\n" + playlist.songs.joinToString("\n") { "${it.title} - ${it.url}" }
        context.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share playlist"))
    }
    LaunchedEffect(playlist.id, refresh) {
        val seed = playlist.songs.randomOrNull()?.artist ?: playlist.name
        try {
            recommended = YouTubeMusicClient.search("$seed songs")
                .filter { s -> s.durationSeconds in 60L..600L && playlist.songs.none { it.url == s.url } }
                .shuffled().take(5)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    var query by remember(playlist.id) { mutableStateOf("") }
    val visible = if (query.isBlank()) playlist.songs else playlist.songs.filter { it.matches(query) }
    SelectableList(visible)
    PullToSearch(query, { query = it }, "Find in playlist") { searchBox ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp + LocalBarHeight.current)) {
            item {
                Column(Modifier.background(Brush.verticalGradient(listOf(rememberCoverColor(playlist.cover ?: playlist.songs.firstOrNull()?.thumbnailUrl), Color(0xFF121212))))
                    .padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        RoundButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
                        RoundButton(Icons.Filled.MoreVert, "More") { menu = true }
                    }
                    searchBox()
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.clickable { pickCover() }) { PlaylistCover(playlist.songs, 128.dp, playlist.cover) }
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(playlist.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { renaming = true }) { Text("Change", color = Color.White) }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { share() }) { Icon(Icons.Filled.Share, "Share", tint = Color.LightGray) }
                        Text("${playlist.songs.size} songs", color = Color.LightGray, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        if (playlist.songs.isNotEmpty()) {
                            IconButton(onClick = onShuffle) { Icon(Icons.Filled.Shuffle, "Shuffle play", tint = green) }
                            IconButton(onClick = { onPlay(playlist.songs.first(), playlist.songs) }) {
                                Icon(Icons.Filled.PlayCircle, "Play", Modifier.size(48.dp), tint = green)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(Modifier.fillMaxWidth(), Alignment.Center) { WhitePill("+  Add to this playlist", onAddSongs) }
                }
            }
            items(visible) { song ->
                TrackRow(song, {
                    IconButton(onClick = { onOptions(song) }) { Icon(Icons.Filled.MoreVert, "Options", tint = Color.Gray) }
                }) { onPlay(song, playlist.songs) }
            }
            if (query.isNotBlank() && visible.isEmpty()) item { Text("No matches", Modifier.padding(16.dp), color = Color.Gray) }
            if (query.isBlank()) item {
                Text("Recommended Songs", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp))
            }
            if (query.isBlank()) items(recommended) { song ->
                TrackRow(song, {
                    IconButton(onClick = { onAdd(song); recommended = recommended - song }) {
                        Icon(Icons.Filled.AddCircleOutline, "Add", tint = Color.White)
                    }
                }) { onPlay(song, recommended) }
            }
            if (query.isBlank()) item { Box(Modifier.fillMaxWidth().padding(top = 12.dp), Alignment.Center) { WhitePill("Refresh") { refresh++ } } }
        }
    }

    if (menu) ModalBottomSheet(onDismissRequest = { menu = false }, containerColor = Color(0xFF1F1F1F)) {
        @Composable
        fun Option(icon: ImageVector, label: String, action: () -> Unit) {
            Row(Modifier.fillMaxWidth().clickable { menu = false; action() }.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Icon(icon, null, tint = Color.LightGray)
                Text(label, Modifier.padding(start = 16.dp), color = Color.White)
            }
        }
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            PlaylistCover(playlist.songs, 48.dp, playlist.cover)
            Column(Modifier.padding(start = 12.dp)) {
                Text(playlist.name, color = Color.White, fontWeight = FontWeight.Bold)
                Text("by $owner", color = Color.Gray, fontSize = 12.sp)
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp))
        Option(Icons.Filled.Share, "Share") { share() }
        Option(Icons.Filled.Edit, "Name & details") { renaming = true }
        Option(Icons.Filled.Image, "Change cover photo") { pickCover() }
        if (playlist.cover != null) Option(Icons.Filled.HideImage, "Remove cover photo") { onChange(playlist.copy(cover = null)) }
        Option(Icons.AutoMirrored.Filled.QueueMusic, "Add all to queue", onQueueAll)
        Option(Icons.Filled.ContentCopy, "Duplicate playlist", onDuplicate)
        Option(Icons.Filled.Delete, "Delete playlist") { deleting = true }
        Spacer(Modifier.height(24.dp))
    }
    if (renaming) {
        var name by remember { mutableStateOf(playlist.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name & details") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                if (name.isNotBlank()) onChange(playlist.copy(name = name.trim()))
                renaming = false
            }) { Text("Save") } }
        )
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete ${playlist.name}?") },
        confirmButton = { TextButton(onClick = { deleting = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } }
    )
}

@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) =
    IconButton(onClick, Modifier.background(Color(0x66000000), CircleShape)) { Icon(icon, label, tint = Color.White) }

@Composable
fun WhitePill(label: String, onClick: () -> Unit) =
    Button(onClick, colors = ButtonDefaults.buttonColors(Color.White, Color.Black)) {
        Text(label, fontWeight = FontWeight.Bold)
    }