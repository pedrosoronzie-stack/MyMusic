package com.example.mymusic

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.ui.zIndex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper

object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient()
    private val slots = Semaphore(2)
    private const val CHUNK = 1_000_000L

    // url -> percent, or -1 if it failed
    val progress = mutableStateMapOf<String, Int>()

    fun file(context: Context, url: String): File {
        val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "downloads").apply { mkdirs() }, name)
    }

    fun start(context: Context, song: SongItem) {
        val app = context.applicationContext
        val target = file(app, song.url)
        if (target.exists() || (progress[song.url] ?: -1) >= 0) return
        progress[song.url] = 0
        scope.launch { slots.withPermit {
            val part = File(target.path + ".part")
            try {
                val stream = YouTubeMusicClient.getAudioStreamUrl(song.url) ?: error("No audio")
                val agent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(stream))
                    YoutubeParsingHelper.getVisionOsUserAgent(null) else "Mozilla/5.0"
                part.outputStream().use { out ->
                    var done = 0L
                    var total = Long.MAX_VALUE
                    // Small pieces, because YouTube slows or rejects one big request
                    while (done < total) {
                        val request = Request.Builder().url(stream).header("User-Agent", agent)
                            .header("Range", "bytes=$done-${done + CHUNK - 1}").build()
                        http.newCall(request).execute().use { r ->
                            check(r.code == 206) { "HTTP ${r.code}" }
                            total = r.header("Content-Range")!!.substringAfter('/').toLong()
                            val bytes = r.body!!.bytes()
                            check(bytes.isNotEmpty())
                            out.write(bytes)
                            done += bytes.size
                        }
                        progress[song.url] = (done * 100 / total).toInt()
                    }
                }
                check(part.renameTo(target))
                progress.remove(song.url)
                if (song.durationSeconds > 0) runCatching { LyricsRepo.load(app, song, song.durationSeconds) }
            } catch (_: Exception) {
                part.delete()
                progress[song.url] = -1
            }
        } }
    }
}

private fun clock(total: Long): String {
    val h = total / 3600
    val m = total % 3600 / 60
    val sec = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

// Imported playlist songs have no saved length, so read it from the file
private fun seconds(context: Context, song: SongItem): Long {
    if (song.durationSeconds > 0) return song.durationSeconds
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(Downloads.file(context, song.url).path)
        (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L) / 1000
    } catch (_: Exception) {
        0L
    } finally {
        reader.release()
    }
}

// Separate so the ticking time redraws only this line
@Composable
private fun SongSummary(count: Int, time: () -> String) =
    Text("$count songs • ${time()}", color = Color.LightGray, fontSize = 13.sp)

