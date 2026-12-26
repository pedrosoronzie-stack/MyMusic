package com.example.mymusic

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil3.compose.AsyncImage
import com.example.mymusic.ui.theme.MyMusicTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SpotifyGreen = Color(0xFF1DB954)
private val BgDark = Color(0xFF121212)
private val SurfaceDark = Color(0xFF242424)
private val CardDark = Color(0xFF282828)
private val MutedText = Color(0xFFB3B3B3)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyMusicTheme(darkTheme = true) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = BgDark
                ) {
                    MusicPlayerApp()
                }
            }
        }
    }
}

enum class AppTab(val label: String) {
    HOME("Home"),
    SEARCH("Search"),
    LIBRARY("Library")
}

enum class HomeFilter(val label: String) {
    ALL("All"),
    MUSIC("Music"),
    PODCASTS("Podcasts"),
    AUDIOBOOKS("Audiobooks")
}

enum class LibraryFilter(val label: String) {
    LIKED("Liked"),
    PLAYLISTS("Playlists"),
    TOP_100("My Top 100"),
    DOWNLOADS("Download")
}

enum class SearchFilter(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    PLAYLISTS("Playlists"),
    ARTISTS("Artists")
}

data class UserPlaylist(
    val id: String,
    val name: String,
    val songs: List<SongItem> = emptyList()
)

data class BrowseCategory(
    val title: String,
    val query: String,
    val color: Color
)

private val browseCategories = listOf(
    BrowseCategory("Music", "viral pop hits 2026 english", Color(0xFFE13300)),
    BrowseCategory("Phonk", "phonk drift music", Color(0xFF006450)),
    BrowseCategory("Remix", "dj remix hits", Color(0xFF8400E7)),
    BrowseCategory("Love Songs", "best pop love songs", Color(0xFFDC148C)),
    BrowseCategory("Lo-Fi Chill", "lofi chill beats", Color(0xFF1E3264)),
    BrowseCategory("Hip-Hop", "top hip hop rap 2026", Color(0xFF8D67AB))
)

private fun getActiveAudioOutputName(context: Context): Pair<String, Boolean> {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

    val btDevice = devices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
    }
    if (btDevice != null) {
        val name = btDevice.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Audio"
        return name to true
    }

    val wiredDevice = devices.firstOrNull {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }
    if (wiredDevice != null) {
        val name = wiredDevice.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Wired Headphones"
        return name to true
    }

    return "Phone Speaker" to false
}

