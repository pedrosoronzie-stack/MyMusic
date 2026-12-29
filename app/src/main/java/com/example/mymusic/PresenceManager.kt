package com.example.mymusic

import android.content.Context
import androidx.media3.common.Player
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener

/** Publishes each signed-in tester to /presence. Every failure is silent. */
object PresenceManager {
    private const val DATABASE_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"

    private val database by lazy {
        runCatching {
            if (DATABASE_URL.isEmpty()) FirebaseDatabase.getInstance()
            else FirebaseDatabase.getInstance(DATABASE_URL)
        }.getOrNull()
    }
    private var userId = ""
    private var user: DatabaseReference? = null
    private var listener: ValueEventListener? = null
    private var state = mapOf<String, Any>()

    private fun stamped(values: Map<String, Any>) = values + ("lastUpdated" to ServerValue.TIMESTAMP)
    private val offline get() = stamped(mapOf("online" to false, "isPlaying" to false))

    /** Cheap to call often: it only writes when something changed. */
    fun update(context: Context, player: Player) {
        runCatching {
            val account = context.getSharedPreferences("account", 0)
            // The database rules only let a signed-in user write under their own uid
            val signedIn = FirebaseAuth.getInstance().currentUser?.takeIf { account.contains("name") }
            val id = signedIn?.uid.orEmpty()
            if (id != userId) stop()
            if (id.isEmpty()) return

            // Private session: show as online, but not what's playing
            val hidden = settingsPrefs(context).getBoolean("private", false)
            val meta = player.mediaMetadata
            val name = account.getString("customName", null) ?: account.getString("name", null)
            ?: signedIn?.email.orEmpty().substringBefore('@')
            val now = mapOf<String, Any>(
                "name" to name,
                "isPlaying" to (!hidden && player.isPlaying),
                "songTitle" to if (hidden) "" else meta.title?.toString().orEmpty(),
                "artist" to if (hidden) "" else meta.artist?.toString().orEmpty()
            )
            if (user == null) {
                state = now
                connect(id)
            } else if (now != state) {
                state = now
                user?.updateChildren(stamped(now))
            }
        }
    }

    private fun connect(id: String) {
        val db = database ?: return
        val ref = db.getReference("presence").child(id)
        val watcher = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.java) != true) return
                // The server marks the tester offline if the connection drops
                ref.onDisconnect().updateChildren(offline).addOnSuccessListener {
                    if (userId == id) ref.updateChildren(stamped(state + ("online" to true)))
                }
            }

            override fun onCancelled(error: DatabaseError) {}
        }
        userId = id
        user = ref
        listener = watcher
        db.getReference(".info/connected").addValueEventListener(watcher)
    }

    /** Sign-out or shutdown. */
    fun stop() {
        runCatching {
            listener?.let { database?.getReference(".info/connected")?.removeEventListener(it) }
            user?.let {
                it.onDisconnect().cancel()
                it.updateChildren(offline)
            }
        }
        userId = ""
        user = null
        listener = null
    }
}