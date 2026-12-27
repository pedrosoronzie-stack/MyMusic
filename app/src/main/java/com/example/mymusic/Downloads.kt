package com.example.mymusic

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
        scope.launch {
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
            } catch (_: Exception) {
                part.delete()
                progress[song.url] = -1
            }
        }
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

/** Playlist-style page for Liked Songs, My Top 100 and Downloads. */
@Composable
fun CollectionScreen(
    title: String,
    songs: List<SongItem>,
    downloads: Boolean,
    currentUrl: String?,
    leftInSongMs: Long,
    onBack: () -> Unit,
    onPlay: (SongItem) -> Unit,
    onShuffle: () -> Unit,
    onOptions: (SongItem) -> Unit,
    onDelete: (SongItem) -> Unit
) {
    val context = LocalContext.current
    val owner = remember {
        context.getSharedPreferences("account", 0)
            .let { it.getString("customName", null) ?: it.getString("name", null) } ?: "You"
    }
    fun saved(song: SongItem) = Downloads.progress[song.url] == null && Downloads.file(context, song.url).exists()
    val ready = if (downloads) songs.filter { saved(it) } else songs
    val lengths = remember(ready) {
        ready.map { if (Downloads.file(context, it.url).exists()) seconds(context, it) else it.durationSeconds }
    }
    val index = ready.indexOfFirst { it.url == currentUrl }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 160.dp)) {
        item {
            Column(Modifier.background(Brush.verticalGradient(listOf(Color(0xFF535353), Color(0xFF121212))))
                .fillMaxWidth().padding(16.dp)) {
                RoundButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(songs, 128.dp)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ProfileAvatar()
                            Text("  $owner", color = Color.White, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${songs.size} songs", color = Color.LightGray, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (songs.isNotEmpty()) {
                        IconButton(onClick = onShuffle) {
                            Icon(Icons.Filled.Shuffle, "Shuffle play", tint = Color(0xFF1ED760))
                        }
                        IconButton(onClick = { onPlay(songs.first()) }) {
                            Icon(Icons.Filled.PlayCircle, "Play", Modifier.size(48.dp), tint = Color(0xFF1ED760))
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(top = 16.dp), Alignment.Center) {
                    // Total length, or time left while you play through this list
                    WhitePill(
                        if (index >= 0) "${clock(leftInSongMs / 1000 + lengths.drop(index + 1).sum())} left"
                        else "Total time  ${clock(lengths.sum())}"
                    ) {}
                }
            }
        }
        if (songs.isEmpty()) item { Text("Nothing here yet", Modifier.padding(16.dp), color = Color.Gray) }
        items(songs) { song ->
            val percent = Downloads.progress[song.url]
            TrackRow(song, {
                if (downloads) {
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
            }) { onPlay(song) }
        }
    }
}