package com.example.mymusic

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.media3.common.PlaybackException
import kotlinx.coroutines.Job
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SpotifyGreen = Color(0xFF1DB954)
private val BgDark = Color(0xFF121212)
private val SurfaceDark = Color(0xFF242424)
private val CardDark = Color(0xFF1E1E1E)
private val MutedText = Color(0xFFB3B3B3)

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        ImportRequest.receive(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        YouTubeMusicClient.restore(this)
        ChartSettings.restore(this)
        resetDownloadSyncOnNewInstall(this)
        if (savedInstanceState == null) ImportRequest.receive(intent)
        setContent {
            MyMusicTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = BgDark
                ) {
                    PerAccount { MusicPlayerApp() }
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
    MUSIC("Music")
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
    ALBUMS("Albums"),
    ARTISTS("Artists")
}

data class UserPlaylist(
    val id: String,
    val name: String,
    val songs: List<SongItem> = emptyList(),
    val cover: String? = null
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
    var libraryFilter by remember { mutableStateOf(LibraryFilter.PLAYLISTS) }
    var showEqualizer by remember { mutableStateOf(false) }
    if (showEqualizer) EqualizerDialog { showEqualizer = false }
    var searchFilter by remember { mutableStateOf(SearchFilter.ALL) }

    // Per-app music volume (independent from phone system volume!)
    var appVolume by remember { mutableFloatStateOf(settingsPrefs(context).getFloat("volume", 1f)) }
    LaunchedEffect(appVolume) { settingsPrefs(context).edit().putFloat("volume", appVolume).apply() }
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    LaunchUpdateCheck()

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
    var albumResults by remember { mutableStateOf(emptyList<SongItem>()) }
    var artistResults by remember { mutableStateOf(emptyList<ArtistItem>()) }
    val store = remember { LibraryStore(context.applicationContext) }
    var recentSearches by remember { mutableStateOf(store.searches()) }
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
    var likedSongs by remember { mutableStateOf(store.songs("liked")) }
    var downloadedSongs by remember { mutableStateOf(store.songs("downloads")) }
    var recentSongs by remember { mutableStateOf(store.songs("recent")) }
    var playCounts by remember { mutableStateOf(store.playCounts()) }
    var playlists by remember { mutableStateOf(store.playlists()) }

    LaunchedEffect(likedSongs) { store.saveSongs("liked", likedSongs) }
    LaunchedEffect(downloadedSongs) { store.saveSongs("downloads", downloadedSongs) }
    LaunchedEffect(recentSongs) { store.saveSongs("recent", recentSongs) }
    LaunchedEffect(playCounts) { store.savePlayCounts(playCounts) }
    LaunchedEffect(playlists) { store.savePlaylists(playlists) }
    val youtube = rememberYouTubeSync(store, playlists) { fetched ->
        playlists = applyYouTube(store, playlists, fetched, restoreDeleted = false)
    }
    SharedPlaylistUpdater(playlists)
    PlaylistImportHost(playlists) { imported ->
        playlists = applyYouTube(store, playlists, imported, restoreDeleted = true)
    }
    LaunchedEffect(recentSearches) { store.saveSearches(recentSearches) }

    // Dynamic genre-learning state
    var genreCounts by remember { mutableStateOf(
        playCounts.values.groupBy { detectGenre(it.first) }
            .mapValues { entry -> entry.value.sumOf { it.second } }
    ) }
    val topGenre = remember(genreCounts) {
        genreCounts.maxByOrNull { it.value }?.key ?: "trending"
    }

    // Home feed sections
    var homeForYouSongs by remember { mutableStateOf(store.songs("home_forYou")) }
    var homeChartsSongs by remember { mutableStateOf(store.songs("home_charts")) }
    var homeArtists by remember {
        mutableStateOf((homeForYouSongs + homeChartsSongs).map { it.artist }
            .filter { it.isNotBlank() && it != "Unknown Artist" }.distinct().take(10))
    }
    var homeAlbums by remember { mutableStateOf(store.songs("home_albums")) }
    var isLoadingHome by remember { mutableStateOf(false) }
    var homeGenre by remember { mutableStateOf(settingsPrefs(context).getString("genre", "").orEmpty()) }
    var homeRefresh by remember { mutableIntStateOf(0) }
    var showTopSongs by remember { mutableStateOf(false) }
    var openArtist by remember { mutableStateOf<String?>(null) }
    val homeList = androidx.compose.foundation.lazy.rememberLazyListState()

    // Player UI state
    var currentSong by remember { mutableStateOf<SongItem?>(null) }
    var isLoadingStream by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    SideEffect {
        NowPlaying.url = currentSong?.url
        NowPlaying.playing = isPlaying
    }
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

    // Real YouTube autocomplete suggestions while typing
    var searchSuggestions by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(150L)
        val online = try {
            YouTubeMusicClient.suggestions(q)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        searchSuggestions = (listOf(q) + online).distinct().take(5)
    }

    // Load Home feed based on BOTH topGenre AND selected Home filter chip
    LaunchedEffect(topGenre, homeFilter, homeRefresh, homeGenre) {
        isLoadingHome = true
        try {
            val (forYouQuery, chartsQuery, albumQuery) = when (homeFilter) {
                HomeFilter.ALL -> Triple(
                    if (topGenre == "trending") "global viral pop songs 2026 official audio" else "$topGenre hits 2026 english",
                    if (topGenre == "trending") "billboard hot 100 latest songs 2026" else "best $topGenre 2026 global",
                    if (topGenre == "trending") "new pop album 2026 english" else "$topGenre 2026"
                )
                HomeFilter.MUSIC -> Triple(
                    "new music releases 2026 official audio",
                    "top 50 global songs 2026",
                    "new pop hip hop albums 2026"
                )
            }

            val picked = homeGenre // empty = adapt to listening
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val taste = if (picked.isEmpty()) tasteQueries(recentSongs, playCounts) else emptyList()
            // Both rows load at the same time.
            // A picked genre never falls back to the general pop lists
            val (forYou, charts) = coroutineScope {
                val chartsJob = async {
                    when {
                        picked.isNotEmpty() -> topOfGenres(pickedGenres(picked))
                        else -> (if (taste.isEmpty()) currentCharts() else tasteMix(taste))
                            .ifEmpty { YouTubeMusicClient.search(chartsQuery) }
                    }
                }
                val first = when {
                    picked.isNotEmpty() -> genreMix(picked) { "new $it" }
                    else -> newMusicForYou(recentSongs, playCounts)
                        .ifEmpty { YouTubeMusicClient.search(forYouQuery) }
                }
                // Show and save this row without waiting for the other one
                if (first.isNotEmpty()) {
                    homeForYouSongs = first.take(10)
                    if (homeFilter == HomeFilter.ALL) store.saveSongs("home_forYou", homeForYouSongs)
                }
                // Keep the chart order as it is
                first to chartsJob.await().ifEmpty { first }
            }
            val newForYou = forYou.ifEmpty { charts }.take(10)
            if (newForYou.isNotEmpty()) homeForYouSongs = newForYou
            if (charts.isNotEmpty()) homeChartsSongs = charts.take(10)
            val artists = (forYou + charts)
                .map { it.artist }
                .filter { it.isNotBlank() && it != "Unknown Artist" }
                .distinct()
                .take(10)
            if (artists.isNotEmpty()) homeArtists = artists
            if (homeFilter == HomeFilter.ALL) {
                store.saveSongs("home_forYou", homeForYouSongs)
                store.saveSongs("home_charts", homeChartsSongs)
            }

            val albums = YouTubeMusicClient.albums(
                when {
                    picked.isNotEmpty() -> "${pickedGenres(picked).random()} $year"
                    taste.isNotEmpty() -> taste.first()
                    else -> albumQuery
                }
            )

            if (albums.isNotEmpty()) {
                homeAlbums = albums.take(8)
                if (homeFilter == HomeFilter.ALL) store.saveSongs("home_albums", homeAlbums)
            }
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
            albumResults = emptyList()
            artistResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        delay(if (manualSearchTrigger > 0) 30L else 300L)
        isSearching = true
        errorMessage = null
        // Keep the current list on screen while typing; drop only the other tabs' results
        if (searchFilter != SearchFilter.ALL && searchFilter != SearchFilter.SONGS) searchResults = emptyList()
        if (searchFilter != SearchFilter.ALBUMS) albumResults = emptyList()
        if (searchFilter != SearchFilter.ARTISTS) artistResults = emptyList()
        try {
            when (searchFilter) {
                SearchFilter.ALL -> {
                    searchResults = YouTubeMusicClient.search(q)
                    // Extra versions only for a finished search, not on every keystroke
                    if (isSearchSubmitted) {
                        searchResults = (searchResults + YouTubeMusicClient.versions(q)).distinctBy { it.url }
                    }
                }
                SearchFilter.SONGS -> {
                    searchResults = YouTubeMusicClient.search(q)
                    if (isSearchSubmitted) {
                        searchResults = (searchResults + YouTubeMusicClient.versions(q)).distinctBy { it.url }
                    }
                }
                SearchFilter.ALBUMS -> albumResults = YouTubeMusicClient.albums(q)
                SearchFilter.ARTISTS -> artistResults = YouTubeMusicClient.artists(q)
            }
            if (searchResults.isEmpty() && albumResults.isEmpty() && artistResults.isEmpty()) {
                errorMessage = "No results for \"$q\""
            }
            if (isSearchSubmitted && q.length >= 2) {
                if (!settingsPrefs(context).getBoolean("private", false)) recentSearches = (listOf(q) + recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(8)
            }
        } catch (_: CancellationException) {
        } catch (e: Exception) {
            errorMessage = if (e is java.io.IOException) "Can't connect. Check your internet." else "YouTube Music didn't respond. Try again."
        } finally {
            isSearching = false
        }
    }

    val focusManager = LocalFocusManager.current
    var playJob by remember { mutableStateOf<Job?>(null) }
    var autoplayJob by remember { mutableStateOf<Job?>(null) }

    fun SongItem.toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(url)
        .setUri(url) // PlaybackService turns this into the audio stream
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(thumbnailUrl?.toUri())
                .build()
        )
        .build()

    fun recordPlay(song: SongItem) {
        if (settingsPrefs(context).getBoolean("private", false)) return
        store.addHistory(song)
        recentSongs = (listOf(song) + recentSongs.filterNot { it.url == song.url }).take(20)
        playCounts = playCounts + (song.url to (song to (playCounts[song.url]?.second ?: 0) + 1))
        val genre = detectGenre(song)
        genreCounts = genreCounts + (genre to (genreCounts[genre] ?: 0) + 1)
    }

    // Spotify-style autoplay: top up the queue when the last track starts
    // A queue made only of downloaded songs loops and never adds online songs
    fun isOfflineQueue(queue: List<SongItem>) =
        queue.isNotEmpty() && queue.all { Downloads.file(context, it.url).exists() }

    fun autoplayIfLast(song: SongItem) {
        if (isOfflineQueue(currentQueue)) return
        if (!settingsPrefs(context).getBoolean("autoplay", true)) return
        val controller = mediaController ?: return
        if (controller.currentMediaItemIndex < controller.mediaItemCount - 1) return
        if (song.durationSeconds > 600) return // not for podcasts or audiobooks
        autoplayJob?.cancel()
        autoplayJob = scope.launch {
            try {
                val more = YouTubeMusicClient.search("${song.artist} songs")
                    .filter { s -> s.durationSeconds in 60L..600L && currentQueue.none { it.url == s.url } }
                    .take(10)
                currentQueue = currentQueue + more
                controller.addMediaItems(more.map { it.toMediaItem() })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun playSong(song: SongItem, queue: List<SongItem>) {
        val controller = mediaController
        if (controller == null) {
            errorMessage = "Player service is still starting, try again in a second."
            return
        }
        focusManager.clearFocus()
        playJob?.cancel()
        autoplayJob?.cancel()
        playJob = scope.launch {
            // The current song keeps playing while the new one loads
            if (controller.isPlaying) {
                val notice = launch {
                    delay(800L)
                    Toast.makeText(context, "Loading ${song.title}...", Toast.LENGTH_SHORT).show()
                }
                try {
                    // After 20 s, switch anyway so any error gets shown
                    withTimeoutOrNull(20_000L) { AudioCache.ready(context, song.url) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                } finally {
                    notice.cancel()
                }
            }
            ensureActive() // another song was tapped while this one was loading
            if (controller.isPlaying) {
                PlaybackService.fadeOut()
                delay(150L)
            }
            val onDownloads = currentTab == AppTab.LIBRARY && openPlaylistId == "_downloads" &&
                    Downloads.file(context, song.url).exists()
            val list = if (onDownloads) queue.filter { Downloads.file(context, it.url).exists() } else queue
            val index = list.indexOfFirst { it.url == song.url }.coerceAtLeast(0)
            currentQueue = list
            currentIndex = index
            currentSong = song
            currentPositionMs = 0L
            durationMs = song.durationSeconds * 1000L
            errorMessage = null
            recordPlay(song)

            PlaybackService.cancelFadeOut()
            controller.repeatMode = when {
                isRepeat -> Player.REPEAT_MODE_ONE
                isOfflineQueue(list) -> Player.REPEAT_MODE_ALL
                else -> Player.REPEAT_MODE_OFF
            }
            controller.setMediaItems(list.map { it.toMediaItem() }, index, 0L)
            controller.prepare()
            controller.play()
            autoplayIfLast(song)
        }
    }

    fun playAlbum(album: SongItem) {
        scope.launch {
            try {
                val tracks = YouTubeMusicClient.albumTracks(album)
                if (tracks.isEmpty()) throw IllegalStateException("No playable tracks")
                isShuffle = false
                playSong(tracks.first(), tracks)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn't open that album", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun playNext() {
        val controller = mediaController ?: return
        if (controller.hasNextMediaItem()) controller.seekToNextMediaItem()
        else if (controller.mediaItemCount > 0) controller.seekTo(0, 0L)
    }

    fun playPrevious() {
        val controller = mediaController ?: return
        if (controller.currentPosition > 3000L || !controller.hasPreviousMediaItem()) controller.seekTo(0L)
        else controller.seekToPreviousMediaItem()
    }

    fun toggleLike(song: SongItem) {
        likedSongs = if (likedSongs.any { it.url == song.url }) {
            likedSongs.filterNot { it.url == song.url }
        } else {
            listOf(song) + likedSongs
        }
    }

    fun addToQueue(song: SongItem) {
        val controller = mediaController ?: return
        // Play it right after the current song
        val index = (controller.currentMediaItemIndex + 1).coerceAtMost(controller.mediaItemCount)
        controller.addMediaItem(index, song.toMediaItem())
        currentQueue = currentQueue.toMutableList().apply { add(index.coerceAtMost(size), song) }
        Toast.makeText(context, "Added to Queue: ${song.title}", Toast.LENGTH_SHORT).show()
    }

    fun queueAll(songs: List<SongItem>) {
        val controller = mediaController ?: return
        val index = (controller.currentMediaItemIndex + 1).coerceAtMost(controller.mediaItemCount)
        controller.addMediaItems(index, songs.map { it.toMediaItem() })
        currentQueue = currentQueue.toMutableList().apply { addAll(index.coerceAtMost(size), songs) }
        Toast.makeText(context, "Added ${songs.size} to Queue", Toast.LENGTH_SHORT).show()
    }

    fun likeAll(songs: List<SongItem>) {
        val have = likedSongs.mapTo(HashSet()) { it.url }
        val new = songs.filter { it.url !in have }
        likedSongs = new + likedSongs
        val skipped = songs.size - new.size
        Toast.makeText(context, "Added ${new.size} to Liked Songs" +
                if (skipped > 0) " • $skipped already there" else "", Toast.LENGTH_SHORT).show()
    }

    fun downloadAll(songs: List<SongItem>) {
        val new = songs.filterNot { Downloads.file(context, it.url).exists() }
        downloadedSongs = (downloadedSongs + songs).distinctBy { it.url }
        new.forEach { Downloads.start(context, it) }
        val skipped = songs.size - new.size
        Toast.makeText(context, "Downloading ${new.size}" +
                if (skipped > 0) " • $skipped already downloaded" else "", Toast.LENGTH_SHORT).show()
    }

    fun removeFrom(source: String, songs: List<SongItem>) {
        val urls = songs.mapTo(HashSet()) { it.url }
        when (source) {
            "_liked" -> likedSongs = likedSongs.filterNot { it.url in urls }
            "_downloads" -> {
                downloadedSongs.filter { it.url in urls }.forEach {
                    Downloads.file(context, it.url).delete()
                    Downloads.progress.remove(it.url)
                    forgetDownload(context, it)
                }
                downloadedSongs = downloadedSongs.filterNot { it.url in urls }
            }
            else -> playlists = playlists.map { p ->
                if (p.id == source) p.copy(songs = p.songs.filterNot { it.url in urls }) else p
            }
        }
    }

    fun addAllTo(target: UserPlaylist, songs: List<SongItem>, moveFrom: String?) {
        if (playlists.none { it.id == target.id }) playlists = playlists + target
        var added = 0
        playlists = playlists.map { p ->
            if (p.id != target.id) p else {
                val have = p.songs.mapTo(HashSet()) { it.url }
                val new = songs.filter { it.url !in have }
                added = new.size
                p.copy(songs = p.songs + new)
            }
        }
        if (moveFrom != null) removeFrom(moveFrom, songs)
        val skipped = songs.size - added
        val done = if (moveFrom != null) "Moved ${songs.size}" else "Copied $added"
        Toast.makeText(context, "$done to ${target.name}" +
                if (skipped > 0) " • $skipped already there" else "", Toast.LENGTH_SHORT).show()
    }

    // [onPage] is false for the queue and Recents, which have nothing to remove from
    @Composable
    fun SelectedSongsBar(onPage: Boolean) {
        val source = openPlaylistId?.takeIf {
            onPage && currentTab == AppTab.LIBRARY && openArtist == null && it != "_top"
        }
        val sourceName = when (source) {
            null -> null
            "_liked" -> "Liked Songs"
            "_downloads" -> "Downloads"
            else -> playlists.firstOrNull { it.id == source }?.name
        }
        SelectionBar(
            playlists = playlists,
            source = source,
            sourceName = sourceName,
            canMove = sourceName != null && source != "_downloads",
            onQueue = { queueAll(it) },
            onLike = { likeAll(it) },
            onDownload = { downloadAll(it) },
            onAddTo = { target, songs, move -> addAllTo(target, songs, if (move) source else null) },
            onRemove = { songs -> source?.let { removeFrom(it, songs) } }
        )
    }

    // Leaving a page ends the selection
    LaunchedEffect(currentTab, openPlaylistId, openArtist, showTopSongs, searchQuery, searchFilter,
        libraryFilter, showQueueSheet, homeRefresh, homeGenre) {
        Selection.clear()
    }

    fun shareSong(song: SongItem) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, "Listen to ${song.title} by ${song.artist}: ${song.url}")
            type = "text/plain"
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share Song"))
    }

    fun markDownloaded(song: SongItem) {
        if (downloadedSongs.none { it.url == song.url }) downloadedSongs = listOf(song) + downloadedSongs
        Downloads.start(context, song)
        Toast.makeText(context, "Check Library > Download for progress", Toast.LENGTH_SHORT).show()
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

            // Also catches the service switching players during a crossfade
            override fun onEvents(player: Player, events: Player.Events) {
                val id = player.currentMediaItem?.mediaId ?: return
                if (id == currentSong?.url) return
                val song = currentQueue.firstOrNull { it.url == id } ?: return
                currentSong = song
                currentIndex = player.currentMediaItemIndex
                recordPlay(song)
                autoplayIfLast(song)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isLoadingStream = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) errorMessage = null
            }

            override fun onPlayerError(error: PlaybackException) {
                isLoadingStream = false
                errorMessage = "Playback failed: ${error.cause?.message ?: error.message}"
            }
        }

        controllerFuture.addListener(
            {
                val controller = controllerFuture.get()
                controller.addListener(listener)
                isPlaying = controller.isPlaying
                mediaController = controller

                // Restore the UI if music was already playing
                val queue = List(controller.mediaItemCount) { i ->
                    val item = controller.getMediaItemAt(i)
                    SongItem(
                        item.mediaMetadata.title?.toString().orEmpty(),
                        item.mediaMetadata.artist?.toString().orEmpty(),
                        item.mediaId,
                        item.mediaMetadata.artworkUri?.toString(),
                        0L
                    )
                }
                if (queue.isEmpty()) {
                    // Fresh start: bring back the last song, paused where it was
                    val saved = store.songs("queue")
                    val index = saved.indexOfFirst { it.url == store.lastUrl() }
                    if (index >= 0) {
                        val position = store.lastPosition()
                        currentQueue = saved
                        currentIndex = index
                        currentSong = saved[index]
                        currentPositionMs = position
                        durationMs = saved[index].durationSeconds * 1000L
                        controller.setMediaItems(saved.map { it.toMediaItem() }, index, position)
                        controller.prepare()
                    }
                } else {
                    currentQueue = queue
                    currentIndex = controller.currentMediaItemIndex
                    currentSong = queue.getOrNull(currentIndex)
                    isShuffle = controller.isPlaying && controller.shuffleModeEnabled
                    isRepeat = controller.repeatMode == Player.REPEAT_MODE_ONE
                }
            },
            ContextCompat.getMainExecutor(context)
        )

        onDispose {
            mediaController?.removeListener(listener)
            MediaController.releaseFuture(controllerFuture)
            mediaController = null
        }
    }

    LaunchedEffect(mediaController, isShuffle, isRepeat, currentQueue) {
        mediaController?.shuffleModeEnabled = isShuffle
        mediaController?.repeatMode = when {
            isRepeat -> Player.REPEAT_MODE_ONE
            isOfflineQueue(currentQueue) -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
    }

    // Back closes the player, then search, then returns to Home
    BackHandler(enabled = showFullPlayer || isSearchActive || currentTab != AppTab.HOME) {
        when {
            showFullPlayer -> showFullPlayer = false
            isSearchActive -> { isSearchActive = false; isSearchSubmitted = false; searchQuery = "" }
            else -> currentTab = AppTab.HOME
        }
    }

    LaunchedEffect(currentQueue) {
        if (currentQueue.isNotEmpty()) store.saveSongs("queue", currentQueue)
    }

    BackHandler(enabled = openPlaylistId != null && currentTab == AppTab.LIBRARY && !showFullPlayer) {
        openPlaylistId = null
    }

    LaunchedEffect(isPlaying, currentSong, isLoadingStream) {
        var savedAt = 0L
        while (true) {
            if (!isLoadingStream) {
                mediaController?.let { controller ->
                    currentPositionMs = controller.currentPosition.coerceAtLeast(0L)
                    val d = controller.duration
                    durationMs = if (d > 0) d else (currentSong?.durationSeconds ?: 0L) * 1000L
                }
            }
            val url = currentSong?.url
            if (url != null && mediaController?.currentMediaItem?.mediaId == url) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (!isPlaying || now - savedAt >= 5000L) {
                    store.savePosition(url, currentPositionMs)
                    savedAt = now
                }
            }
            delay(400L)
        }
    }

    // The mini player and nav bar float over the pages, which show through them
    val density = androidx.compose.ui.platform.LocalDensity.current
    var barHeight by remember { mutableStateOf(0.dp) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        CompositionLocalProvider(LocalBarHeight provides barHeight) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                Box {
                    // Every page change fades and slides in. The page leaving keeps its own content.
                    AnimatedContent(
                        targetState = currentTab to openPlaylistId.takeIf { currentTab == AppTab.LIBRARY },
                        transitionSpec = {
                            (fadeIn(tween(250, delayMillis = 60)) + slideInHorizontally(tween(300)) { it / 12 }) togetherWith
                                    fadeOut(tween(100))
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "page"
                    ) { (shownTab, shownId) ->
                        Column(Modifier.fillMaxSize()) {
                            val openPlaylist = playlists.firstOrNull { it.id == shownId }
                            val special = shownId?.takeIf { it.startsWith("_") }
                            if (special != null && shownTab == AppTab.LIBRARY) {
                                val list = when (special) {
                                    "_liked" -> likedSongs
                                    "_top" -> playCounts.values.sortedByDescending { it.second }.take(100).map { it.first }
                                    else -> downloadedSongs
                                }
                                CollectionScreen(
                                    title = when (special) {
                                        "_liked" -> "Liked Songs"
                                        "_top" -> "My Top 100"
                                        else -> "Downloads"
                                    },
                                    songs = list,
                                    downloads = special == "_downloads",
                                    currentUrl = currentSong?.url,
                                    leftInSongMs = { (durationMs - currentPositionMs).coerceAtLeast(0L) },
                                    onBack = { openPlaylistId = null },
                                    onPlay = { song, queue ->
                                        isShuffle = false
                                        playSong(song, queue)
                                    },
                                    onShuffle = {
                                        isShuffle = true
                                        playSong(list.random(), list)
                                    },
                                    onOptions = { optionsSheetSong = it },
                                    onDelete = { song ->
                                        if (special == "_downloads") forgetDownload(context, song)
                                        downloadedSongs = downloadedSongs.filterNot { it.url == song.url }
                                    },
                                    onAdd = if (special == "_top") null else ({ currentTab = AppTab.SEARCH }),
                                    onReorder = when (special) {
                                        "_liked" -> ({ new: List<SongItem> -> likedSongs = new })
                                        "_downloads" -> ({ new: List<SongItem> -> downloadedSongs = new })
                                        else -> null
                                    },
                                    onTogglePlay = {
                                        mediaController?.let { if (it.isPlaying) it.pause() else { it.prepare(); it.play() } }
                                    },
                                    onDownloadAll = {
                                        downloadedSongs = (downloadedSongs + list).distinctBy { it.url }
                                        list.forEach { Downloads.start(context, it) }
                                    },
                                    onRestore = { missing ->
                                        downloadedSongs = (downloadedSongs + missing).distinctBy { it.url }
                                        missing.forEach { Downloads.start(context, it) }
                                    }
                                )
                            } else if (openPlaylist != null && shownTab == AppTab.LIBRARY) PlaylistDetail(
                                playlist = openPlaylist,
                                onBack = { openPlaylistId = null },
                                onPlay = { song, queue ->
                                    isShuffle = false
                                    playSong(song, queue)
                                },
                                onShuffle = {
                                    isShuffle = true
                                    playSong(openPlaylist.songs.random(), openPlaylist.songs)
                                },
                                onAddSongs = {
                                    currentTab = AppTab.SEARCH
                                    Toast.makeText(context, "Use a song's ⋮ menu to add it", Toast.LENGTH_LONG).show()
                                },
                                onAdd = { song ->
                                    playlists = playlists.map { if (it.id == openPlaylist.id) it.copy(songs = it.songs + song) else it }
                                },
                                onOptions = { optionsSheetSong = it },
                                onChange = { new -> playlists = playlists.map { if (it.id == new.id) new else it } },
                                onDelete = {
                                    playlists = playlists.filterNot { it.id == openPlaylist.id }
                                    openPlaylistId = null
                                },
                                onDuplicate = {
                                    val copy = openPlaylist.copy(id = "copy_${System.currentTimeMillis()}", name = "${openPlaylist.name} (copy)")
                                    playlists = playlists + copy
                                    openPlaylistId = copy.id
                                },
                                onQueueAll = {
                                    mediaController?.let { c ->
                                        c.addMediaItems(openPlaylist.songs.map { it.toMediaItem() })
                                        currentQueue = currentQueue + openPlaylist.songs
                                        Toast.makeText(context, "Added to Queue", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            ) else when (shownTab) {
                                // ==================== HOME TAB ====================
                                AppTab.HOME -> if (showTopSongs) {
                                    val picked = pickedGenres(homeGenre)
                                    TopSongsScreen(
                                        title = genreTitle(homeGenre)?.let { "Top $it" } ?: "Top Songs",
                                        genres = picked.ifEmpty { listOf("songs") },
                                        onBack = { showTopSongs = false }
                                    ) { song, queue ->
                                        SpotifySongRow(
                                            song = song,
                                            isCurrent = currentSong?.url == song.url,
                                            isLiked = likedSongs.any { it.url == song.url },
                                            onClick = { playSong(song, queue) },
                                            onToggleLike = { toggleLike(song) },
                                            onOpenOptions = {
                                                showVolumeInOptions = false
                                                optionsSheetSong = song
                                            }
                                        )
                                    }
                                } else {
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
                                                ProfileAvatar()
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // Spotify-style Home Filter Bar: All | Music | Podcasts | Audiobooks
                                        var showTogether by remember { mutableStateOf(false) }
                                        LazyRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            items(HomeFilter.entries) { filter ->
                                                val selected = homeFilter == filter
                                                Box(
                                                    modifier = Modifier
                                                        .height(36.dp)
                                                        .clip(RoundedCornerShape(50))
                                                        .background(if (selected) SpotifyGreen else SurfaceDark)
                                                        .clickable { homeFilter = filter }
                                                        .padding(horizontal = 16.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = filter.label,
                                                        color = if (selected) Color.Black else Color.White,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                            }
                                            item {
                                                Box(
                                                    modifier = Modifier
                                                        .height(36.dp)
                                                        .clip(RoundedCornerShape(50))
                                                        // Green while you're in a room
                                                        .background(if (ListenTogetherManager.instance.roomCode != null) SpotifyGreen else SurfaceDark)
                                                        .clickable { showTogether = true }
                                                        .padding(horizontal = 16.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = "Listen Together",
                                                        color = if (ListenTogetherManager.instance.roomCode != null) Color.Black else Color.White,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                        if (showTogether) ListenTogetherDialog { showTogether = false }

                                        if (isLoadingHome && homeChartsSongs.isEmpty()) {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 8.dp),
                                                color = SpotifyGreen
                                            )
                                        }

                                        LazyColumn(
                                            state = homeList,
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.spacedBy(18.dp),
                                            contentPadding = PaddingValues(top = 14.dp, bottom = 16.dp + LocalBarHeight.current)
                                        ) {
                                            if (homeFilter == HomeFilter.ALL || homeFilter == HomeFilter.MUSIC) item {
                                                GenrePicker(homeGenre) { genre ->
                                                    homeGenre = genre
                                                    settingsPrefs(context).edit().putString("genre", genre).apply()
                                                }
                                            }
                                            item {
                                                SectionTitle(
                                                    title = when (homeFilter) {
                                                        HomeFilter.ALL -> genreTitle(homeGenre)?.let { "$it for you" } ?: "Made for you"
                                                        HomeFilter.MUSIC -> "Trending Music"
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
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Box(Modifier.weight(1f)) {
                                                        SectionTitle(
                                                            title = genreTitle(homeGenre)?.let { "Top $it" } ?: if (playCounts.isEmpty()) "Top Charts & Popular" else "Based On Your Listening"
                                                        )
                                                    }
                                                    if (homeFilter == HomeFilter.ALL || homeFilter == HomeFilter.MUSIC) {
                                                        TextButton(onClick = { showTopSongs = true }) {
                                                            Text("See all", color = SpotifyGreen)
                                                        }
                                                    }
                                                }
                                                Spacer(modifier = Modifier.height(8.dp))
                                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (homeChartsSongs.isEmpty() && !isLoadingHome) {
                                                        Text("Couldn't load songs. Tap Home to try again.",
                                                            color = MutedText, fontSize = 13.sp)
                                                    }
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
                                                        title = "Popular Artists"
                                                    )
                                                    Spacer(modifier = Modifier.height(8.dp))
                                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                        items(homeArtists) { artist ->
                                                            Column(
                                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                                modifier = Modifier
                                                                    .width(80.dp)
                                                                    .clickable { openArtist = artistName(artist) }
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(68.dp)
                                                                        .clip(CircleShape)
                                                                        .background(CardDark),
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    ArtistImage(artist)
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
                                                    SectionTitle(title = "Albums")
                                                    Spacer(modifier = Modifier.height(8.dp))
                                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                        items(homeAlbums) { album ->
                                                            SquareSongCard(
                                                                song = album,
                                                                selectable = false,
                                                                onClick = { playAlbum(album) }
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
                                                    ProfileAvatar()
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

                                            BrowseScreen(
                                                plays = playCounts,
                                                onSearch = { query ->
                                                    searchQuery = query
                                                    isSearchActive = true
                                                    isSearchSubmitted = true
                                                    manualSearchTrigger++
                                                },
                                                onPlay = { song, queue -> playSong(song, queue) },
                                                onOpenTop = {
                                                    currentTab = AppTab.LIBRARY
                                                    openPlaylistId = "_top"
                                                }
                                            )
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
                                                    var field by remember {
                                                        mutableStateOf(TextFieldValue(searchQuery, TextRange(searchQuery.length)))
                                                    }
                                                    // Text set by a suggestion or recent search: cursor goes to the end
                                                    if (field.text != searchQuery) {
                                                        field = TextFieldValue(searchQuery, TextRange(searchQuery.length))
                                                    }
                                                    BasicTextField(
                                                        value = field,
                                                        onValueChange = {
                                                            field = it
                                                            if (it.text != searchQuery) {
                                                                searchQuery = it.text
                                                                isSearchSubmitted = false
                                                            }
                                                        },
                                                        singleLine = true,
                                                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                                                        cursorBrush = SolidColor(SpotifyGreen),
                                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                                        keyboardActions = KeyboardActions(onSearch = {
                                                            focusManager.clearFocus()
                                                            val q = searchQuery.trim()
                                                            if (q.isNotEmpty()) {
                                                                if (!settingsPrefs(context).getBoolean("private", false)) recentSearches = (listOf(q) + recentSearches.filterNot { it.equals(q, ignoreCase = true) }).take(8)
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
                                                            .height(36.dp)
                                                            .clip(RoundedCornerShape(50))
                                                            .background(if (selected) SpotifyGreen else SurfaceDark)
                                                            .clickable {
                                                                searchFilter = filter
                                                                isSearchSubmitted = true
                                                                manualSearchTrigger++
                                                            }
                                                            .padding(horizontal = 16.dp),
                                                        contentAlignment = Alignment.Center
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
                                                color = MutedText,
                                                fontSize = 13.sp,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                            )
                                        }

                                        SelectableList(searchResults)
                                        LazyColumn(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxWidth(),
                                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 16.dp + LocalBarHeight.current),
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
                                                                    focusManager.clearFocus()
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
                                                                modifier = Modifier
                                                                    .clickable {
                                                                        searchQuery = "$suggestion "
                                                                        isSearchSubmitted = false
                                                                    }
                                                                    .padding(8.dp)
                                                                    .size(18.dp)
                                                            )
                                                        }
                                                    }
                                                }

                                                items(artistResults) { artist ->
                                                    MediaRow(artist.name, "Artist", artist.thumbnailUrl, CircleShape) {
                                                        focusManager.clearFocus()
                                                        openArtist = artist.name
                                                    }
                                                }

                                                items(albumResults) { album ->
                                                    MediaRow(album.title, "Album • ${album.artist}", album.thumbnailUrl,
                                                        RoundedCornerShape(4.dp)) { playAlbum(album) }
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
                                                    ProfileAvatar()
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            LibraryFilter.entries.forEach { filter ->
                                                val selected = libraryFilter == filter
                                                val tint = if (selected) Color.Black else Color.White
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(72.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(if (selected) SpotifyGreen else CardDark)
                                                        .clickable {
                                                            when (filter) {
                                                                LibraryFilter.LIKED -> openPlaylistId = "_liked"
                                                                LibraryFilter.TOP_100 -> openPlaylistId = "_top"
                                                                LibraryFilter.DOWNLOADS -> openPlaylistId = "_downloads"
                                                                LibraryFilter.PLAYLISTS -> libraryFilter = filter
                                                            }
                                                        },
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center
                                                ) {
                                                    Icon(
                                                        imageVector = when {
                                                            filter.name.startsWith("LIKE") -> Icons.Filled.Favorite
                                                            filter.name.startsWith("PLAY") -> Icons.Filled.LibraryMusic
                                                            filter.name.startsWith("DOWN") -> Icons.Filled.Download
                                                            else -> Icons.Filled.BarChart
                                                        },
                                                        contentDescription = null,
                                                        tint = tint
                                                    )
                                                    Text(filter.label, color = tint, fontSize = 11.sp, maxLines = 1)
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(12.dp))

                                        when (libraryFilter) {
                                            LibraryFilter.LIKED -> {}

                                            LibraryFilter.PLAYLISTS -> {
                                                PullToRefreshBox(
                                                    isRefreshing = youtube.running,
                                                    onRefresh = youtube.now,
                                                    modifier = Modifier.fillMaxSize()
                                                ) {
                                                    LazyColumn(
                                                        modifier = Modifier.fillMaxSize(),
                                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                                        contentPadding = PaddingValues(bottom = 16.dp + LocalBarHeight.current)
                                                    ) {
                                                        items(playlists) { playlist ->
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable { openPlaylistId = playlist.id }
                                                                    .padding(vertical = 4.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                PlaylistCover(playlist.songs, 64.dp, playlist.cover)
                                                                Spacer(modifier = Modifier.width(12.dp))
                                                                Column {
                                                                    Text(playlist.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                                                    Text("Playlist • ${playlist.songs.size} songs", color = MutedText, fontSize = 12.sp)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            LibraryFilter.TOP_100 -> {}

                                            LibraryFilter.DOWNLOADS -> {}
                                        }
                                    }
                                }
                            }
                        }
                    }

                    openArtist?.let { name ->
                        Surface(Modifier.fillMaxSize(), color = BgDark) {
                            key(name) {
                                ArtistScreen(
                                    name = name,
                                    onBack = { openArtist = null },
                                    onPlay = { song, queue -> isShuffle = false; playSong(song, queue) },
                                    onShuffle = { list -> isShuffle = true; playSong(list.random(), list) },
                                    onOptions = { showVolumeInOptions = false; optionsSheetSong = it }
                                )
                            }
                        }
                    }
                }
            }
        }

        // ==================== FLOATING MINI-PLAYER + SEE-THROUGH NAV BAR ====================
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { barHeight = with(density) { it.height.toDp() } }
                .background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color(0xCC121212), Color(0xF2121212))))
        ) {
            SelectedSongsBar(onPage = true)
            currentSong?.let { song ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(rememberCoverColor(song.thumbnailUrl))
                        .clickable { showFullPlayer = true }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = song.thumbnailUrl,
                            contentDescription = song.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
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
                                color = if (isHeadphoneConnected) SpotifyGreen else MutedText,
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
                                        if (it.isPlaying) it.pause() else { it.prepare(); it.play() }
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

                    MiniProgress(
                        positionMs = { currentPositionMs },
                        durationMs = durationMs,
                        isPlaying = isPlaying,
                        onSeek = { target ->
                            currentPositionMs = target
                            mediaController?.seekTo(target)
                        }
                    )
                }
            }

            // Bottom navigation bar. The system inset goes outside the fixed height.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // A tap between the icons must not reach the song behind
                    .pointerInput(Unit) { detectTapGestures { } }
                    .navigationBarsPadding()
                    .height(50.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                openArtist = null
                                if (tab == AppTab.HOME) {
                                    // Back to the top with fresh songs
                                    showTopSongs = false
                                    homeFilter = HomeFilter.ALL
                                    homeRefresh++
                                    scope.launch { homeList.scrollToItem(0) }
                                }
                                if (tab == AppTab.LIBRARY) {
                                    if (openPlaylistId != null) openPlaylistId = null
                                    else libraryFilter = LibraryFilter.PLAYLISTS
                                }
                                currentTab = tab
                                if (tab != AppTab.SEARCH) {
                                    isSearchActive = false
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = when (tab) {
                                AppTab.HOME -> Icons.Filled.Home
                                AppTab.SEARCH -> Icons.Filled.Search
                                AppTab.LIBRARY -> Icons.Filled.LibraryMusic
                            },
                            contentDescription = tab.label,
                            tint = if (selected) Color.White else Color(0xFF8A8A8A),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = tab.label,
                            color = if (selected) Color.White else Color(0xFF8A8A8A),
                            fontSize = 11.sp,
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

        val playerSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var showLyrics by remember { mutableStateOf(false) }
        val playerScroll = rememberScrollState()
        // The player fills the screen, leaving room for just the lyrics title
        val playerHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 100).dp
        fun goToArtist() {
            scope.launch { playerSheet.hide() }.invokeOnCompletion {
                showFullPlayer = false
                openArtist = artistName(song.artist)
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showFullPlayer = false },
            containerColor = BgDark,
            dragHandle = null,
            sheetState = playerSheet
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF3A3530), Color(0xFF181615), BgDark)
                        )
                    )
                    .verticalScroll(playerScroll)
                    .padding(horizontal = 24.dp, vertical = 18.dp)
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(Modifier.heightIn(min = playerHeight), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(onClick = {
                            scope.launch { playerSheet.hide() }.invokeOnCompletion { showFullPlayer = false }
                        }) {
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
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { goToArtist() }
                            )
                        }
                        // Top-right 3-dot icon removed as requested; keeping empty spacer to keep title centered
                        Spacer(modifier = Modifier.size(48.dp))
                    }

                    Spacer(modifier = Modifier.weight(1f))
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

                    Spacer(modifier = Modifier.weight(1f))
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
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { goToArtist() }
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
                                    if (it.isPlaying) it.pause() else { it.prepare(); it.play() }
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
                LyricsCard(
                    song = song,
                    durationMs = durationMs,
                    position = { mediaController?.currentPosition ?: 0L },
                    onSeek = { mediaController?.seekTo(it) },
                    full = showLyrics,
                    onFull = { showLyrics = it },
                    onReveal = { scope.launch { playerScroll.animateScrollTo(playerScroll.maxValue) } },
                    isPlaying = isPlaying,
                    onTogglePlay = {
                        mediaController?.let { if (it.isPlaying) it.pause() else { it.prepare(); it.play() } }
                    },
                    onShare = { shareSong(song) }
                )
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
                                    // PlaybackService applies the saved volume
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

                if (showVolumeInOptions) OptionSheetRow(Icons.Filled.Equalizer, "Equalizer") {
                    optionsSheetSong = null
                    showEqualizer = true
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
                    showFullPlayer = false
                    openArtist = artistName(song.artist)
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
                    SelectableList(currentQueue)
                    SelectedSongsBar(onPage = false)
                }
            }
        }
    }

    WelcomeScreen(showProfileDialog) { imported ->
        playlists = applyYouTube(store, playlists, imported, restoreDeleted = true)
    }

    if (showProfileDialog) CompositionLocalProvider(LocalSelectionBar provides { SelectedSongsBar(onPage = false) }) {
        ProfileMenu(
            plays = playCounts,
            likedCount = likedSongs.size,
            onClearSearches = { recentSearches = emptyList() },
            onClearRecent = { recentSongs = emptyList() },
            onImport = { imported ->
                playlists = applyYouTube(store, playlists, imported, restoreDeleted = true)
            },
            onDismiss = { showProfileDialog = false },
            playlists = playlists,
            recent = recentSongs,
            onPlay = { playSong(it, recentSongs) },
            onPlayFrom = { song, queue -> playSong(song, queue) },
            onSavePlaylist = { playlists = playlists + it },
            onOpenPlaylist = { id ->
                currentTab = AppTab.LIBRARY
                libraryFilter = LibraryFilter.PLAYLISTS
                openPlaylistId = id
                showProfileDialog = false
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
private fun MediaRow(title: String, subtitle: String, art: String?, shape: Shape, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp).clip(shape).background(CardDark))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = MutedText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The draggable line under the mini-player. It is its own function, and reads the position
 * while drawing, so playback no longer redraws the whole app.
 */
@Composable
private fun MiniProgress(
    positionMs: () -> Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit
) {
    val progress = animateFloatAsState(
        targetValue = if (durationMs > 0L) (positionMs().toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(if (isPlaying) 400 else 0, easing = LinearEasing),
        label = "progress"
    )
    fun seek(x: Float, width: Int) {
        if (durationMs > 0L && width > 0) onSeek(((x / width).coerceIn(0f, 1f) * durationMs).toLong())
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .pointerInput(durationMs) { detectTapGestures { seek(it.x, size.width) } }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    seek(change.position.x, size.width)
                }
            }
            .drawBehind {
                val line = 3.dp.toPx()
                val top = Offset(0f, size.height - line)
                drawRect(Color(0x55FFFFFF), top, Size(size.width, line))
                drawRect(Color.White, top, Size(size.width * progress.value, line))
            }
    )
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
    selectable: Boolean = true,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(180.dp)
            .then(if (selectable) Modifier.songClick(song, onClick) else Modifier.clickable { onClick() })
    ) {
        Box {
            AsyncImage(
                model = song.thumbnailUrl,
                contentDescription = song.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(180.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CardDark)
            )
            if (selectable && Selection.active) SelectionMark(
                song, Modifier.align(Alignment.TopEnd).background(Color(0x99000000), CircleShape))
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = song.title,
            color = Color.White,
            fontSize = 15.sp,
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
            .songClick(song, onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = song.thumbnailUrl?.replace("=w544-h544", "=w160-h160"),
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(CardDark)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (song.url == NowPlaying.url) NowBars()
                Text(
                    text = song.title,
                    color = if (isCurrent) SpotifyGreen else Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Song • ${song.artist}",
                color = MutedText,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (Selection.active) SelectionMark(song) else {
            IconButton(onClick = onToggleLike) {
                Icon(
                    imageVector = if (isLiked) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                    contentDescription = if (isLiked) "Saved to Liked" else "Add to Liked",
                    tint = if (isLiked) SpotifyGreen else MutedText,
                    modifier = Modifier.size(22.dp)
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
        }
    }
}

private fun formatDuration(seconds: Long): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return "%d:%02d".format(mins, secs)
}