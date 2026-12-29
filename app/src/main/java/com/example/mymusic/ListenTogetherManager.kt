package com.example.mymusic

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlin.math.abs

private const val ROOMS_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"
private const val MAX_DRIFT = 1500L

/**
 * Keeps phones on the same song. Only small text updates go through Firebase; each phone streams its own audio.
 * The host controls playback and everyone else follows. All calls are on the main thread.
 */
class ListenTogetherManager private constructor() {
    companion object {
        val instance by lazy { ListenTogetherManager() }
    }

    private data class RoomState(
        val trackId: String, val title: String, val artist: String, val artworkUrl: String,
        val isPlaying: Boolean, val positionMs: Long, val updatedAt: Long
    )

    var roomCode by mutableStateOf<String?>(null)
        private set
    var isHost by mutableStateOf(false)
        private set
    var members by mutableIntStateOf(0)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    private val database by lazy { FirebaseDatabase.getInstance(ROOMS_URL) }
    private val handler = Handler(Looper.getMainLooper())
    private var player: Player? = null
    private var uid = ""
    private var room: DatabaseReference? = null
    private var state: RoomState? = null
    private var serverOffset = 0L
    private var isSyncingFromFirebase = false
    private var catchUp = false
    private var attempt = 0

    private val currentUid get() = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    /** Called by PlaybackService. It is cheap, and follows the crossfade's player swap. */
    fun bind(active: Player) {
        if (room != null && currentUid != uid) leave()
        if (player === active) return
        player?.removeListener(playerListener)
        player = active
        active.addListener(playerListener)
        if (isHost) publishSoon()
    }

    fun unbind() {
        leave()
        player?.removeListener(playerListener)
        player = null
    }

    // ---------- Rooms ----------

    fun create() {
        if (!start()) return
        createWithNewCode(3, attempt)
    }

    private fun createWithNewCode(tries: Int, mine: Int) {
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // no 0/O or 1/I mix-ups
        val code = (1..6).map { letters.random() }.joinToString("")
        val ref = database.getReference("rooms").child(code)
        // The rules reject this if someone else already has the code
        ref.setValue(playback() + mapOf("hostUid" to uid, "members" to mapOf(uid to true)))
            .addOnCompleteListener {
                if (mine != attempt) {
                    if (it.isSuccessful) ref.removeValue()
                } else if (it.isSuccessful) enter(code, ref, host = true)
                else if (tries > 1) createWithNewCode(tries - 1, mine)
                else fail("Couldn't create a room. Check the database rules.")
            }
    }

    fun join(input: String) {
        val code = input.trim().uppercase()
        if (!code.matches(Regex("[A-Z0-9]{6}"))) {
            message = "Enter the 6-character code."
            return
        }
        if (!start()) return
        val mine = attempt
        val ref = database.getReference("rooms").child(code)
        ref.get().addOnCompleteListener { read ->
            if (mine != attempt) return@addOnCompleteListener
            val data = if (read.isSuccessful) read.result else null
            when {
                data == null -> fail("Couldn't reach the room. Try again.")
                !data.exists() -> fail("No room with that code.")
                data.child("hostUid").value == uid -> fail("That room is hosted by this account.")
                else -> ref.child("members").child(uid).setValue(true).addOnCompleteListener {
                    if (mine != attempt) {
                        if (it.isSuccessful) ref.child("members").child(uid).removeValue()
                    } else if (it.isSuccessful) enter(code, ref, host = false)
                    else fail("Couldn't join. Try again.")
                }
            }
        }
    }

    fun leave(reason: String = "") {
        attempt++
        busy = false
        message = reason
        val ref = room ?: return
        ref.removeEventListener(roomListener)
        database.getReference(".info/connected").removeEventListener(connectionListener)
        database.getReference(".info/serverTimeOffset").removeEventListener(offsetListener)
        // The host leaving deletes the room; anyone else only removes themselves
        val mine = if (isHost) ref else ref.child("members").child(uid)
        mine.onDisconnect().cancel()
        mine.removeValue()
        handler.removeCallbacks(publish)
        room = null
        roomCode = null
        isHost = false
        members = 0
        state = null
        catchUp = false
    }

    private fun start(): Boolean {
        if (busy || room != null) return false
        uid = currentUid
        if (uid.isEmpty()) {
            message = "Log in to use Listen Together."
            return false
        }
        busy = true
        message = ""
        val mine = ++attempt
        // Without internet Firebase waits forever, so give up after 15 seconds
        handler.postDelayed({ if (mine == attempt && busy) leave("No connection. Try again.") }, 15_000)
        return true
    }

    private fun fail(reason: String) {
        busy = false
        message = reason
    }

    private fun enter(code: String, ref: DatabaseReference, host: Boolean) {
        busy = false
        room = ref
        isHost = host
        roomCode = code
        database.getReference(".info/serverTimeOffset").addValueEventListener(offsetListener)
        database.getReference(".info/connected").addValueEventListener(connectionListener)
        ref.addValueEventListener(roomListener)
        if (host) publishSoon()
    }

    // ---------- Firebase to player ----------

