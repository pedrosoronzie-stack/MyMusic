package com.example.mymusic

import kotlinx.coroutines.runInterruptible
import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.File
import java.io.IOException

/**
 * How a song's bytes reach the player:
 *
 *   saved on the phone?  -> play the file
 *   otherwise            -> disk cache -> (only on a miss) find the real link -> shared OkHttp
 *
 * The cache is keyed by the YouTube page address, never by the audio link (which changes and expires),
 * and it sits ABOVE the link lookup. A replayed song is served from disk without asking YouTube anything.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object AudioCache {
    private const val MAX_BYTES = 256L * 1024 * 1024   // about 60 songs; the oldest are dropped first
    private const val WARM_BYTES = 1_000_000L          // about the first 60 s of audio
    private const val DESKTOP_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    private var cache: SimpleCache? = null
    private var cached: CacheDataSource.Factory? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmSlots = Semaphore(1)

    // One SimpleCache per process: a second one on the same folder would throw
    @Synchronized
    private fun cache(app: Context): SimpleCache = cache ?: SimpleCache(
        File(app.cacheDir, "audio_cache"),
        LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(app)
    ).also { cache = it }

    // Quality is part of the key, so a data-saver copy is never played once data saver is off
    private fun keyFor(page: String) = "$page#${if (YouTubeMusicClient.dataSaver) "low" else "hq"}"

    // audio link -> the YouTube page it came from (see resolveReportedUri below)
    private val pageOf = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Turns a YouTube page address into the real audio link, only when the bytes aren't on disk. */
    private fun resolver(app: Context) = object : ResolvingDataSource.Resolver {
        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
            val page = dataSpec.uri.toString()
            if ("youtube.com" !in page && "youtu.be" !in page) return dataSpec
            val stream = try {
                runBlocking { YouTubeMusicClient.getAudioStreamUrl(page) }
            } catch (e: Exception) {
                throw IOException("Couldn't load this track: ${e.message}", e)
            } ?: throw IOException("Track unavailable or age-restricted")
            noteFormat(app, page, stream)
            if (pageOf.size > 200) pageOf.clear()
            pageOf[stream] = page
            val userAgent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(stream))
                YoutubeParsingHelper.getVisionOsUserAgent(null)
            else DESKTOP_AGENT
            return dataSpec.buildUpon()
                .setUri(Uri.parse(stream))
                .setHttpRequestHeaders(dataSpec.httpRequestHeaders + ("User-Agent" to userAgent))
                .build()
        }

        // Report the YouTube page, not the audio link. Otherwise the cache would remember the link as a
        // "redirect" and later try to reuse it after it has expired.
        override fun resolveReportedUri(uri: Uri): Uri =
            pageOf[uri.toString()]?.let { Uri.parse(it) } ?: uri
    }

    // New uploads often start with only M4A and get Opus later. Bytes of two different formats
    // must never be mixed in one cache entry, so a changed format throws the old copy away.
    @Synchronized
    private fun noteFormat(app: Context, page: String, stream: String) {
        val itag = stream.toHttpUrlOrNull()?.queryParameter("itag")?.toIntOrNull() ?: return
        val prefs = app.getSharedPreferences("audio_formats", Context.MODE_PRIVATE)
        val before = prefs.getInt(page, -1)
        if (before != -1 && before != itag) {
            runCatching {
                cache(app).removeResource("$page#hq")
                cache(app).removeResource("$page#low")
            }
        }
        if (before != itag) prefs.edit().putInt(page, itag).apply()
    }

    @Synchronized
    private fun cachedFactory(app: Context): CacheDataSource.Factory = cached ?: run {
        val network = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(app, OkHttpDataSource.Factory(Http.client)),
            resolver(app)
        )
        CacheDataSource.Factory()
            .setCache(cache(app))
            .setCacheKeyFactory(CacheKeyFactory { spec -> keyFor(spec.uri.toString()) })
            .setUpstreamDataSourceFactory(network)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }.also { cached = it }

    /** The data source ExoPlayer should use for every track. */
    fun dataSourceFactory(context: Context): DataSource.Factory {
        val app = context.applicationContext
        val remote = cachedFactory(app)
        val files = DefaultDataSource.Factory(app)
        return DataSource.Factory { OfflineFirst(app, files.createDataSource(), remote.createDataSource()) }
    }

    /**
     * Gets a song ready in the background: finds its link and stores the first minute on disk.
     * The next track then starts at once, even when it was never played before.
     * Skipped on data saver, and for songs already saved on the phone.
     */
    fun warm(context: Context, page: String) {
        if (YouTubeMusicClient.dataSaver) return
        val app = context.applicationContext
        scope.launch {
            warmSlots.withPermit {
                try {
                    if (Downloads.file(app, page).exists()) return@withPermit
                    if (cache(app).isCached(keyFor(page), 0, WARM_BYTES)) return@withPermit
                    val spec = DataSpec.Builder().setUri(page).setLength(WARM_BYTES).build()
                    CacheWriter(cachedFactory(app).createDataSource(), spec, null, null).cache()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("FreeFy", "Couldn't get the next song ready: ${e.message}")
                }
            }
        }
    }

    /**
     * Returns once [page] has enough audio to start at once (or is saved on the phone).
     * Used to keep the old song playing until the new one is ready.
     */
    suspend fun ready(context: Context, page: String) {
        val app = context.applicationContext
        if (Downloads.file(app, page).exists()) return
        // On data saver only the link is looked up, so no extra audio is fetched
        if (YouTubeMusicClient.dataSaver) {
            YouTubeMusicClient.getAudioStreamUrl(page)
            return
        }
        runInterruptible(Dispatchers.IO) {
            val start = 256_000L // a few seconds of audio
            if (cache(app).isCached(keyFor(page), 0, start)) return@runInterruptible
            val spec = DataSpec.Builder().setUri(page).setLength(start).build()
            CacheWriter(cachedFactory(app).createDataSource(), spec, null, null).cache()
        }
    }

    /** Songs saved on the phone are played straight from their file and never copied into the cache. */
    private class OfflineFirst(
        private val app: Context,
        private val local: DataSource,
        private val remote: DataSource
    ) : DataSource {
        private var active: DataSource = remote

        override fun addTransferListener(transferListener: TransferListener) {
            local.addTransferListener(transferListener)
            remote.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val saved = Downloads.file(app, dataSpec.uri.toString())
            return if (saved.exists()) {
                active = local
                local.open(dataSpec.withUri(Uri.fromFile(saved)))
            } else {
                active = remote
                remote.open(dataSpec)
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)

        override fun getUri(): Uri? = active.uri

        override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders

        override fun close() {
            active.close()
        }
    }
}