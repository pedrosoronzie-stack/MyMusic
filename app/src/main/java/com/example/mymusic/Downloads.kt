package com.example.mymusic

import android.content.Context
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

@Composable
fun DownloadList(songs: List<SongItem>, onPlay: (SongItem) -> Unit, onDelete: (SongItem) -> Unit) {
    val context = LocalContext.current
    if (songs.isEmpty()) Text("No downloads yet", color = Color.Gray)
    LazyColumn(contentPadding = PaddingValues(bottom = 140.dp)) {
        items(songs) { song ->
            val percent = Downloads.progress[song.url]
            val file = Downloads.file(context, song.url)
            val saved = percent == null && file.exists()
            Row(Modifier.fillMaxWidth().clickable { onPlay(song) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = song.thumbnailUrl, contentDescription = null, modifier = Modifier.size(50.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(song.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when {
                            saved -> "Downloaded • ${file.length() / 100_000 / 10.0} MB"
                            percent == null -> "Not downloaded"
                            percent < 0 -> "Download failed, tap the arrow to retry"
                            else -> "Downloading $percent%"
                        },
                        color = if (saved) Color(0xFF1ED760) else Color.Gray, fontSize = 12.sp
                    )
                }
                if (!saved && (percent == null || percent < 0)) IconButton(onClick = { Downloads.start(context, song) }) {
                    Icon(Icons.Filled.Download, "Download", tint = Color.White)
                }
                IconButton(enabled = saved || percent == null || percent < 0, onClick = {
                    file.delete()
                    Downloads.progress.remove(song.url)
                    onDelete(song)
                }) { Icon(Icons.Filled.Delete, "Delete", tint = Color.Gray) }
            }
        }
    }
}