    // Phone clocks differ, so times are compared using the server's clock
    private val offsetListener = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) {
            serverOffset = snapshot.getValue(Long::class.java) ?: 0L
        }

        override fun onCancelled(error: DatabaseError) {}
    }

    // Disconnected phones clean themselves up, and listeners rejoin after a dropout
    private val connectionListener = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) {
            val ref = room ?: return
            if (snapshot.getValue(Boolean::class.java) != true) return
            if (isHost) ref.onDisconnect().removeValue()
            else ref.child("members").child(uid).let {
                it.onDisconnect().removeValue()
                it.setValue(true)
            }
        }

        override fun onCancelled(error: DatabaseError) {}
    }

    private val roomListener = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) {
            if (!snapshot.child("hostUid").exists()) return leave("The room has ended.")
            members = snapshot.child("members").childrenCount.toInt()
            if (isHost) return
            fun text(key: String) = snapshot.child(key).getValue(String::class.java).orEmpty()
            val next = RoomState(
                text("trackId"), text("title"), text("artist"), text("artworkUrl"),
                snapshot.child("isPlaying").getValue(Boolean::class.java) ?: false,
                snapshot.child("positionMs").getValue(Long::class.java) ?: 0L,
                snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L
            )
            // Someone joining or leaving must not restart or seek the song
            if (next != state) {
                state = next
                follow()
            }
        }

        override fun onCancelled(error: DatabaseError) = leave("Lost access to the room.")
    }

    private fun target(s: RoomState) =
        if (s.isPlaying) s.positionMs + (System.currentTimeMillis() + serverOffset - s.updatedAt).coerceAtLeast(0L)
        else s.positionMs

    // The code comes from someone else's phone, so only YouTube links are ever loaded
    private fun isYouTube(url: String) = Uri.parse(url).let {
        it.scheme == "https" && it.host in setOf("www.youtube.com", "youtube.com", "music.youtube.com", "youtu.be")
    }

    private fun follow() {
        val p = player ?: return
        val s = state ?: return
        if (!isYouTube(s.trackId)) return
        isSyncingFromFirebase = true
        try {
            val position = target(s)
            if (p.currentMediaItem?.mediaId != s.trackId) {
                val meta = MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist)
                    .setArtworkUri(s.artworkUrl.takeIf { it.startsWith("https://") }?.let(Uri::parse)).build()
                p.setMediaItem(
                    MediaItem.Builder().setMediaId(s.trackId).setUri(s.trackId).setMediaMetadata(meta).build(), position
                )
                p.prepare()
                catchUp = s.isPlaying
            } else {
                if (p.playbackState == Player.STATE_IDLE) p.prepare()
                if (abs(p.currentPosition - position) > MAX_DRIFT) p.seekTo(position)
            }
            if (s.isPlaying) p.play() else p.pause()
        } finally {
            isSyncingFromFirebase = false
        }
    }

    // ---------- Player to Firebase (host only) ----------

    private fun playback(): Map<String, Any> {
        val p = player
        val item = p?.currentMediaItem
        val meta = item?.mediaMetadata
        return mapOf(
            "trackId" to item?.mediaId.orEmpty().take(500),
            "title" to meta?.title?.toString().orEmpty().take(300),
            "artist" to meta?.artist?.toString().orEmpty().take(300),
            "artworkUrl" to meta?.artworkUri?.toString().orEmpty().take(1000),
            "isPlaying" to (p?.playWhenReady == true && item != null),
            "positionMs" to (p?.currentPosition ?: 0L).coerceAtLeast(0L),
            "updatedAt" to ServerValue.TIMESTAMP
        )
    }

    private val publish = Runnable { if (isHost) room?.updateChildren(playback()) }

    // One action fires several player events; send them as a single write
    private fun publishSoon() {
        handler.removeCallbacks(publish)
        handler.post(publish)
    }

    private var hostLoading = false

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (isSyncingFromFirebase || room == null) return
            if (isHost) publishSoon()
            // A listener pressing play jumps back to where the host is
            else if (playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) follow()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int
        ) {
            if (!isHost || reason != Player.DISCONTINUITY_REASON_SEEK) return
            hostLoading = true
            publishSoon()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (!isHost) return
            hostLoading = true
            publishSoon()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_READY || room == null) return
            if (isHost && hostLoading) {
                // The song has really started now: send the true position once
                hostLoading = false
                publishSoon()
            } else if (!isHost && catchUp) {
                // Loading took time, so catch up once
                catchUp = false
                val p = player ?: return
                val s = state ?: return
                val position = target(s)
                if (abs(p.currentPosition - position) > MAX_DRIFT) {
                    isSyncingFromFirebase = true
                    p.seekTo(position)
                    isSyncingFromFirebase = false
                }
            }
        }
    }
}

@Composable
fun ListenTogetherDialog(onDismiss: () -> Unit) {
    val together = ListenTogetherManager.instance
    val clipboard = LocalClipboardManager.current
    var input by remember { mutableStateOf("") }
    val green = Color(0xFF1DB954)
    val code = together.roomCode
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Listen Together") },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (code != null) {
                    Text(if (together.isHost) "You're hosting. Share this code:" else "Listening with room:")
                    Text(code, Modifier.padding(vertical = 8.dp), color = green, fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold, letterSpacing = 4.sp)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("Copy code") }
                    Text("${together.members} in this room")
                    OutlinedButton(onClick = { together.leave() }, Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text("Leave Room")
                    }
                } else {
                    Button(
                        onClick = together::create, Modifier.fillMaxWidth(), enabled = !together.busy,
                        colors = ButtonDefaults.buttonColors(green, Color.Black)
                    ) { Text("Create Room") }
                    OutlinedTextField(
                        input, { input = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                        Modifier.fillMaxWidth().padding(top = 16.dp), singleLine = true,
                        label = { Text("Room code") }
                    )
                    OutlinedButton(
                        onClick = { together.join(input) }, Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = !together.busy && input.length == 6
                    ) { Text("Join Room") }
                }
                if (together.busy) Text("Connecting...", Modifier.padding(top = 12.dp))
                else if (together.message.isNotEmpty()) Text(together.message, Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = green) } }
    )
}