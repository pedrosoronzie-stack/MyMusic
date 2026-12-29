package com.example.mymusic

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val photos = ConcurrentHashMap<String, String>()

private suspend fun artistPhoto(name: String): String = withContext(Dispatchers.IO) {
    photos[name] ?: run {
        val artists = YouTubeMusicClient.artists(name)
        val match = artists.firstOrNull { it.name.equals(name, ignoreCase = true) }
        (match?.thumbnailUrl ?: "").also { photos[name] = it }
    }
}

/** The artist's channel picture, with a person icon while loading or if there is none. */
@Composable
fun ArtistImage(name: String) {
    var url by remember(name) { mutableStateOf(photos[name].orEmpty()) }
    LaunchedEffect(name) {
        try {
            url = artistPhoto(name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    if (url.isEmpty()) Icon(Icons.Filled.Person, name, tint = Color(0xFFB3B3B3))
    else AsyncImage(model = url, contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

/** "KANA-BOON Official YouTube Channel" is shown as "KANA-BOON". */
fun artistName(channel: String) = channel
    .replace(Regex("\\s*(- Topic|Official YouTube Channel|Official YouTube|Official Channel|Official|VEVO)\\s*$", RegexOption.IGNORE_CASE), "")
    .ifBlank { channel }

private fun short(count: Long) = when {
    count >= 1_000_000_000 -> "%.1fB".format(count / 1e9)
    count >= 1_000_000 -> "%.1fM".format(count / 1e6)
    count >= 1_000 -> "%.1fK".format(count / 1e3)
    else -> count.toString()
}

private val pageColor = Color(0xFF121212)
private val accent = Color(0xFF1DB954)

/** Artist profile: big photo, follow, shuffle and play, then their popular songs. */
@Composable
fun ArtistScreen(
    name: String,
    onBack: () -> Unit,
    onPlay: (SongItem, List<SongItem>) -> Unit,
    onShuffle: (List<SongItem>) -> Unit,
    onOptions: (SongItem) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("artists", Context.MODE_PRIVATE) }
    var following by remember(name) { mutableStateOf(prefs.getBoolean(name, false)) }
    var profile by remember(name) { mutableStateOf<ArtistItem?>(null) }
    var songs by remember(name) { mutableStateOf(emptyList<SongItem>()) }
    var loading by remember(name) { mutableStateOf(true) }
    var error by remember(name) { mutableStateOf<String?>(null) }
    var showAll by remember(name) { mutableStateOf(false) }
    var attempt by remember(name) { mutableIntStateOf(0) }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var uploads by remember(name) { mutableStateOf(emptyList<SongItem>()) }
    var channel by remember(name) { mutableStateOf<YouTubeMusicClient.ChannelUploads?>(null) }
    var loadingMore by remember(name) { mutableStateOf(false) }
    var canLoadMore by remember(name) { mutableStateOf(false) }
    fun loadMore() {
        val source = channel ?: return
        if (loadingMore) return
        loadingMore = true
        scope.launch {
            try {
                // Skip over pages with no music, but not forever
                var found = emptyList<SongItem>()
                var pages = 0
                while (found.isEmpty() && !source.finished && pages++ < 3) found = source.more()
                uploads = (uploads + found).distinctBy { it.url }
                canLoadMore = !source.finished
                if (found.isNotEmpty()) error = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                canLoadMore = true
            }
            loadingMore = false
        }
    }
    LaunchedEffect(profile) {
        val found = profile ?: return@LaunchedEffect
        if (found.verified && found.url.isNotEmpty()) {
            channel = YouTubeMusicClient.ChannelUploads(found)
            loadMore()
        }
    }
    // The channel's own uploads plus songs found by search
    val all = (songs + uploads).distinctBy { it.url }

    BackHandler(onBack = onBack)

    LaunchedEffect(name) {
        try {
            val artists = YouTubeMusicClient.artists(name)
            profile = artists.firstOrNull { it.name.equals(name, ignoreCase = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    LaunchedEffect(name, attempt) {
        loading = true
        error = null
        try {
            songs = YouTubeMusicClient.artistSongs(name) { songs = it }
            if (songs.isEmpty()) error = "No songs found"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Couldn't load songs. Tap to try again."
        }
        loading = false
    }

    // Becomes true once the big header has mostly scrolled away
    val collapsed by remember { derivedStateOf { scroll.firstVisibleItemIndex > 0 || scroll.firstVisibleItemScrollOffset > 500 } }
    val barAlpha = androidx.compose.animation.core.animateFloatAsState(if (collapsed) 1f else 0f, label = "bar")
    fun playAll() { all.firstOrNull()?.let { onPlay(it, all) } }

    SelectableList(all)
    Box(Modifier.fillMaxSize().background(pageColor)) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(bottom = 24.dp + LocalBarHeight.current)) {
            item {
                Box(Modifier.fillMaxWidth().height(320.dp).clipToBounds()) {
                    // The photo drifts at half speed and fades while you scroll
                    AsyncImage(
                        model = profile?.thumbnailUrl ?: all.firstOrNull()?.thumbnailUrl,
                        contentDescription = name, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            if (scroll.firstVisibleItemIndex == 0) {
                                val offset = scroll.firstVisibleItemScrollOffset
                                translationY = offset * 0.5f
                                alpha = 1f - (offset / size.height).coerceIn(0f, 1f) * 0.8f
                            }
                        }
                    )
                    Box(Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0.45f to Color.Transparent, 1f to pageColor)))
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                        Text(name, color = Color.White, fontSize = 40.sp, lineHeight = 44.sp,
                            fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (profile?.verified == true) Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Verified, null, Modifier.size(16.dp), tint = accent)
                            Text("  Verified on YouTube", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    val subscribers = profile?.subscribers ?: 0
                    if (subscribers > 0) Text("${short(subscribers)} subscribers", color = Color.Gray, fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = {
                            following = !following
                            prefs.edit().putBoolean(name, following).apply()
                        }) { Text(if (following) "Following" else "Follow", color = Color.White) }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { if (all.isNotEmpty()) onShuffle(all) }) {
                            Icon(Icons.Filled.Shuffle, "Shuffle play", tint = accent)
                        }
                        Spacer(Modifier.width(8.dp))
                        ArtistPlayButton(56, ::playAll)
                    }
                    Text("Music", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Box(Modifier.padding(top = 6.dp).size(42.dp, 2.dp).background(accent))
                    Text("Popular", Modifier.padding(top = 20.dp, bottom = 8.dp), color = Color.White,
                        fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            error?.takeIf { all.isEmpty() }?.let { message ->
                item {
                    Text(message, Modifier.fillMaxWidth().clickable { attempt++ }.padding(16.dp), color = Color.Gray)
                }
            }
            itemsIndexed(if (showAll) all else all.take(5), key = { _, song -> song.url }) { index, song ->
                Row(
                    Modifier.fillMaxWidth().songClick(song) { onPlay(song, all) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${index + 1}", Modifier.width(32.dp), color = Color.White, fontSize = 13.sp)
                    AsyncImage(model = song.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(4.dp)))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(song.title, color = if (song.url == NowPlaying.url) accent else Color.White,
                            fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (song.views > 0) Text("${short(song.views)} views", color = Color.Gray, fontSize = 12.sp)
                    }
                    if (Selection.active) SelectionMark(song)
                    else IconButton(onClick = { onOptions(song) }) {
                        Icon(Icons.Filled.MoreVert, "More options", tint = Color.Gray)
                    }
                }
            }
            if (all.size > 5) item {
                Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) {
                    OutlinedButton(onClick = { showAll = !showAll }) {
                        Text(if (showAll) "Show less" else "See more", color = Color.White)
                    }
                }
            }
            if (canLoadMore || loadingMore) item {
                Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) {
                    OutlinedButton(onClick = { showAll = true; loadMore() }, enabled = !loadingMore) {
                        Text(if (loadingMore) "Loading..." else "Load more", color = Color.White)
                    }
                }
            }
        }

        // Fixed top bar: the back button stays, the rest fades in
        Box(Modifier.fillMaxWidth().height(60.dp)) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = barAlpha.value }.background(pageColor))
            Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.background(Color(0x66000000), CircleShape)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
                Text(name, Modifier.weight(1f).padding(start = 12.dp).graphicsLayer { alpha = barAlpha.value },
                    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (collapsed) ArtistPlayButton(40, ::playAll)
                IconButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(
                        Intent.EXTRA_TEXT, "Listen to $name: https://music.youtube.com/search?q=" + android.net.Uri.encode(name))
                    context.startActivity(Intent.createChooser(send, "Share artist"))
                }) { Icon(Icons.Filled.MoreVert, "Share artist", tint = Color.White) }
            }
        }
    }
}

@Composable
private fun ArtistPlayButton(size: Int, onClick: () -> Unit) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(accent).clickable(onClick = onClick), Alignment.Center) {
        Icon(Icons.Filled.PlayArrow, "Play", Modifier.size((size / 2).dp), tint = Color.Black)
    }
}