private fun detectGenre(song: SongItem): String {
    val text = "${song.title} ${song.artist}".lowercase()
    return when {
        "remix" in text || "dj" in text || "club" in text -> "remix"
        "love" in text || "ballad" in text || "acoustic" in text || "heart" in text -> "love songs"
        "phonk" in text || "drift" in text -> "phonk"
        "lofi" in text || "lo-fi" in text || "chill" in text || "study" in text -> "lofi chill"
        "rock" in text || "metal" in text || "punk" in text -> "rock"
        "rap" in text || "hip hop" in text || "trap" in text -> "hip hop"
        "kpop" in text || "k-pop" in text || "bts" in text || "blackpink" in text -> "kpop"
        "anime" in text || "ost" in text || "opening" in text || "ending" in text -> "anime ost"
        else -> "global pop"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MusicPlayerApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mediaController by remember { mutableStateOf<MediaController?>(null) }
    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var homeFilter by remember { mutableStateOf(HomeFilter.ALL) }
    var libraryFilter by remember { mutableStateOf(LibraryFilter.LIKED) }
    var searchFilter by remember { mutableStateOf(SearchFilter.ALL) }

    // Per-app music volume (independent from phone system volume!)
    var appVolume by remember { mutableFloatStateOf(1f) }

    // Audio output device tracking
    var audioDeviceName by remember { mutableStateOf("Phone Speaker") }
    var isHeadphoneConnected by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun refreshDevice() {
            val (name, connected) = getActiveAudioOutputName(context)
            audioDeviceName = name
            isHeadphoneConnected = connected
        }
        refreshDevice()

        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refreshDevice()
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refreshDevice()
            }
        }
        audioManager.registerAudioDeviceCallback(callback, null)
        onDispose {
            audioManager.unregisterAudioDeviceCallback(callback)
        }
    }

    // Search state: Browse -> Focused (Recents) -> Typing (Suggestions + Live Results) -> Submitted
    var searchQuery by remember { mutableStateOf("") }
    var isSearchActive by remember { mutableStateOf(false) }
    var isSearchSubmitted by remember { mutableStateOf(false) }
    var manualSearchTrigger by remember { mutableIntStateOf(0) }
    var searchResults by remember { mutableStateOf(emptyList<SongItem>()) }
    var recentSearches by remember { mutableStateOf(emptyList<String>()) }
    var isSearching by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val searchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            delay(50L)
            try { searchFocusRequester.requestFocus() } catch (_: Exception) {}
        }
    }

    // Queue, Library & Discovery state
    var currentQueue by remember { mutableStateOf(emptyList<SongItem>()) }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var likedSongs by remember { mutableStateOf(emptyList<SongItem>()) }
    var downloadedSongs by remember { mutableStateOf(emptyList<SongItem>()) }
    var recentSongs by remember { mutableStateOf(emptyList<SongItem>()) }
    var playCounts by remember { mutableStateOf(emptyMap<String, Pair<SongItem, Int>>()) }
    var playlists by remember {
        mutableStateOf(
            listOf(
                UserPlaylist(id = "fav_mix", name = "Favorites Mix"),
                UserPlaylist(id = "late_night", name = "Late Night Vibes")
            )
        )
    }

    // Dynamic genre-learning state
    var genreCounts by remember { mutableStateOf(emptyMap<String, Int>()) }
    val topGenre = remember(genreCounts) {
        genreCounts.maxByOrNull { it.value }?.key ?: "trending"
    }

    // Home feed sections
    var homeForYouSongs by remember { mutableStateOf(emptyList<SongItem>()) }
    var homeChartsSongs by remember { mutableStateOf(emptyList<SongItem>()) }
    var homeArtists by remember { mutableStateOf(emptyList<String>()) }
    var homeAlbums by remember { mutableStateOf(emptyList<SongItem>()) }
    var isLoadingHome by remember { mutableStateOf(false) }

    // Player UI state
    var currentSong by remember { mutableStateOf<SongItem?>(null) }
    var isLoadingStream by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isShuffle by remember { mutableStateOf(false) }
    var isRepeat by remember { mutableStateOf(false) }

    // Dialog & Bottom Sheet states
    var showProfileDialog by remember { mutableStateOf(false) }
    var optionsSheetSong by remember { mutableStateOf<SongItem?>(null) }
    var showVolumeInOptions by remember { mutableStateOf(false) }
    var songForPlaylistDialog by remember { mutableStateOf<SongItem?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

    // Spotify-style autocomplete suggestions while typing
    val searchSuggestions = remember(searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) emptyList()
        else listOf(q, "$q slowed", "$q remix", "$q lyrics", "$q sped up").distinct()
    }

    // Group unique artists cleanly at the TOP for the Artists filter tab
    val groupedArtists = remember(searchResults) {
        searchResults
            .map { it.artist.trim() }
            .filter { it.isNotBlank() && it != "Unknown Artist" }
            .distinctBy { it.lowercase() }
    }

    // Load Home feed based on BOTH topGenre AND selected Home filter chip
    LaunchedEffect(topGenre, homeFilter) {
        isLoadingHome = true
        try {
            val (forYouQuery, chartsQuery, albumQuery) = when (homeFilter) {
                HomeFilter.ALL -> Triple(
                    if (topGenre == "trending") "global viral pop songs 2026 official audio" else "$topGenre hits 2026 english",
                    if (topGenre == "trending") "billboard hot 100 latest songs 2026" else "best $topGenre 2026 global",
                    if (topGenre == "trending") "new pop album 2026 english" else "$topGenre mix 2026"
                )
                HomeFilter.MUSIC -> Triple(
                    "new music releases 2026 official audio",
                    "top 50 global songs 2026",
                    "trending pop hip hop mix 2026"
                )
                HomeFilter.PODCASTS -> Triple(
                    "best podcast episodes 2026 full",
                    "popular tech science podcast",
                    "storytelling podcast full episode"
                )
                HomeFilter.AUDIOBOOKS -> Triple(
                    "full audiobook bestseller english",
                    "self improvement audiobook full",
                    "fiction audiobook full length"
                )
            }

            val forYou = YouTubeMusicClient.search(forYouQuery)
            val charts = YouTubeMusicClient.search(chartsQuery)
            val albums = YouTubeMusicClient.search(albumQuery)

            homeForYouSongs = forYou.take(10)
            homeChartsSongs = charts.take(10)
            homeAlbums = albums.take(8)
            homeArtists = (forYou + charts)
                .map { it.artist }
                .filter { it.isNotBlank() && it != "Unknown Artist" }
                .distinct()
                .take(10)
        } catch (_: CancellationException) {
        } catch (_: Exception) {
        } finally {
            isLoadingHome = false
        }
    }

    // Instant live search with safe cancellation handling
    LaunchedEffect(searchQuery, searchFilter, manualSearchTrigger) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        delay(if (manualSearchTrigger > 0) 30L else 300L)
        isSearching = true
        errorMessage = null
        try {
            val finalQuery = when (searchFilter) {
                SearchFilter.ALL -> q
                SearchFilter.SONGS -> "$q audio"
                SearchFilter.PLAYLISTS -> "$q playlist mix"
                SearchFilter.ARTISTS -> "$q songs artist"
            }
            val results = YouTubeMusicClient.search(finalQuery)
            searchResults = results
            if (isSearchSubmitted && q.length >= 2) {
                recentSearches = (listOf(q) + recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(8)
            }
        } catch (_: CancellationException) {
        } catch (e: Exception) {
            errorMessage = "Search failed: ${e.message}"
        } finally {
            isSearching = false
        }
    }

    // Instant 0:00 reset + snappy fade respecting independent appVolume
    fun playSong(song: SongItem, queue: List<SongItem>) {
        val controller = mediaController
        if (controller == null) {
            errorMessage = "Player service is still starting, try again in a second."
            return
        }
        scope.launch {
            currentQueue = queue
            val targetIdx = queue.indexOfFirst { it.url == song.url }.coerceAtLeast(0)
            currentIndex = targetIdx
            currentSong = song
            isLoadingStream = true
            currentPositionMs = 0L
            durationMs = song.durationSeconds * 1000L
            errorMessage = null

            recentSongs = (listOf(song) + recentSongs.filterNot { it.url == song.url }).take(20)
            val prevCount = playCounts[song.url]?.second ?: 0
            playCounts = playCounts + (song.url to (song to prevCount + 1))

            val detected = detectGenre(song)
            genreCounts = genreCounts + (detected to ((genreCounts[detected] ?: 0) + 1))

            if (controller.isPlaying) {
                val startVol = appVolume
                for (step in 5 downTo 0) {
                    controller.volume = startVol * (step / 5f)
                    delay(28L)
                }
            }

            try {
                val streamUrl = YouTubeMusicClient.getAudioStreamUrl(song.url)
                if (streamUrl != null) {
                    val mediaItems = queue.mapIndexed { idx, item ->
                        val metadata = MediaMetadata.Builder()
                            .setTitle(item.title)
                            .setArtist(item.artist)
                            .apply {
                                item.thumbnailUrl?.let { setArtworkUri(it.toUri()) }
                            }
                            .build()

                        MediaItem.Builder()
                            .setMediaId(item.url)
                            .setUri(if (idx == targetIdx) streamUrl else item.url)
                            .setMediaMetadata(metadata)
                            .build()
                    }

                    controller.volume = 0f
                    controller.setMediaItems(mediaItems, targetIdx, 0L)
                    controller.prepare()
                    controller.play()

                    for (step in 0..5) {
                        controller.volume = appVolume * (step / 5f)
                        delay(28L)
                    }
                } else {
                    controller.volume = appVolume
                    errorMessage = "Track unavailable or age-restricted on YouTube."
                }
            } catch (_: CancellationException) {
                controller.volume = appVolume
            } catch (e: Exception) {
                controller.volume = appVolume
                errorMessage = "Playback failed: ${e.message}"
            } finally {
                isLoadingStream = false
            }
        }
    }

    fun playNext() {
        if (currentQueue.isEmpty()) return
        val nextIndex = if (isShuffle && currentQueue.size > 1) {
            currentQueue.indices.filter { it != currentIndex }.random()
        } else {
            (currentIndex + 1) % currentQueue.size
        }
        playSong(currentQueue[nextIndex], currentQueue)
    }

    fun playPrevious() {
        val controller = mediaController
        if (controller != null && controller.currentPosition > 3000L) {
            controller.seekTo(0L)
            return
        }
        if (currentQueue.isEmpty()) return
        val prevIndex = if (currentIndex - 1 < 0) currentQueue.lastIndex else currentIndex - 1
        playSong(currentQueue[prevIndex], currentQueue)
    }

    fun toggleLike(song: SongItem) {
        likedSongs = if (likedSongs.any { it.url == song.url }) {
            likedSongs.filterNot { it.url == song.url }
        } else {
            listOf(song) + likedSongs
        }
    }

    fun addToQueue(song: SongItem) {
        currentQueue = currentQueue + song
        Toast.makeText(context, "Added to Queue: ${song.title}", Toast.LENGTH_SHORT).show()
    }

    fun shareSong(song: SongItem) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, "Listen to ${song.title} by ${song.artist}: ${song.url}")
            type = "text/plain"
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share Song"))
    }

    fun markDownloaded(song: SongItem) {
        if (downloadedSongs.none { it.url == song.url }) {
            downloadedSongs = listOf(song) + downloadedSongs
            Toast.makeText(context, "Added to Downloads: ${song.title}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Already in Downloads", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(context) {
        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                ) {
                    val transitionedUrl = mediaItem?.mediaId ?: return
                    val match = currentQueue.firstOrNull { it.url == transitionedUrl }
                    if (match != null && match.url != currentSong?.url) {
                        playSong(match, currentQueue)
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (isRepeat && currentSong != null) {
                        mediaController?.seekTo(0L)
                        mediaController?.play()
                    } else {
                        playNext()
                    }
                }
            }
        }

        controllerFuture.addListener(
            {
                val controller = controllerFuture.get()
                controller.volume = appVolume
                controller.addListener(listener)
                isPlaying = controller.isPlaying
                mediaController = controller
            },
            ContextCompat.getMainExecutor(context)
        )

        onDispose {
            mediaController?.removeListener(listener)
            MediaController.releaseFuture(controllerFuture)
            mediaController = null
        }
    }

    LaunchedEffect(isPlaying, currentSong, isLoadingStream) {
        while (true) {
            if (!isLoadingStream) {
                mediaController?.let { controller ->
                    currentPositionMs = controller.currentPosition.coerceAtLeast(0L)
                    val d = controller.duration
                    durationMs = if (d > 0) d else (currentSong?.durationSeconds ?: 0L) * 1000L
                }
            }
            delay(400L)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            when (currentTab) {
                // ==================== HOME TAB ====================
                AppTab.HOME -> {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Home",
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { showProfileDialog = true }) {
                                Icon(
                                    imageVector = Icons.Filled.AccountCircle,
                                    contentDescription = "Google Account / Profile",
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Spotify-style Home Filter Bar: Avatar + All | Music | Podcasts | Audiobooks
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFB39DDB))
                                        .clickable { showProfileDialog = true },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "R",
                                        color = Color.Black,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            items(HomeFilter.entries) { filter ->
                                val selected = homeFilter == filter
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (selected) SpotifyGreen else SurfaceDark)
                                        .clickable { homeFilter = filter }
                                        .padding(horizontal = 16.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = filter.label,
                                        color = if (selected) Color.Black else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        if (isLoadingHome && homeForYouSongs.isEmpty()) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                                color = SpotifyGreen
                            )
                        }

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                            contentPadding = PaddingValues(top = 14.dp, bottom = 140.dp)
                        ) {
                            item {
                                SectionTitle(
                                    title = when (homeFilter) {
                                        HomeFilter.ALL -> if (topGenre == "trending") "Discover New Songs" else "Because You Listen to ${topGenre.replaceFirstChar { it.uppercase() }}"
                                        HomeFilter.MUSIC -> "Trending Music"
                                        HomeFilter.PODCASTS -> "Featured Podcasts"
                                        HomeFilter.AUDIOBOOKS -> "Top Audiobooks"
                                    }
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(homeForYouSongs) { song ->
                                        SquareSongCard(
                                            song = song,
                                            onClick = { playSong(song, homeForYouSongs) }
                                        )
                                    }
                                }
                            }

                            item {
                                SectionTitle(
                                    title = when (homeFilter) {
                                        HomeFilter.PODCASTS -> "Popular Episodes"
                                        HomeFilter.AUDIOBOOKS -> "Must-Listen Audiobooks"
                                        else -> "Top Charts & Popular"
                                    }
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    homeChartsSongs.take(5).forEach { song ->
                                        SpotifySongRow(
                                            song = song,
                                            isCurrent = currentSong?.url == song.url,
                                            isLiked = likedSongs.any { it.url == song.url },
                                            onClick = { playSong(song, homeChartsSongs) },
                                            onToggleLike = { toggleLike(song) },
                                            onOpenOptions = {
                                                showVolumeInOptions = false
                                                optionsSheetSong = song
                                            }
                                        )
                                    }
                                }
                            }

                            if (homeArtists.isNotEmpty()) {
                                item {
                                    SectionTitle(
                                        title = if (homeFilter == HomeFilter.PODCASTS) "Top Creators"
                                        else if (homeFilter == HomeFilter.AUDIOBOOKS) "Authors & Channels"
                                        else "Popular Artists"
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(homeArtists) { artist ->
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                modifier = Modifier
                                                    .width(80.dp)
                                                    .clickable {
                                                        searchQuery = artist
                                                        isSearchActive = true
                                                        isSearchSubmitted = true
                                                        searchFilter = SearchFilter.ARTISTS
                                                        manualSearchTrigger++
                                                        currentTab = AppTab.SEARCH
                                                    }
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(68.dp)
                                                        .clip(CircleShape)
                                                        .background(CardDark),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Person,
                                                        contentDescription = artist,
                                                        tint = SpotifyGreen,
                                                        modifier = Modifier.size(32.dp)
                                                    )
                                                }
                                                Spacer(modifier = Modifier.height(6.dp))
                                                Text(
                                                    text = artist,
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (homeAlbums.isNotEmpty()) {
                                item {
                                    SectionTitle(title = "Albums & Full Mixes")
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(homeAlbums) { album ->
                                            SquareSongCard(
                                                song = album,
                                                onClick = { playSong(album, homeAlbums) }
                                            )
                                        }
                                    }
                                }
                            }

                            if (recentSongs.isNotEmpty()) {
                                item {
                                    SectionTitle(title = "Recently Played")
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(recentSongs) { song ->
                                            SquareSongCard(
                                                song = song,
                                                onClick = { playSong(song, recentSongs) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ==================== SPOTIFY-STYLE 3-STATE SEARCH TAB ====================
                AppTab.SEARCH -> {
                    Spacer(modifier = Modifier.height(10.dp))

                    if (!isSearchActive) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Search",
                                    color = Color.White,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(onClick = { showProfileDialog = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.AccountCircle,
                                        contentDescription = "Profile",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .clickable {
                                        isSearchActive = true
                                        isSearchSubmitted = false
                                    }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "What do you want to listen to?",
                                    color = Color(0xFF535353),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 140.dp)
                            ) {
                                item {
                                    Text(
                                        text = "Browse all",
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }
                                items(browseCategories.chunked(2)) { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        rowItems.forEach { category ->
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(82.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(category.color)
                                                    .clickable {
                                                        searchQuery = category.query
                                                        isSearchActive = true
                                                        isSearchSubmitted = true
                                                        manualSearchTrigger++
                                                    }
                                                    .padding(12.dp),
                                                contentAlignment = Alignment.TopStart
                                            ) {
                                                Text(
                                                    text = category.title,
                                                    color = Color.White,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = {
                                searchQuery = ""
                                isSearchActive = false
                                isSearchSubmitted = false
                            }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = Color.White
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceDark)
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = "What do you want to listen to?",
                                            color = Color(0xFF9E9E9E),
                                            fontSize = 15.sp
                                        )
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = {
                                            searchQuery = it
                                            isSearchSubmitted = false
                                        },
                                        singleLine = true,
                                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                                        cursorBrush = SolidColor(SpotifyGreen),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = {
                                            val q = searchQuery.trim()
                                            if (q.isNotEmpty()) {
                                                recentSearches = (listOf(q) + recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(8)
                                                isSearchSubmitted = true
                                                manualSearchTrigger++
                                            }
                                        }),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(searchFocusRequester)
                                    )
                                }
                                if (searchQuery.isNotEmpty()) {
                                    Icon(
                                        imageVector = Icons.Filled.Cancel,
                                        contentDescription = "Clear",
                                        tint = Color(0xFFB3B3B3),
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable {
                                                searchQuery = ""
                                                isSearchSubmitted = false
                                            }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }

                        if (searchQuery.isNotEmpty()) {
                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 4.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(SearchFilter.entries) { filter ->
                                    val selected = searchFilter == filter
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(if (selected) SpotifyGreen else SurfaceDark)
                                            .clickable {
                                                searchFilter = filter
                                                isSearchSubmitted = true
                                                manualSearchTrigger++
                                            }
                                            .padding(horizontal = 16.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            text = filter.label,
                                            color = if (selected) Color.Black else Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }

                        if (isSearching) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                color = SpotifyGreen
                            )
                        }

                        errorMessage?.let {
                            Text(
                                text = it,
                                color = Color(0xFFFF6B6B),
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 140.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (searchQuery.isBlank()) {
                                if (recentSearches.isNotEmpty()) {
                                    item {
                                        Text(
                                            text = "Recents",
                                            color = Color.White,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        )
                                    }
                                    items(recentSearches) { recent ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    searchQuery = recent
                                                    isSearchSubmitted = true
                                                    manualSearchTrigger++
                                                }
                                                .padding(vertical = 10.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.History,
                                                contentDescription = null,
                                                tint = MutedText,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = recent,
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Remove",
                                                tint = MutedText,
                                                modifier = Modifier
                                                    .size(18.dp)
                                                    .clickable {
                                                        recentSearches = recentSearches.filterNot { it == recent }
                                                    }
                                            )
                                        }
                                    }
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 12.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            OutlinedButton(
                                                onClick = { recentSearches = emptyList() },
                                                shape = RoundedCornerShape(50)
                                            ) {
                                                Text("Clear recent searches", color = Color.White, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                } else {
                                    item {
                                        Text(
                                            text = "No recent searches yet.",
                                            color = MutedText,
                                            fontSize = 14.sp,
                                            modifier = Modifier.padding(top = 24.dp)
                                        )
                                    }
                                }
                            } else {
                                if (!isSearchSubmitted) {
                                    items(searchSuggestions) { suggestion ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    searchQuery = suggestion
                                                    isSearchSubmitted = true
                                                    manualSearchTrigger++
                                                }
                                                .padding(vertical = 9.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Search,
                                                contentDescription = null,
                                                tint = MutedText,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(14.dp))
                                            Text(
                                                text = suggestion,
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Icon(
                                                imageVector = Icons.Filled.NorthWest,
                                                contentDescription = "Fill",
                                                tint = MutedText,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }

                                if (searchFilter == SearchFilter.ARTISTS && groupedArtists.isNotEmpty()) {
                                    items(groupedArtists) { artistName ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    searchQuery = artistName
                                                    searchFilter = SearchFilter.SONGS
                                                    isSearchSubmitted = true
                                                    manualSearchTrigger++
                                                }
                                                .padding(vertical = 8.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(50.dp)
                                                    .clip(CircleShape)
                                                    .background(CardDark),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Person,
                                                    contentDescription = artistName,
                                                    tint = SpotifyGreen,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = artistName,
                                                    color = Color.White,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Artist",
                                                    color = MutedText,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                }

                                items(searchResults) { song ->
                                    SpotifySongRow(
                                        song = song,
                                        isCurrent = currentSong?.url == song.url,
                                        isLiked = likedSongs.any { it.url == song.url },
                                        onClick = { playSong(song, searchResults) },
                                        onToggleLike = { toggleLike(song) },
                                        onOpenOptions = {
                                            showVolumeInOptions = false
                                            optionsSheetSong = song
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // ==================== LIBRARY TAB ====================
                AppTab.LIBRARY -> {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Library",
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { showCreatePlaylistDialog = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = "Create Playlist",
                                        tint = Color.White
                                    )
                                }
                                IconButton(onClick = { showProfileDialog = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.AccountCircle,
                                        contentDescription = "Google Account / Profile",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LibraryFilter.entries) { filter ->
                                val selected = libraryFilter == filter
                                FilterChip(
                                    selected = selected,
                                    onClick = { libraryFilter = filter },
                                    label = { Text(filter.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SpotifyGreen,
                                        selectedLabelColor = Color.Black,
                                        containerColor = CardDark,
                                        labelColor = Color.White
                                    ),
                                    border = null,
                                    shape = RoundedCornerShape(50)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        when (libraryFilter) {
                            LibraryFilter.LIKED -> {
                                if (likedSongs.isEmpty()) {
                                    EmptyStateText("Tap the + icon on any song to save it to Liked Songs.")
                                } else {
                                    LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(bottom = 140.dp)
                                    ) {
                                        items(likedSongs) { song ->
                                            SpotifySongRow(
                                                song = song,
                                                isCurrent = currentSong?.url == song.url,
                                                isLiked = true,
                                                onClick = { playSong(song, likedSongs) },
                                                onToggleLike = { toggleLike(song) },
                                                onOpenOptions = {
                                                    showVolumeInOptions = false
                                                    optionsSheetSong = song
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            LibraryFilter.PLAYLISTS -> {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(bottom = 140.dp)
                                ) {
                                    items(playlists) { playlist ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(SurfaceDark)
                                                .clickable {
                                                    if (playlist.songs.isNotEmpty()) {
                                                        playSong(playlist.songs.first(), playlist.songs)
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            "${playlist.name} is empty. Use the 3-dot menu on a song to add tracks!",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                                .padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(50.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(CardDark),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                                    contentDescription = null,
                                                    tint = SpotifyGreen
                                                )
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = playlist.name,
                                                    color = Color.White,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = "${playlist.songs.size} songs",
                                                    color = MutedText,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            LibraryFilter.TOP_100 -> {
                                val topSongs = playCounts.values
                                    .sortedByDescending { it.second }
                                    .take(100)
                                    .map { it.first }
                                if (topSongs.isEmpty()) {
                                    EmptyStateText("Play songs and your My Top 100 chart will build automatically!")
                                } else {
                                    LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(bottom = 140.dp)
                                    ) {
                                        items(topSongs) { song ->
                                            SpotifySongRow(
                                                song = song,
                                                isCurrent = currentSong?.url == song.url,
                                                isLiked = likedSongs.any { it.url == song.url },
                                                onClick = { playSong(song, topSongs) },
                                                onToggleLike = { toggleLike(song) },
                                                onOpenOptions = {
                                                    showVolumeInOptions = false
                                                    optionsSheetSong = song
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            LibraryFilter.DOWNLOADS -> {
                                if (downloadedSongs.isEmpty()) {
                                    EmptyStateText("Use the 3-dot menu on any song and tap Download to save it here.")
                                } else {
                                    LazyColumn(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        contentPadding = PaddingValues(bottom = 140.dp)
                                    ) {
                                        items(downloadedSongs) { song ->
                                            SpotifySongRow(
                                                song = song,
                                                isCurrent = currentSong?.url == song.url,
                                                isLiked = likedSongs.any { it.url == song.url },
                                                onClick = { playSong(song, downloadedSongs) },
                                                onToggleLike = { toggleLike(song) },
                                                onOpenOptions = {
                                                    showVolumeInOptions = false
                                                    optionsSheetSong = song
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==================== FLOATING MINI-PLAYER + SEMI-TRANSPARENT NAV BAR ====================
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x00121212),
                            Color(0xB8121212),
                            Color(0xE0121212),
                            Color(0xF2121212)
                        )
                    )
                )
        ) {
            currentSong?.let { song ->
                val progress = if (durationMs > 0L) {
                    (currentPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
                var barWidthPx by remember { mutableFloatStateOf(1f) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF3E2C1E))
                        .clickable { showFullPlayer = true }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = song.thumbnailUrl,
                            contentDescription = song.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF3A3A3A))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            Text(
                                text = if (isLoadingStream) "Loading..." else audioDeviceName,
                                color = if (isHeadphoneConnected) SpotifyGreen else Color(0xFFD6C8B8),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (isHeadphoneConnected) Icons.Filled.Headphones else Icons.Filled.Speaker,
                            contentDescription = "Audio Device",
                            tint = if (isHeadphoneConnected) SpotifyGreen else Color.White,
                            modifier = Modifier
                                .padding(horizontal = 6.dp)
                                .size(22.dp)
                        )
                        IconButton(
                            onClick = { toggleLike(song) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            val isLiked = likedSongs.any { it.url == song.url }
                            Icon(
                                imageVector = if (isLiked) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                                contentDescription = "Save to Liked",
                                tint = if (isLiked) SpotifyGreen else Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        if (isLoadingStream) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(26.dp)
                                    .padding(4.dp),
                                color = SpotifyGreen,
                                strokeWidth = 2.dp
                            )
                        } else {
                            IconButton(
                                onClick = {
                                    mediaController?.let {
                                        if (it.isPlaying) it.pause() else it.play()
                                    }
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }

                    // Draggable Playhead Progress Line at bottom of Mini-Player
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1).toFloat() }
                            .pointerInput(durationMs) {
                                detectTapGestures { offset ->
                                    if (durationMs > 0L) {
                                        val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                        val target = (frac * durationMs).toLong()
                                        currentPositionMs = target
                                        mediaController?.seekTo(target)
                                    }
                                }
                            }
                            .pointerInput(durationMs) {
                                detectHorizontalDragGestures { change, _ ->
                                    change.consume()
                                    if (durationMs > 0L) {
                                        val frac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                                        val target = (frac * durationMs).toLong()
                                        currentPositionMs = target
                                        mediaController?.seekTo(target)
                                    }
                                }
                            },
                        contentAlignment = Alignment.BottomStart
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(Color(0x55FFFFFF))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .height(3.dp)
                                .background(Color.White)
                        )
                    }
                }
            }

            // Darker Semi-Transparent Bottom Navigation Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .background(Color(0xCC121212))
                    .navigationBarsPadding(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                currentTab = tab
                                if (tab != AppTab.SEARCH) {
                                    isSearchActive = false
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = when (tab) {
                                AppTab.HOME -> Icons.Filled.Home
                                AppTab.SEARCH -> Icons.Filled.Search
                                AppTab.LIBRARY -> Icons.Filled.LibraryMusic
                            },
                            contentDescription = tab.label,
                            tint = if (selected) Color.White else Color(0xFF9E9E9E),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = tab.label,
                            color = if (selected) Color.White else Color(0xFF9E9E9E),
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }

    // ==================== FULL-SCREEN SPOTIFY-STYLE NOW PLAYING SHEET ====================
    if (showFullPlayer && currentSong != null) {
        val song = currentSong!!
        val isLiked = likedSongs.any { it.url == song.url }

        ModalBottomSheet(
            onDismissRequest = { showFullPlayer = false },
            containerColor = BgDark,
            dragHandle = null,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF3A3530), Color(0xFF181615), BgDark)
                        )
                    )
                    .padding(horizontal = 24.dp, vertical = 18.dp)
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = { showFullPlayer = false }) {
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = "Minimize",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "PLAYING FROM ${currentTab.label.uppercase()}",
                            color = MutedText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = song.artist,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // Top-right 3-dot icon removed as requested; keeping empty spacer to keep title centered
                    Spacer(modifier = Modifier.size(48.dp))
                }

                Spacer(modifier = Modifier.height(22.dp))

                AsyncImage(
                    model = song.thumbnailUrl,
                    contentDescription = song.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardDark)
                )

                Spacer(modifier = Modifier.height(26.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = song.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CardDark)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = song.artist,
                            color = MutedText,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { toggleLike(song) }) {
                        Icon(
                            imageVector = if (isLiked) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                            contentDescription = "Save to Liked",
                            tint = if (isLiked) SpotifyGreen else Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    // 3-dot menu inside full player -> opens Options WITH Per-App Volume Slider!
                    IconButton(onClick = {
                        showVolumeInOptions = true
                        optionsSheetSong = song
                    }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "Track options",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
                Slider(
                    value = currentPositionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                    onValueChange = { newPos ->
                        currentPositionMs = newPos.toLong()
                        mediaController?.seekTo(newPos.toLong())
                    },
                    valueRange = 0f..sliderMax,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color(0xFF555555)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatDuration(currentPositionMs / 1000L), color = MutedText, fontSize = 12.sp)
                    Text(formatDuration(durationMs / 1000L), color = MutedText, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { isShuffle = !isShuffle }) {
                        Icon(
                            imageVector = Icons.Filled.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (isShuffle) SpotifyGreen else Color.White
                        )
                    }
                    IconButton(onClick = { playPrevious() }) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            mediaController?.let {
                                if (it.isPlaying) it.pause() else it.play()
                            }
                        },
                        modifier = Modifier
                            .size(66.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                    ) {
                        if (isLoadingStream) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = Color.Black,
                                strokeWidth = 3.dp
                            )
                        } else {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.Black,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                    IconButton(onClick = { playNext() }) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "Next",
                            tint = Color.White,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                    IconButton(onClick = { isRepeat = !isRepeat }) {
                        Icon(
                            imageVector = Icons.Filled.Repeat,
                            contentDescription = "Repeat",
                            tint = if (isRepeat) SpotifyGreen else Color.White
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (isHeadphoneConnected) Icons.Filled.Headphones else Icons.Filled.Speaker,
                            contentDescription = "Audio Device",
                            tint = if (isHeadphoneConnected) SpotifyGreen else MutedText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = audioDeviceName,
                            color = if (isHeadphoneConnected) SpotifyGreen else MutedText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { shareSong(song) }) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = "Share",
                                tint = MutedText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(onClick = { showQueueSheet = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                                contentDescription = "Queue",
                                tint = MutedText,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // ==================== SPOTIFY-STYLE 3-DOT OPTIONS BOTTOM SHEET ====================
    optionsSheetSong?.let { song ->
        val isLiked = likedSongs.any { it.url == song.url }
        ModalBottomSheet(
            onDismissRequest = {
                optionsSheetSong = null
                showVolumeInOptions = false
            },
            containerColor = Color(0xFF1F1F1F)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = song.thumbnailUrl,
                        contentDescription = song.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CardDark)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = song.title,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = song.artist,
                            color = MutedText,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Per-App Music Volume Slider (ONLY shown when opened from the Full Music Player!)
                if (showVolumeInOptions) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Volume",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Slider(
                                value = appVolume,
                                onValueChange = { newVol ->
                                    appVolume = newVol
                                    mediaController?.volume = newVol
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFB8C4FF),
                                    activeTrackColor = Color(0xFFB8C4FF),
                                    inactiveTrackColor = Color(0xFF444444)
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "${(appVolume * 100).toInt()}%",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF333333), modifier = Modifier.padding(vertical = 8.dp))

                OptionSheetRow(Icons.Filled.Share, "Share") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    shareSong(song)
                }
                OptionSheetRow(
                    if (isLiked) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                    if (isLiked) "Remove from Liked Songs" else "Add to Liked Songs",
                    tint = if (isLiked) SpotifyGreen else Color.White
                ) {
                    toggleLike(song)
                    optionsSheetSong = null
                    showVolumeInOptions = false
                }
                OptionSheetRow(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to playlist") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    songForPlaylistDialog = song
                }
                OptionSheetRow(Icons.Filled.Download, "Download offline") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    markDownloaded(song)
                }
                OptionSheetRow(Icons.Filled.AddToQueue, "Add to Queue") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    addToQueue(song)
                }
                OptionSheetRow(Icons.AutoMirrored.Filled.QueueMusic, "Go to Queue") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    showQueueSheet = true
                }
                OptionSheetRow(Icons.Filled.Person, "Go to artist") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    searchQuery = song.artist
                    isSearchActive = true
                    isSearchSubmitted = true
                    searchFilter = SearchFilter.ARTISTS
                    manualSearchTrigger++
                    currentTab = AppTab.SEARCH
                    showFullPlayer = false
                }
                OptionSheetRow(Icons.Filled.Radio, "Go to song radio") {
                    optionsSheetSong = null
                    showVolumeInOptions = false
                    searchQuery = "${song.artist} mix"
                    searchFilter = SearchFilter.SONGS
                    isSearchActive = true
                    isSearchSubmitted = true
                    manualSearchTrigger++
                    currentTab = AppTab.SEARCH
                    showFullPlayer = false
                }
            }
        }
    }

    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            containerColor = Color(0xFF1F1F1F)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Current Queue",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                if (currentQueue.isEmpty()) {
                    Text("Queue is empty.", color = MutedText, modifier = Modifier.padding(bottom = 24.dp))
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(currentQueue) { song ->
                            SpotifySongRow(
                                song = song,
                                isCurrent = currentSong?.url == song.url,
                                isLiked = likedSongs.any { it.url == song.url },
                                onClick = {
                                    playSong(song, currentQueue)
                                    showQueueSheet = false
                                },
                                onToggleLike = { toggleLike(song) },
                                onOpenOptions = {
                                    showVolumeInOptions = false
                                    optionsSheetSong = song
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showProfileDialog) {
        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            containerColor = CardDark,
            title = { Text("Connect YouTube Account", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Sign in with Google OAuth (youtube.readonly) to auto-sync your YouTube playlists straight into your Library.",
                    color = MutedText,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showProfileDialog = false
                        Toast.makeText(
                            context,
                            "Google OAuth setup ready for the next step!",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen)
                ) {
                    Text("Sign in with Google", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showProfileDialog = false }) {
                    Text("Close", color = MutedText)
                }
            }
        )
    }

    songForPlaylistDialog?.let { targetSong ->
        AlertDialog(
            onDismissRequest = { songForPlaylistDialog = null },
            containerColor = CardDark,
            title = { Text("Add to Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { playlist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceDark)
                                .clickable {
                                    playlists = playlists.map {
                                        if (it.id == playlist.id && it.songs.none { s -> s.url == targetSong.url }) {
                                            it.copy(songs = it.songs + targetSong)
                                        } else it
                                    }
                                    Toast.makeText(context, "Added to ${playlist.name}", Toast.LENGTH_SHORT).show()
                                    songForPlaylistDialog = null
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = SpotifyGreen)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(playlist.name, color = Color.White)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { songForPlaylistDialog = null }) {
                    Text("Cancel", color = MutedText)
                }
            }
        )
    }

    if (showCreatePlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            containerColor = CardDark,
            title = { Text("New Playlist", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("Playlist name...", color = Color(0xFF9E9E9E)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpotifyGreen,
                        unfocusedBorderColor = Color(0xFF444444),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = newPlaylistName.trim()
                        if (name.isNotEmpty()) {
                            playlists = playlists + UserPlaylist(
                                id = System.currentTimeMillis().toString(),
                                name = name
                            )
                            newPlaylistName = ""
                            showCreatePlaylistDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen)
                ) {
                    Text("Create", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) {
                    Text("Cancel", color = MutedText)
                }
            }
        )
    }
}

@Composable
private fun OptionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal
        )
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        color = Color.White,
        fontSize = 19.sp,
        fontWeight = FontWeight.Bold
    )
}

@Composable
private fun EmptyStateText(message: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            color = MutedText,
            fontSize = 14.sp
        )
    }
}

@Composable
private fun SquareSongCard(
    song: SongItem,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(136.dp)
            .clickable { onClick() }
    ) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(136.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(CardDark)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = song.title,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = song.artist,
            color = MutedText,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SpotifySongRow(
    song: SongItem,
    isCurrent: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenOptions: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (isCurrent) CardDark else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.thumbnailUrl,
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(CardDark)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = if (isCurrent) SpotifyGreen else Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Song • ${song.artist}",
                color = MutedText,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(onClick = onOpenOptions) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = "More options",
                tint = MutedText,
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(onClick = onToggleLike) {
            Icon(
                imageVector = if (isLiked) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                contentDescription = if (isLiked) "Saved to Liked" else "Add to Liked",
                tint = if (isLiked) SpotifyGreen else MutedText,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

private fun formatDuration(seconds: Long): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return "%d:%02d".format(mins, secs)
}