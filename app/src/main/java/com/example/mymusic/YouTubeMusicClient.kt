package com.example.mymusic

import android.util.Log
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class SongItem(
    val title: String,
    val artist: String,
    val url: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long,
    val uploadedAt: Long = 0,
    val views: Long = 0
)

data class ArtistItem(
    val name: String,
    val thumbnailUrl: String?,
    val subscribers: Long = 0,
    val verified: Boolean = false,
    val url: String = ""
)

object YouTubeMusicClient {

    private var isInitialized = false

    @Synchronized
    fun init() {
        if (!isInitialized) {
            NewPipe.init(NewPipeDownloader.getInstance())
            isInitialized = true
        }
    }

    /** Songs only (YouTube Music). Vlogs, gaming clips and tutorials never come back. */
    suspend fun search(query: String): List<SongItem> = tracks(query, MUSIC_SONGS)

    /** Other versions of a song: lyrics, slowed, remix, sped up, cover... */
    suspend fun versions(query: String): List<SongItem> = coroutineScope {
        val words = query.lowercase().split(" ").filter { it.isNotBlank() }
        val lists = listOf("lyrics", "slowed", "remix", "sped up", "cover", "official")
            .filterNot { query.contains(it, ignoreCase = true) }
            .map { kind ->
                async {
                    try {
                        // Only keep results that are really about what was typed
                        search("$query $kind").filter { song ->
                            words.all { "${song.title} ${song.artist}".lowercase().contains(it) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll() + listOf(releases(query, words))
        // Take turns, so every kind of version shows near the top
        val longest = lists.maxOfOrNull { it.size } ?: 0
        (0 until longest).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinctBy { it.url }
    }

    /** Official uploads that YouTube Music doesn't list as songs, such as label releases. */
    private suspend fun releases(query: String, words: List<String>): List<SongItem> = withContext(Dispatchers.IO) {
        try {
            val videos = items(query, "videos").filterIsInstance<StreamInfoItem>()

            // 1. Channels we know by name: no extra request per video
            val trusted = videos.filter { isSong(it) && trustedChannel(it.uploaderName.orEmpty()) }

            // 2. Artist and label channels we don't know by name (TheFatRat, Alan Walker...): a verified
            //    channel, an "Artist - Title" name and a song length. YouTube's own Music category then
            //    decides. At most a handful are checked, and every answer is remembered.
            val unknown = videos.filter {
                it !in trusted && it.isUploaderVerified && it.duration in 90L..600L &&
                        artistTitle.containsMatchIn(it.name) &&
                        !otherWords.containsMatchIn(it.name) && !listWords.containsMatchIn(it.name)
            }.take(6)
            val confirmed = onlyMusic(unknown.map { it.toSong() }).map { it.url }.toSet()

            (trusted + unknown.filter { it.toSong().url in confirmed })
                .map { it.toSong() }
                .filter { song -> words.all { "${song.title} ${song.artist}".lowercase().contains(it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    // Whole channel name must match. Add a label here and its uploads show up in search.
    private val labelChannel = Regex(
        "NoCopyrightSounds|NCS.*|Trap Nation.*|Trap City.*|Chill Nation.*|Bass Nation.*|Monstercat.*|Proximity|" +
                "MrSuicideSheep|TheFatRat|Majestic Casual|Selected\\.?|Ultra Music|Spinnin'? Records.*|" +
                "Armada Music|Mad Decent|UKF.*|Liquicity|Sony Music.*|Universal Music.*|Warner Music.*",
        RegexOption.IGNORE_CASE
    )

    /** "Artist - Title", with a normal, en or em dash. */
    private val artistTitle = Regex("^.{2,60}\\s[-\u2013\u2014]\\s.{2,}")

    private fun trustedChannel(name: String) = musicChannel.containsMatchIn(name) || labelChannel.matches(name)
    private val categories = ConcurrentHashMap<String, Boolean>()
    private val lookups = Executors.newFixedThreadPool(6)

    /** Keeps only uploads in YouTube's Music category. A failed lookup hides the video. */
    private fun onlyMusic(songs: List<SongItem>): List<SongItem> {
        init()
        val checks = songs.map { song ->
            Callable {
                categories[song.url] ?: runCatching {
                    val video = ServiceList.YouTube.getStreamExtractor(song.url)
                    video.fetchPage()
                    (video.category == "Music").also { categories[song.url] = it }
                }.getOrDefault(false)
            }
        }
        val done = lookups.invokeAll(checks, 10, TimeUnit.SECONDS)
        return songs.filterIndexed { i, _ -> !done[i].isCancelled && done[i].get() }
    }

    /** A channel's own uploads (its Videos tab, so no Shorts), page by page. */
    class ChannelUploads(private val channel: ArtistItem) {
        private var tab: ChannelTabExtractor? = null
        private var nextPage: Page? = null
        var finished = false
            private set

        suspend fun more(): List<SongItem> = withContext(Dispatchers.IO) {
            YouTubeMusicClient.init()
            val current = tab
            val page = if (current == null) {
                val extractor = ServiceList.YouTube.getChannelExtractor(channel.url)
                extractor.fetchPage()
                val videos = extractor.tabs.firstOrNull { ChannelTabs.VIDEOS in it.contentFilters }
                if (videos == null) {
                    finished = true
                    return@withContext emptyList()
                }
                val opened = ServiceList.YouTube.getChannelTabExtractor(videos)
                opened.fetchPage()
                tab = opened
                opened.initialPage
            } else current.getPage(nextPage!!)
            nextPage = page.nextPage
            finished = !page.hasNextPage()
            with(YouTubeMusicClient) {
                val songs = page.items.filterIsInstance<StreamInfoItem>()
                    .filter { it.duration in 60L..720L && !otherWords.containsMatchIn(it.name) && !listWords.containsMatchIn(it.name) }
                    .map { it.toSong().copy(artist = channel.name) }
                if (labelChannel.matches(channel.name)) songs else onlyMusic(songs)
            }
        }
    }

    /** Albums. The url is a playlist: open it with [albumTracks]. */
    suspend fun albums(query: String): List<SongItem> = withContext(Dispatchers.IO) {
        music(request = { items(query, MUSIC_ALBUMS).toAlbums() })
    }

    suspend fun artists(query: String): List<ArtistItem> = withContext(Dispatchers.IO) {
        music(
            request = { items(query, MUSIC_ARTISTS).filterIsInstance<ChannelInfoItem>().map { it.toArtist() } },
            backup = {
                items(query, "channels").filterIsInstance<ChannelInfoItem>()
                    .filter { musicChannel.containsMatchIn(it.name) || labelChannel.matches(it.name) }
                    .map { it.toArtist() }
            }
        )
    }

    private fun List<InfoItem>.toAlbums() = filterIsInstance<PlaylistInfoItem>().map {
        SongItem(it.name, it.uploaderName ?: "Unknown Artist", it.url, art(it.thumbnails.lastOrNull()?.url), 0L)
    }

    private fun ChannelInfoItem.toArtist() =
        ArtistItem(name.removeSuffix(" - Topic"), art(thumbnails.lastOrNull()?.url), subscriberCount, isVerified,
            url.replace("music.youtube.com", "www.youtube.com"))

    /** An artist's songs, using the same music-only search as everything else. */
    private val artistCache = ConcurrentHashMap<String, List<SongItem>>()

    suspend fun artistSongs(name: String, onPartial: (List<SongItem>) -> Unit = {}): List<SongItem> {
        artistCache[name]?.let { return it }
        fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
        val wanted = plain(name)
        fun pick(found: List<SongItem>) = found
            .filter {
                it.durationSeconds in 60L..600L && !otherWords.containsMatchIn(it.title) && !listWords.containsMatchIn(it.title) &&
                        (plain(it.artist).contains(wanted) || plain(it.title).contains(wanted))
            }
            .sortedByDescending { it.views }
            // The same song is uploaded many times: keep the most viewed copy
            .distinctBy { song ->
                plain(song.title.replace(Regex("\\(.*?\\)|\\[.*?\\]"), "")).replace(wanted, "").ifEmpty { song.url }
            }
        val soFar = mutableListOf<SongItem>()
        val results = coroutineScope {
            listOf(name, "$name songs", "$name official").map { query ->
                async {
                    try {
                        val found = search(query)
                        // Show each search's songs as soon as it finishes
                        withContext(Dispatchers.Main) {
                            soFar += found
                            onPartial(pick(soFar))
                        }
                        Result.success(found)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }.awaitAll()
        }
        // Only report an error if every search failed
        if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        return pick(results.flatMap { it.getOrDefault(emptyList()) })
            .also { if (it.isNotEmpty() && results.all { r -> r.isSuccess }) artistCache[name] = it }
    }

    suspend fun albumTracks(album: SongItem): List<SongItem> = withContext(Dispatchers.IO) {
        init()
        val extractor = ServiceList.YouTube.getPlaylistExtractor(album.url)
        extractor.fetchPage()
        extractor.initialPage.items.filterIsInstance<StreamInfoItem>().map {
            val song = it.toSong()
            // Album tracks often come without an artist name or square art of their own
            song.copy(
                artist = if (song.artist == "Unknown Artist") album.artist else song.artist,
                thumbnailUrl = album.thumbnailUrl ?: song.thumbnailUrl
            )
        }
    }

    private suspend fun tracks(query: String, filter: String): List<SongItem> = withContext(Dispatchers.IO) {
        music(
            request = { items(query, filter).filterIsInstance<StreamInfoItem>().map { it.toSong() } },
            backup = {
                // Search exactly what was typed, so edits and remixes show up.
                // Only ask a second time if that finds few songs.
                fun songs(text: String) =
                    items(text, "videos").filterIsInstance<StreamInfoItem>().filter { isSong(it) }
                val first = songs(query)
                val all = if (first.size >= 8) first else first + songs("$query official audio")
                all.map { it.toSong() }.distinctBy { it.url }
            }
        )
    }

    @Volatile private var musicBlockedUntil = 0L
    private var blockPrefs: android.content.SharedPreferences? = null

    /** Remembers between app starts that YouTube Music was failing, so it isn't waited for again. */
    fun restore(context: android.content.Context) {
        blockPrefs = context.getSharedPreferences("search", android.content.Context.MODE_PRIVATE)
        musicBlockedUntil = blockPrefs?.getLong("blockedUntil", 0L) ?: 0L
    }

    // YouTube Music is used first. If it fails, use regular YouTube but keep only
    // results that are clearly songs, and leave YouTube Music alone for an hour.
    private fun <T> music(request: () -> T, backup: (() -> T)? = null): T {
        if (backup != null && System.currentTimeMillis() < musicBlockedUntil) return backup()
        return try {
            request()
        } catch (e: Exception) {
            Log.w("FreeFy", "YouTube Music search failed", e)
            if (backup == null) throw e
            val result = backup()
            musicBlockedUntil = System.currentTimeMillis() + 60 * 60_000
            blockPrefs?.edit()?.putLong("blockedUntil", musicBlockedUntil)?.apply()
            result
        }
    }

    // Regular search has no music category, so require a music channel or a music title.
    // A verified channel alone is not enough: cooking and vlog channels are verified too.
    private val musicChannel = Regex("( - Topic|VEVO|Official( YouTube)?( Channel)?)$", RegexOption.IGNORE_CASE)
    private val songTitle = Regex(
        "official.{0,20}(video|audio|mv|lyric)|lyrics?\\b|visuali[sz]er|\\bm/?v\\b|remix|slowed|reverb|sped ?up|" +
                "nightcore|mashup|acoustic|instrumental|karaoke|\\bcover\\b|lo-?fi|phonk|funkot|8d audio|bass ?boosted",
        RegexOption.IGNORE_CASE
    )

    private fun isSong(item: StreamInfoItem) =
        item.duration in 60L..720L && !otherWords.containsMatchIn(item.name) && !listWords.containsMatchIn(item.name) &&
                (musicChannel.containsMatchIn(item.uploaderName.orEmpty()) || labelChannel.matches(item.uploaderName.orEmpty()) || songTitle.containsMatchIn(item.name) ||
                        // Record labels' automatic uploads say this in their description
                        item.shortDescription.orEmpty().startsWith("Provided to YouTube by"))

    private val listWords = Regex("top \\d+|ranking|quiz|guess|compilation|playlist|tier list", RegexOption.IGNORE_CASE)

    /** A genre search read page by page. Call [more] until [finished]. */
    class SongPages(private val query: String) {
        private var extractor: SearchExtractor? = null
        private var nextPage: Page? = null
        private var usingBackup = false
        var finished = false
            private set

        suspend fun more(): List<SongItem> = withContext(Dispatchers.IO) {
            val current = extractor
            val page = if (current == null) open() else current.getPage(nextPage!!)
            nextPage = page.nextPage
            finished = !page.hasNextPage()
            // The search already names a genre, so only drop what clearly isn't one song
            page.items.filterIsInstance<StreamInfoItem>()
                .filter {
                    if (usingBackup) with(YouTubeMusicClient) { isSong(it) }
                    else it.duration in 60L..600L
                }
                .map { with(YouTubeMusicClient) { it.toSong() } }
        }

        private fun open(): InfoItemsPage<InfoItem> {
            YouTubeMusicClient.init()
            fun start(text: String, filter: String): InfoItemsPage<InfoItem> {
                val search = ServiceList.YouTube.getSearchExtractor(text, listOf(filter), "")
                search.fetchPage()
                extractor = search
                return search.initialPage
            }
            return YouTubeMusicClient.music(
                request = { start(query, MUSIC_SONGS).also { usingBackup = false } },
                backup = { start("$query official audio", "videos").also { usingBackup = true } }
            )
        }
    }

    private val otherWords = Regex(
        "vlog|#shorts|unboxing|let'?s play|tutorial|podcast|gameplay|reaction|review|recipe|how to|episode|interview|trailer",
        RegexOption.IGNORE_CASE
    )
    private fun items(query: String, filter: String): List<InfoItem> {
        init()
        val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(filter), "")
        extractor.fetchPage()
        return extractor.initialPage.items
    }

    private fun StreamInfoItem.toSong() = SongItem(
        title = name,
        artist = uploaderName?.removeSuffix(" - Topic") ?: "Unknown Artist",
        url = url.replace("music.youtube.com", "www.youtube.com"),
        thumbnailUrl = art(thumbnails.lastOrNull()?.url),
        durationSeconds = duration,
        views = viewCount.coerceAtLeast(0)
    )

    // YouTube Music sends tiny covers (60-120px); the same address can serve a sharp one
    private fun art(url: String?) =
        url?.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")?.replace(Regex("=s\\d+"), "=s800")

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        init()
        ServiceList.YouTube.suggestionExtractor.suggestionList(query)
    }

    @Volatile var dataSaver = false

    // ---------------------------------------------------------------------------------------
    // Audio links. Looking one up costs a few round trips to YouTube, so a link is kept in memory
    // until shortly before YouTube's own expiry, and one lookup is shared by everyone asking.
    // ---------------------------------------------------------------------------------------

    private class CachedStream(val url: String, val expiresAt: Long)

    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val resolving = ConcurrentHashMap<String, Deferred<String?>>()
    private val resolveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchSlots = Semaphore(2)

    // A link is treated as expired this long before YouTube says so, so a long song never starts on a dying link
    private const val EXPIRY_MARGIN_MS = 15 * 60_000L
    private const val FALLBACK_LIFETIME_MS = 30 * 60_000L

    /** A still-valid link from memory, or null. Never touches the network. */
    fun cachedAudioStreamUrl(videoUrl: String): String? =
        streamCache[videoUrl]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.url

    /** Drop one link (for example after YouTube rejected it). */
    fun forgetStream(videoUrl: String) {
        streamCache.remove(videoUrl)
    }

    /** Drop every link (for example when the audio quality setting changes). */
    fun clearStreamCache() {
        streamCache.clear()
    }

    suspend fun getAudioStreamUrl(videoUrl: String): String? {
        cachedAudioStreamUrl(videoUrl)?.let { return it }

        // Playing a song and prefetching it at the same moment share one lookup
        val mine = resolveScope.async(start = CoroutineStart.LAZY) { resolveAudioStream(videoUrl) }
        val running = resolving.putIfAbsent(videoUrl, mine)
        if (running != null) {
            mine.cancel()
            return running.await()
        }
        mine.invokeOnCompletion { resolving.remove(videoUrl, mine) }
        mine.start()
        // If the caller gives up (the user skipped), the lookup still finishes and fills the cache
        return mine.await()
    }

    private fun resolveAudioStream(videoUrl: String): String? {
        init()
        val started = System.nanoTime()
        val extractor: StreamExtractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
        extractor.fetchPage()
        val fetched = System.nanoTime()

        val stream = pickAudio(extractor.audioStreams) ?: return null
        val url = stream.content
        streamCache[videoUrl] = CachedStream(url, expiryOf(url))
        Log.d(
            "FreeFy",
            "Link ready in ${(fetched - started) / 1_000_000} ms (itag ${stream.itag}, ${stream.averageBitrate} bps): $videoUrl"
        )
        return url
    }

    /** Audio-only streams. Opus (itag 251) first, M4A (itag 140) as the fallback, then the best bitrate. */
    private fun pickAudio(streams: List<AudioStream>): AudioStream? {
        val playable = streams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        if (dataSaver) {
            return playable.filter { it.averageBitrate > 0 }.minByOrNull { it.averageBitrate } ?: playable.firstOrNull()
        }
        return playable.firstOrNull { it.itag == 251 }
            ?: playable.firstOrNull { it.itag == 140 }
            ?: playable.maxByOrNull { it.averageBitrate }
    }

    /** YouTube puts the expiry (seconds since 1970) in the link itself. */
    private fun expiryOf(url: String): Long {
        val expire = url.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull()
        return if (expire != null) expire * 1000 - EXPIRY_MARGIN_MS
        else System.currentTimeMillis() + FALLBACK_LIFETIME_MS
    }

    /** Looks these songs up in the background, two at a time, so tapping one starts faster. Never throws. */
    fun prefetch(urls: List<String>) {
        urls.filter { cachedAudioStreamUrl(it) == null && !resolving.containsKey(it) }.forEach { url ->
            resolveScope.launch {
                prefetchSlots.withPermit {
                    try {
                        getAudioStreamUrl(url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    /** The first few songs of a list, skipping ones already saved on the phone. */
    fun prefetchTop(context: android.content.Context, songs: List<SongItem>, count: Int = 3) {
        prefetch(songs.map { it.url }.filter { !Downloads.file(context, it).exists() }.take(count))
    }
}