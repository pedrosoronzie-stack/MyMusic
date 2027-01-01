package com.example.mymusic

import androidx.media3.common.ForwardingPlayer
import android.content.Intent
import android.content.Context
import android.media.audiofx.Equalizer
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    // Fade on pause and resume. pauseAt is -1 unless the user paused.
    private val pauseHandler = Handler(Looper.getMainLooper())
    private var pendingPause: Runnable? = null
    private var pauseAt = -1L
    private var resumeAt = -10_000L

    private fun pauseFade(now: Long): Float =
        if (pauseAt >= 0) (1f - (now - pauseAt) / 350f).coerceIn(0f, 1f)
        else ((now - resumeAt) / 250f).coerceIn(0f, 1f)

    /** What the app, notification and earbuds control: the real player, but pausing fades first. */
    private inner class FadingPlayer(private val real: ExoPlayer) : ForwardingPlayer(real) {
        override fun pause() {
            pendingPause?.let { pauseHandler.removeCallbacks(it) }
            if (!real.isPlaying) {
                real.pause()
                return
            }
            pauseAt = SystemClock.elapsedRealtime()
            pendingPause = Runnable { real.pause() }.also { pauseHandler.postDelayed(it, 350) }
        }

        override fun play() {
            resume()
            real.play()
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) play() else pause()
        }

        private fun resume() {
            pendingPause?.let { pauseHandler.removeCallbacks(it) }
            if (pauseAt < 0) return
            val now = SystemClock.elapsedRealtime()
            // Carry on from wherever the fade-out had reached
            val level = if (real.playWhenReady) pauseFade(now) else 0f
            pauseAt = -1
            resumeAt = now - (level * 250).toLong()
            real.volume *= level
        }
    }
    private var ticker: Runnable? = null
    private var players = emptyList<ExoPlayer>()

    private var equalizer: Equalizer? = null

    companion object {
        var eqBands = emptyList<Int>() // centre frequencies in Hz
            private set
        var eqLimitDb = 12f
            private set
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

        // Saved songs play from their file. Everything else goes through the disk cache,
        // and only a cache miss asks YouTube for the real audio link (see AudioCache).
        val dataSources = AudioCache.dataSourceFactory(this)

        // Start playing after about half a second of audio (the default waits 2.5 s),
        // then keep a healthy buffer ahead: 20 s minimum, 60 s maximum.
        fun loadControl() = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 60_000, 500, 1_500)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Two identical players: one plays while the other gets the next song ready
        val retries = mutableMapOf<String, Int>()
        fun makePlayer(focus: Boolean): ExoPlayer {
            val p = ExoPlayer.Builder(this)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSources))
                .setLoadControl(loadControl())
                .setAudioAttributes(audioAttributes, focus)
                .setHandleAudioBecomingNoisy(true) // Auto-pauses if headphones disconnect
                .build()
            // A rejected (403) link is fetched again, up to twice per track
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    val id = p.currentMediaItem?.mediaId ?: return
                    val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                    val tries = retries[id] ?: 0
                    if (code == 403 && tries < 2) {
                        retries[id] = tries + 1
                        YouTubeMusicClient.forgetStream(id)
                        p.prepare()
                    }
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) retries.remove(p.currentMediaItem?.mediaId)
                }
            })
            return p
        }

        var active = makePlayer(true)
        var spare = makePlayer(false)
        val session = (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).generateAudioSessionId()
        active.audioSessionId = session
        spare.audioSessionId = session
        try {
            val eq = Equalizer(0, session)
            equalizer = eq
            eqBands = List(eq.numberOfBands.toInt()) { eq.getCenterFreq(it.toShort()) / 1000 }
            eqLimitDb = eq.bandLevelRange[1] / 100f
        } catch (_: Exception) {
        }
        var eqApplied = ""
        var library = libraryName(this)
        var playedMs = 0L
        var lastTick = SystemClock.elapsedRealtime()
        players = listOf(active, spare)

        var cross = 5000L
        var announced = ""
        var startedAt = -1L
        var length = cross
        var incoming: String? = null
        var warmed = ""

        fun clearSpare() {
            spare.stop()
            spare.clearMediaItems()
            startedAt = -1L
        }

        fun ids(p: Player) = List(p.mediaItemCount) { p.getMediaItemAt(it).mediaId }

        // True if the spare holds the current queue, waiting at the next song
        fun spareMatches() = spare.currentMediaItemIndex == active.nextMediaItemIndex && ids(spare) == ids(active)

        fun prepareSpare() {
            val items = List(active.mediaItemCount) { active.getMediaItemAt(it) }
            spare.pauseAtEndOfMediaItems = false
            spare.playWhenReady = false
            spare.setMediaItems(items, active.nextMediaItemIndex, 0L)
            spare.repeatMode = active.repeatMode
            spare.shuffleModeEnabled = active.shuffleModeEnabled
            if (active.shuffleModeEnabled) {
                // Copy the shuffle order, so songs don't repeat after switching players
                val timeline = active.currentTimeline
                val order = generateSequence(timeline.getFirstWindowIndex(true).takeIf { it >= 0 }) {
                    timeline.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, true).takeIf { n -> n >= 0 }
                }.toList().toIntArray()
                spare.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, System.currentTimeMillis()))
            }
            spare.prepare()
        }

        val prefs = settingsPrefs(this)
        val handler = Handler(Looper.getMainLooper())
        ticker = object : Runnable {
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                PresenceManager.update(this@PlaybackService, active)
                ListenTogetherManager.instance.bind(active)
                // Someone logged in or out: stop the other person's music
                val current = libraryName(this@PlaybackService)
                if (current != library) {
                    library = current
                    playedMs = 0L
                    clearSpare()
                    active.stop()
                    active.clearMediaItems()
                }
                // Count real listening time for the weekly stats, saved every 10 seconds
                if (active.isPlaying && !prefs.getBoolean("private", false)) playedMs += now - lastTick
                lastTick = now
                if (playedMs >= 10_000) {
                    LibraryStore(this@PlaybackService).addListened(dayOf(System.currentTimeMillis()), playedMs / 1000)
                    playedMs %= 1000
                }
                val saver = prefs.getBoolean("dataSaver", false)
                if (saver != YouTubeMusicClient.dataSaver) {
                    YouTubeMusicClient.dataSaver = saver
                    YouTubeMusicClient.clearStreamCache()
                    clearSpare()
                }
                val eqOn = prefs.getBoolean("eqOn", false)
                val eqLevels = prefs.getString("eqLevels", "").orEmpty()
                if ("$eqOn$eqLevels" != eqApplied) {
                    eqApplied = "$eqOn$eqLevels"
                    equalizer?.let { eq ->
                        eqLevels.split(",").mapNotNull { it.toFloatOrNull() }.take(eqBands.size)
                            .forEachIndexed { i, db -> eq.setBandLevel(i.toShort(), (db * 100).toInt().toShort()) }
                        eq.enabled = eqOn
                    }
                }
                val volume = prefs.getFloat("volume", 1f)
                // Slider value in seconds; 0 turns crossfade off
                cross = prefs.getInt("crossSec", if (prefs.getBoolean("fade", true)) 5 else 0) * 1000L
                val gapless = prefs.getBoolean("gapless", true)
                MonoAudioProcessor.enabled = prefs.getBoolean("mono", false)

                // Lets widgets and scrobbler apps know what's playing
                if (prefs.getBoolean("broadcast", false)) {
                    val info = "${active.currentMediaItem?.mediaId}${active.isPlaying}"
                    if (info != announced) {
                        announced = info
                        val meta = active.mediaMetadata
                        sendBroadcast(Intent("com.android.music.metachanged")
                            .putExtra("track", meta.title?.toString())
                            .putExtra("artist", meta.artist?.toString())
                            .putExtra("playing", active.isPlaying))
                    }
                }
                // Get the next song ready in the background: its link, and its first minute on disk
                if (active.playbackState == Player.STATE_READY && active.nextMediaItemIndex != C.INDEX_UNSET) {
                    val next = active.getMediaItemAt(active.nextMediaItemIndex).mediaId
                    if (next != warmed) {
                        warmed = next
                        AudioCache.warm(this@PlaybackService, next)
                    }
                }
                val position = active.currentPosition
                val duration = active.duration
                val remaining = duration - position
                val canCross = cross > 0 && duration > 20_000 && active.hasNextMediaItem() &&
                        active.repeatMode != Player.REPEAT_MODE_ONE
                var fade = 1f

                // Pause, or picking another song, ends the overlap
                if (startedAt >= 0 && (!active.playWhenReady || active.currentMediaItem?.mediaId != incoming)) clearSpare()

                if (startedAt >= 0) {
                    val t = ((now - startedAt) / length.toFloat()).coerceIn(0f, 1f)
                    fade = sin(t * PI / 2).toFloat()
                    spare.volume = volume * cos(t * PI / 2).toFloat() * pauseFade(now)
                    if (t >= 1f) clearSpare()
                } else {
                    if (canCross && remaining in 1000..30_000 && (spare.mediaItemCount == 0 || !spareMatches())) {
                        prepareSpare()
                    }
                    if (canCross && active.isPlaying && remaining in 1000..cross &&
                        spare.playbackState == Player.STATE_READY && spareMatches()
                    ) {
                        // The old song is never touched: only the new one starts, on the other player
                        val old = active
                        val new = spare
                        old.pauseAtEndOfMediaItems = true
                        old.setAudioAttributes(audioAttributes, false)
                        new.setAudioAttributes(audioAttributes, true)
                        new.volume = 0f
                        new.play()
                        active = new
                        spare = old
                        mediaSession?.player = FadingPlayer(new)
                        incoming = new.currentMediaItem?.mediaId
                        length = remaining
                        startedAt = now
                        fade = 0f
                    } else {
                        // With gapless on and no crossfade, songs run straight into each other
                        val soften = cross > 0 || !gapless
                        if (soften) fade = (position / 600f).coerceIn(0f, 1f)
                        if (soften && !canCross && duration > 0) {
                            val tail = if (cross > 0) 3000f else 1000f
                            fade = minOf(fade, (remaining / tail).coerceIn(0f, 1f))
                        }
                        val since = now - fadeOutAt
                        if (since < 1000) fade = minOf(fade, (1f - since / 150f).coerceAtLeast(0f))
                    }
                }
                // Something else restarted playback after a pause: don't stay silent
                if (pauseAt >= 0 && now - pauseAt > 500 && active.playWhenReady) pauseAt = -1
                active.volume = volume * fade * pauseFade(now)
                handler.postDelayed(this, 20)
            }
        }.also { handler.post(it) }

        mediaSession = MediaSession.Builder(this, FadingPlayer(active)).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        PresenceManager.stop()
        ListenTogetherManager.instance.unbind()
        ticker?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        pendingPause?.let { pauseHandler.removeCallbacks(it) }
        mediaSession?.release()
        mediaSession = null
        players.forEach { it.release() }
        equalizer?.release()
        super.onDestroy()
    }
}