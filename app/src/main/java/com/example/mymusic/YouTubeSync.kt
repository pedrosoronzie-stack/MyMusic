package com.example.mymusic

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private const val AUTO_EVERY_MS = 5_000L // only stops double checks when switching quickly
private var lastAuto = 0L

/** The playlist id in any YouTube or YouTube Music link, or null. */
fun playlistId(text: String): String? =
    Regex("""(?:youtube\.com|youtu\.be)/\S*?[?&]list=([A-Za-z0-9_-]+)""").find(text)?.groupValues?.get(1)

/** Every page of a Public or Unlisted playlist, without any login. */
suspend fun fetchPlaylist(id: String): UserPlaylist = withContext(Dispatchers.IO) {
    YouTubeMusicClient.init()
    val extractor = ServiceList.YouTube.getPlaylistExtractor("https://www.youtube.com/playlist?list=$id")
    extractor.fetchPage()
    var page = extractor.initialPage
    val items = page.items.toMutableList()
    while (page.hasNextPage() && items.size < 2000) {
        ensureActive()
        page = extractor.getPage(page.nextPage)
        items += page.items
    }
    val songs = items.filterIsInstance<StreamInfoItem>().map {
        SongItem(
            it.name, it.uploaderName?.removeSuffix(" - Topic") ?: "Unknown Artist", it.url,
            it.thumbnails.lastOrNull()?.url, it.duration.coerceAtLeast(0)
        )
    }
    check(songs.isNotEmpty()) { "No songs found. Is the playlist Public or Unlisted?" }
    UserPlaylist("yt_$id", extractor.name, songs)
}

/** Fresh copies of the imported playlists. One that can't be read is left out, so it stays as it is. */
suspend fun fetchImported(playlists: List<UserPlaylist>): List<UserPlaylist> =
    playlists.filter { it.id.startsWith("yt_") }.mapNotNull {
        try {
            fetchPlaylist(it.id.removePrefix("yt_"))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

/** Merges a fetched copy into [local], saves it and remembers what YouTube had. */
fun applyYouTube(
    store: LibraryStore,
    local: List<UserPlaylist>,
    remote: List<UserPlaylist>,
    restoreDeleted: Boolean
): List<UserPlaylist> {
    val (merged, seen) = mergeYouTube(local, remote, store.youtubeSeen(), restoreDeleted)
    store.savePlaylists(merged)
    store.saveYoutubeSeen(seen)
    return merged
}

class YouTubeRefresh(val running: Boolean, val now: () -> Unit)

/** Refreshes imported playlists when the app opens or returns, and on pull to refresh. */
@Composable
fun rememberYouTubeSync(
    store: LibraryStore,
    playlists: List<UserPlaylist>,
    onFetched: (List<UserPlaylist>) -> Unit
): YouTubeRefresh {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(playlists)
    val deliver by rememberUpdatedState(onFetched)

    fun sync(asked: Boolean) {
        val now = System.currentTimeMillis()
        if (running || (!asked && now - lastAuto < AUTO_EVERY_MS)) return
        running = true
        lastAuto = now
        scope.launch {
            try {
                deliver(fetchImported(current))
            } finally {
                running = false
            }
        }
    }

    DisposableEffect(Unit) {
        val lifecycle = (context as ComponentActivity).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) sync(asked = false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return YouTubeRefresh(running) { sync(asked = true) }
}