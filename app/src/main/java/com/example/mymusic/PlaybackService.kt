package com.example.mymusic

import android.net.Uri
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var ticker: Runnable? = null
    private var tailPlayer: ExoPlayer? = null

    companion object {
        @Volatile private var fadeOutAt = -10_000L
        fun fadeOut() { fadeOutAt = SystemClock.elapsedRealtime() }
        fun cancelFadeOut() { fadeOutAt = -10_000L }
    }

    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Looks up the real audio link only when a track is about to load
        val cache = ConcurrentHashMap<String, Pair<String, Long>>()
        val resolver = ResolvingDataSource.Factory(DefaultDataSource.Factory(this)) { spec ->
            val page = spec.uri.toString()
            val saved = Downloads.file(this, page)
            if (saved.exists()) return@Factory spec.withUri(Uri.fromFile(saved)) // plays offline
            if ("youtube.com" !in page && "youtu.be" !in page) return@Factory spec
            val now = System.currentTimeMillis()
            val stream = cache[page]?.takeIf { now - it.second < 3_600_000 }?.first
                ?: try {
                    runBlocking { YouTubeMusicClient.getAudioStreamUrl(page) }
                } catch (e: Exception) {
                    throw IOException("Couldn't load this track: ${e.message}", e)
                }?.also { cache[page] = it to now }
                ?: throw IOException("Track unavailable or age-restricted")
            val userAgent = if (YoutubeParsingHelper.isVisionOsStreamingUrl(stream))
                YoutubeParsingHelper.getVisionOsUserAgent(null)
            else "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
            spec.buildUpon()
                .setUri(Uri.parse(stream))
                .setHttpRequestHeaders(spec.httpRequestHeaders + ("User-Agent" to userAgent))
                .build()
        }

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolver))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true) // Auto-pauses if headphones disconnect
            .build()

        // A rejected (403) link is thrown away and fetched again, up to twice per track
        val retries = mutableMapOf<String, Int>()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val id = player.currentMediaItem?.mediaId ?: return
                val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                val tries = retries[id] ?: 0
                if (code == 403 && tries < 2) {
                    retries[id] = tries + 1
                    cache.remove(id)
                    player.prepare()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) retries.remove(player.currentMediaItem?.mediaId)
            }
        })

        // Second player: finishes the old song while the main one starts the next
        val tail = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolver))
            .setAudioAttributes(audioAttributes, false)
            .build()
        tailPlayer = tail

        val cross = 5000L
        var preparedFor: String? = null
        var startedAt = -1L
        var warmAt = -1L // tail is playing muted, catching up
        var handAt = -1L // moving the old song over to the tail
        var incoming: String? = null

        fun stopTail() {
            tail.stop()
            tail.clearMediaItems()
            preparedFor = null
            startedAt = -1L
            warmAt = -1L
            handAt = -1L
            tail.setPlaybackSpeed(1f)
        }

        val prefs = settingsPrefs(this)
        val handler = Handler(Looper.getMainLooper())
        ticker = object : Runnable {
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                val volume = prefs.getFloat("volume", 1f)
                val enabled = prefs.getBoolean("fade", true)
                val item = player.currentMediaItem
                val id = item?.mediaId
                val position = player.currentPosition
                val duration = player.duration
                val remaining = duration - position
                val canCross = enabled && duration > 20_000 && player.hasNextMediaItem() &&
                        player.repeatMode != Player.REPEAT_MODE_ONE
                var fade = 1f

                // Pause, or a different song picked by hand, ends the overlap
                if (startedAt >= 0 && (!player.playWhenReady || id != incoming)) stopTail()

                if (startedAt >= 0) {
                    // Don't move the fade along while the new song is still loading
                    if (player.playbackState == Player.STATE_BUFFERING) startedAt += 20
                    val t = ((now - startedAt) / cross.toFloat()).coerceIn(0f, 1f)
                    fade = sin(t * PI / 2).toFloat()
                    tail.volume = volume * cos(t * PI / 2).toFloat()
                    if (t >= 1f) stopTail()
                } else {
                    if (preparedFor != null && preparedFor != id) stopTail()
                    if (warmAt >= 0 && !player.playWhenReady) stopTail()
                    val lead = cross + 1500
                    // Load the ending early, so there's no gap when the overlap starts
                    if (canCross && item != null && preparedFor != id && remaining in 1..20_000) {
                        tail.setMediaItem(item, (duration - lead).coerceAtLeast(0))
                        tail.prepare()
                        preparedFor = id
                    }
                    if (handAt >= 0) {
                        // 120 ms blend between the two copies, so there's no click or gap
                        val k = ((now - handAt) / 120f).coerceIn(0f, 1f)
                        tail.volume = volume * k
                        fade = 1f - k
                        if (k >= 1f) {
                            player.seekToNextMediaItem()
                            incoming = player.currentMediaItem?.mediaId
                            startedAt = now
                            handAt = -1L
                            warmAt = -1L
                        }
                    } else if (warmAt >= 0) {
                        val lag = position - tail.currentPosition
                        if (tail.isPlaying && now - warmAt in 200..239) {
                            tail.setPlaybackSpeed((1f + lag / 500f).coerceIn(0.9f, 1.2f))
                        }
                        if ((now - warmAt > 300 && abs(lag) < 30) || now - warmAt > 1200) {
                            tail.setPlaybackSpeed(1f)
                            handAt = now
                        }
                    } else if (canCross && player.isPlaying && preparedFor == id && remaining <= lead &&
                        tail.playbackState == Player.STATE_READY
                    ) {
                        if (abs(tail.currentPosition - position) > 800) tail.seekTo(position)
                        else {
                            tail.volume = 0f
                            tail.play()
                            warmAt = now
                        }
                    } else if (enabled) {
                        // Short fades for songs you pick yourself and for the last song
                        fade = (position / 1000f).coerceIn(0f, 1f)
                        if (!canCross && duration > 0) fade = minOf(fade, (remaining / 3000f).coerceIn(0f, 1f))
                        val since = now - fadeOutAt
                        if (since < 1500) fade = minOf(fade, (1f - since / 300f).coerceAtLeast(0f))
                    }
                }
                player.volume = volume * fade
                handler.postDelayed(this, 20)
            }
        }.also { handler.post(it) }

        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(10_000_000L))

        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        ticker?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        tailPlayer?.release()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}