/** Spotify-style page for Liked Songs, My Top 100 and Downloads. */
@Composable
fun CollectionScreen(
    title: String,
    songs: List<SongItem>,
    downloads: Boolean,
    currentUrl: String?,
    leftInSongMs: () -> Long,
    onBack: () -> Unit,
    onPlay: (SongItem, List<SongItem>) -> Unit,
    onShuffle: () -> Unit,
    onOptions: (SongItem) -> Unit,
    onDelete: (SongItem) -> Unit,
    onAdd: (() -> Unit)?,
    onReorder: ((List<SongItem>) -> Unit)?,
    onTogglePlay: () -> Unit,
    onDownloadAll: () -> Unit,
    onQueue: (SongItem) -> Unit
) {
    val context = LocalContext.current
    fun saved(song: SongItem) = Downloads.progress[song.url] == null && Downloads.file(context, song.url).exists()
    var sort by remember { mutableStateOf("Custom order") }
    var sortMenu by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val shown = remember(songs, sort) {
        when (sort) {
            "Title" -> songs.sortedBy { it.title.lowercase() }
            "Artist" -> songs.sortedBy { it.artist.lowercase() }
            else -> songs
        }
    }
    // Reading files is slow, so it happens in the background
    val lengths by produceState(shown.map { it.durationSeconds }, shown) {
        value = withContext(Dispatchers.IO) {
            shown.map { if (Downloads.file(context, it.url).exists()) seconds(context, it) else it.durationSeconds }
        }
    }
    val downloading = Downloads.progress.size
    val allSaved by produceState(false, songs, downloading) {
        val active = Downloads.progress.keys.toSet()
        value = withContext(Dispatchers.IO) {
            songs.isNotEmpty() && songs.all { it.url !in active && Downloads.file(context, it.url).exists() }
        }
    }
    val index = shown.indexOfFirst { it.url == currentUrl }
    val playingHere = index >= 0 && NowPlaying.playing
    val canDrag = onReorder != null && sort == "Custom order" && !selecting

    // Long-press drag to reorder
    val latest by rememberUpdatedState(songs)
    var dragged by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val top = rememberCoverColor(songs.firstOrNull()?.thumbnailUrl)

    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 16.dp + LocalBarHeight.current)) {
        item {
            Column(Modifier.background(Brush.verticalGradient(listOf(top, Color(0xFF121212))))
                .fillMaxWidth().padding(16.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(title, Modifier.padding(top = 20.dp), color = Color.White, fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold)
                SongSummary(songs.size) {
                    if (index >= 0) "${clock(leftInSongMs() / 1000 + lengths.drop(index + 1).sum())} left"
                    else clock(lengths.sum())
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDownloadAll) {
                        Icon(Icons.Filled.ArrowCircleDown, "Download all",
                            tint = if (allSaved) Color(0xFF1DB954) else Color.LightGray)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onShuffle, enabled = songs.isNotEmpty()) {
                        Icon(Icons.Filled.Shuffle, "Shuffle play", tint = Color(0xFF1DB954))
                    }
                    IconButton(
                        onClick = { if (index >= 0) onTogglePlay() else shown.firstOrNull()?.let { onPlay(it, shown) } },
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(if (playingHere) Icons.Filled.PauseCircle else Icons.Filled.PlayCircle, "Play",
                            Modifier.size(56.dp), tint = Color(0xFF1DB954))
                    }
                }
                if (selecting) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionChip(Icons.Filled.Close, "Done") { selecting = false; selected = emptySet() }
                    ActionChip(Icons.Filled.QueueMusic, "Queue") {
                        shown.filter { it.url in selected }.asReversed().forEach(onQueue)
                        selecting = false; selected = emptySet()
                    }
                    if (title != "My Top 100") ActionChip(Icons.Filled.Delete, "Remove") {
                        shown.filter { it.url in selected }.forEach {
                            if (downloads) Downloads.file(context, it.url).delete()
                        }
                        if (downloads) shown.filter { it.url in selected }.forEach(onDelete)
                        else onReorder?.invoke(songs.filterNot { it.url in selected })
                        selecting = false; selected = emptySet()
                    }
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onAdd != null) ActionChip(Icons.Filled.Add, "Add", onAdd)
                    Box {
                        ActionChip(Icons.Filled.SwapVert, "Sort") { sortMenu = true }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            listOf("Custom order", "Title", "Artist").forEach { option ->
                                DropdownMenuItem({ Text(if (option == sort) "✓ $option" else option) },
                                    { sort = option; sortMenu = false })
                            }
                        }
                    }
                    ActionChip(Icons.Filled.Checklist, "Select") { selecting = true }
                }
            }
        }
        if (songs.isEmpty()) item { Text("Nothing here yet", Modifier.padding(16.dp), color = Color.Gray) }
        items(shown, key = { it.url }) { song ->
            val percent = Downloads.progress[song.url]
            val drag = if (!canDrag) Modifier else Modifier.pointerInput(song.url) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { dragged = song.url; offset = 0f },
                    onDragEnd = { dragged = null },
                    onDragCancel = { dragged = null }
                ) { change, amount ->
                    change.consume()
                    offset += amount.y
                    val from = latest.indexOfFirst { it.url == song.url }
                    val to = if (offset > rowHeight / 2) from + 1 else if (offset < -rowHeight / 2) from - 1 else from
                    if (from >= 0 && to != from && to in latest.indices) {
                        onReorder?.invoke(latest.toMutableList().apply { add(to, removeAt(from)) })
                        offset += if (to > from) -rowHeight.toFloat() else rowHeight.toFloat()
                    }
                    // Scroll when dragged near the top or bottom edge
                    val info = list.layoutInfo
                    info.visibleItemsInfo.firstOrNull { it.key == song.url }?.let {
                        val y = it.offset + offset
                        val step = if (y < rowHeight) -18f else if (y > info.viewportEndOffset - rowHeight * 3) 18f else 0f
                        if (step != 0f) scope.launch { offset += list.scrollBy(step) }
                    }
                }
            }
            Box(Modifier.onSizeChanged { rowHeight = it.height }
                .zIndex(if (dragged == song.url) 1f else 0f)
                .graphicsLayer { translationY = if (dragged == song.url) offset else 0f }
                .background(if (dragged == song.url) Color(0xFF2A2A2A) else Color.Transparent)
                .then(drag)) {
                TrackRow(song, {
                    if (selecting) Checkbox(song.url in selected, { on ->
                        selected = if (on) selected + song.url else selected - song.url
                    })
                    else if (downloads) {
                        if (percent != null && percent >= 0) Text("$percent%", color = Color.Gray)
                        else {
                            if (!saved(song)) IconButton(onClick = { Downloads.start(context, song) }) {
                                Icon(Icons.Filled.Download, "Retry download", tint = Color.White)
                            }
                            IconButton(onClick = {
                                Downloads.file(context, song.url).delete()
                                Downloads.progress.remove(song.url)
                                onDelete(song)
                            }) { Icon(Icons.Filled.Delete, "Delete", tint = Color.Gray) }
                        }
                    } else IconButton(onClick = { onOptions(song) }) {
                        Icon(Icons.Filled.MoreVert, "Options", tint = Color.Gray)
                    }
                }) {
                    if (selecting) selected = if (song.url in selected) selected - song.url else selected + song.url
                    else onPlay(song, shown)
                }
            }
        }
    }
}