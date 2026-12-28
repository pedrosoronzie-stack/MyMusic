package com.example.mymusic

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS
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
    val verified: Boolean = false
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
            }.awaitAll()
        // Take turns, so every kind of version shows near the top
        val longest = lists.maxOfOrNull { it.size } ?: 0
        (0 until longest).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinctBy { it.url }
    }

    /** Official music videos (YouTube Music). */
    suspend fun musicVideos(query: String): List<SongItem> = tracks(query, MUSIC_VIDEOS)

    /** Albums. The url is a playlist: open it with [albumTracks]. */
    suspend fun albums(query: String): List<SongItem> = withContext(Dispatchers.IO) {
        musicOr(
            music = { items(query, MUSIC_ALBUMS).toAlbums() },
            backup = { items("$query album", "playlists").toAlbums().filter { albumWords.containsMatchIn(it.title) } }
        )
    }

    suspend fun artists(query: String): List<ArtistItem> = withContext(Dispatchers.IO) {
        musicOr(
            music = { items(query, MUSIC_ARTISTS).filterIsInstance<ChannelInfoItem>().map { it.toArtist() } },
            backup = {
                items(query, "channels").filterIsInstance<ChannelInfoItem>()
                    .filter { it.isVerified || it.name.endsWith(" - Topic") }
                    .map { it.toArtist() }
            }
        )
    }

    private fun List<InfoItem>.toAlbums() = filterIsInstance<PlaylistInfoItem>().map {
        SongItem(it.name, it.uploaderName ?: "Unknown Artist", it.url, art(it.thumbnails.lastOrNull()?.url), 0L)
    }

    private fun ChannelInfoItem.toArtist() =
        ArtistItem(name.removeSuffix(" - Topic"), art(thumbnails.lastOrNull()?.url), subscriberCount, isVerified)

    /** An artist's songs, most viewed first. */
    suspend fun artistSongs(name: String): List<SongItem> = withContext(Dispatchers.IO) {
        init()
        val results = coroutineScope {
            listOf(name, "$name songs", "$name official").map { query ->
                async {
                    try {
                        val search = ServiceList.YouTube.getSearchExtractor(query, listOf("videos"), "")
                        search.fetchPage()
                        var page = search.initialPage
                        val found = page.items.toMutableList()
                        repeat(2) {
                            if (page.hasNextPage()) {
                                page = search.getPage(page.nextPage)
                                found += page.items
                            }
                        }
                        Result.success(found.filterIsInstance<StreamInfoItem>())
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
        fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
        val wanted = plain(name)
        results.flatMap { it.getOrDefault(emptyList()) }
            .filter {
                it.duration in 60L..600L && !otherWords.containsMatchIn(it.name) && !listWords.containsMatchIn(it.name) &&
                        (plain(it.uploaderName.orEmpty()).contains(wanted) || plain(it.name).contains(wanted))
            }
            .map { it.toSong() }
            .sortedByDescending { it.views }
            // The same song is uploaded many times: keep the most viewed copy
            .distinctBy { song ->
                plain(song.title.replace(Regex("\\(.*?\\)|\\[.*?\\]"), "")).replace(wanted, "").ifEmpty { song.url }
            }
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

    /**
     * Regular YouTube search, not limited to music. Only for the Podcasts and Audiobooks tabs,
     * which YouTube Music's song filters can't serve.
     */
    suspend fun spokenWord(query: String): List<SongItem> = withContext(Dispatchers.IO) {
        init()
        val extractor = ServiceList.YouTube.getSearchExtractor(query)
        extractor.fetchPage()
        extractor.initialPage.items.filterIsInstance<StreamInfoItem>().map { it.toSong() }
    }

    private suspend fun tracks(query: String, filter: String): List<SongItem> = withContext(Dispatchers.IO) {
        musicOr(
            music = { items(query, filter).filterIsInstance<StreamInfoItem>().map { it.toSong() } },
            backup = {
                // Songs already cover what the backup can find, so videos add nothing
                if (filter == MUSIC_VIDEOS) emptyList()
                else items(query, "videos").filterIsInstance<StreamInfoItem>()
                    .filter { looksLikeMusic(it) }.map { it.toSong() }
            }
        )
    }

    @Volatile private var musicBlockedUntil = 0L

    // YouTube Music sometimes answers with a web page instead of results.
    // Use regular YouTube then, and leave YouTube Music alone for 10 minutes.
    private fun <T> musicOr(music: () -> T, backup: () -> T): T {
        if (System.currentTimeMillis() < musicBlockedUntil) return backup()
        return try {
            music()
        } catch (e: Exception) {
            Log.w("FreeFy", "YouTube Music search failed, using regular search", e)
            val result = backup()
            musicBlockedUntil = System.currentTimeMillis() + 10 * 60_000
            result
        }
    }

    private val listWords = Regex("top \\d+|ranking|quiz|guess|compilation|playlist|tier list", RegexOption.IGNORE_CASE)

    /** A genre search read page by page. Call [more] until [finished]. */
    class SongPages(private val query: String) {
        private var extractor: SearchExtractor? = null
        private var nextPage: Page? = null
        var finished = false
            private set

        suspend fun more(): List<SongItem> = withContext(Dispatchers.IO) {
            val current = extractor
            val page = if (current == null) open() else current.getPage(nextPage!!)
            nextPage = page.nextPage
            finished = !page.hasNextPage()
            // The search already names a genre, so only drop what clearly isn't one song
            page.items.filterIsInstance<StreamInfoItem>()
                .filter { it.duration in 60L..600L && !otherWords.containsMatchIn(it.name) && !listWords.containsMatchIn(it.name) }
                .map { with(YouTubeMusicClient) { it.toSong() } }
        }

        private fun open(): InfoItemsPage<InfoItem> {
            YouTubeMusicClient.init()
            fun start(filter: String): InfoItemsPage<InfoItem> {
                val search = ServiceList.YouTube.getSearchExtractor(query, listOf(filter), "")
                search.fetchPage()
                extractor = search
                return search.initialPage
            }
            return YouTubeMusicClient.musicOr(music = { start(MUSIC_SONGS) }, backup = { start("videos") })
        }
    }

    private val musicWords = Regex(
        "official.{0,20}(video|audio|mv)|lyric|visuali[sz]er|\\bm/?v\\b|remix|slowed|reverb|sped ?up|nightcore|mashup|acoustic|instrumental|karaoke|\\bcover\\b|\\bversion\\b|lo-?fi|phonk|funkot| - ",
        RegexOption.IGNORE_CASE
    )
    private val otherWords = Regex(
        "vlog|tutorial|podcast|gameplay|reaction|review|recipe|how to|episode|interview|trailer",
        RegexOption.IGNORE_CASE
    )
    private val albumWords = Regex("album|songs|hits|mix|\\bEP\\b", RegexOption.IGNORE_CASE)

    // Regular search has no category, so judge by length, channel and title
    private fun looksLikeMusic(item: StreamInfoItem): Boolean {
        val channel = item.uploaderName.orEmpty()
        return item.duration in 60L..600L && !otherWords.containsMatchIn(item.name) &&
                (channel.endsWith(" - Topic") || channel.endsWith("VEVO", ignoreCase = true) ||
                        item.isUploaderVerified || musicWords.containsMatchIn(item.name))
    }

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

    suspend fun getAudioStreamUrl(videoUrl: String): String? = withContext(Dispatchers.IO) {
        init()
        val streamExtractor: StreamExtractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
        streamExtractor.fetchPage()

        // Pick the highest bitrate audio-only stream (m4a / webm / opus)
        val bestAudio = streamExtractor.audioStreams
            .filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
            .let { list ->
                if (dataSaver) list.filter { it.averageBitrate > 0 }.minByOrNull { it.averageBitrate } ?: list.firstOrNull() else list.maxByOrNull { it.averageBitrate }
            }

        bestAudio?.content
    }
}