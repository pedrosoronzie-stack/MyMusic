package com.example.mymusic

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import org.json.JSONArray
import org.json.JSONObject

private const val DATABASE_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"
private val green = Color(0xFF1DB954)

private fun root() = FirebaseDatabase.getInstance(DATABASE_URL).reference

private fun DataSnapshot.text(key: String) = child(key).getValue(String::class.java).orEmpty()

private fun songsToText(songs: List<SongItem>) = JSONArray(songs.map {
    JSONObject().put("title", it.title).put("artist", it.artist).put("url", it.url)
        .put("thumb", it.thumbnailUrl ?: "").put("duration", it.durationSeconds)
}).toString()

private fun textToSongs(text: String): List<SongItem> = runCatching {
    val a = JSONArray(text)
    List(a.length()) {
        val o = a.getJSONObject(it)
        SongItem(o.getString("title"), o.getString("artist"), o.getString("url"),
            o.optString("thumb").ifEmpty { null }, o.optLong("duration"))
    }
}.getOrDefault(emptyList())

/** The logged-in user's id, or null for guests. */
@Composable
private fun signedInUid(): String? {
    val context = LocalContext.current
    return remember {
        FirebaseAuth.getInstance().currentUser?.uid
            ?.takeIf { context.getSharedPreferences("account", 0).contains("name") }
    }
}

/** Keeps listening to [ref] while on screen. Null until the first answer arrives. */
@Composable
private fun watch(ref: DatabaseReference): DataSnapshot? {
    var value by remember(ref.toString()) { mutableStateOf<DataSnapshot?>(null) }
    DisposableEffect(ref.toString()) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { value = snapshot }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        onDispose { ref.removeEventListener(listener) }
    }
    return value
}

/** Keeps the cloud copy of shared playlists up to date while you edit them. */
@Composable
fun SharedPlaylistUpdater(playlists: List<UserPlaylist>) {
    val uid = signedInUid() ?: return
    val mine = root().child("sharedPlaylists").child(uid)
    val shared = watch(mine)
    var before by remember { mutableStateOf(playlists.map { it.id }.toSet()) }

    LaunchedEffect(playlists, shared) {
        val cloud = shared ?: return@LaunchedEffect
        val now = playlists.map { it.id }.toSet()
        // Only ones deleted just now, so a half-loaded library never unshares anything
        (before - now).forEach { mine.child(it).removeValue() }
        before = now
        playlists.forEach { p ->
            val old = cloud.child(p.id)
            if (!old.exists()) return@forEach
            val songs = songsToText(p.songs)
            if (old.text("name") != p.name || old.text("songs") != songs)
                mine.child(p.id).setValue(mapOf("name" to p.name, "songs" to songs))
        }
    }
}

/** Gives this account a short code that friends type in to add it. */
private fun publishProfile(uid: String, name: String, problem: (String) -> Unit) {
    val profile = root().child("profiles").child(uid)
    profile.get().addOnSuccessListener { old ->
        val code = old.text("code")
        if (code.isNotEmpty()) profile.child("name").setValue(name)
        else {
            val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            fun claim(tries: Int) {
                val new = (1..8).map { letters.random() }.joinToString("")
                // The rules reject a code that someone else already has
                root().child("friendCodes").child(new).setValue(uid)
                    .addOnSuccessListener { profile.setValue(mapOf("name" to name, "code" to new)) }
                    .addOnFailureListener {
                        if (tries > 1) claim(tries - 1)
                        else problem("Couldn't make your friend code. Check the database rules.")
                    }
            }
            claim(3)
        }
    }.addOnFailureListener { problem("Couldn't load Friends. Check your connection and database rules.") }
}

private fun becomeFriends(me: String, them: String, problem: (String) -> Unit) {
    root().updateChildren(mapOf<String, Any?>(
        "friends/$me/$them" to true, "friends/$them/$me" to true,
        "friendRequests/$me/$them" to null, "friendRequests/$them/$me" to null
    )).addOnFailureListener { problem("Couldn't accept. Try again.") }
}

private fun addByCode(me: String, myName: String, input: String, result: (String) -> Unit) {
    val code = input.trim().uppercase()
    if (!code.matches(Regex("[A-Z0-9]{8}"))) return result("Enter the 8-character code.")
    root().child("friendCodes").child(code).get().addOnSuccessListener { found ->
        val them = found.getValue(String::class.java)
        when (them) {
            null -> result("No one has that code.")
            me -> result("That's your own code.")
            else -> root().child("friends").child(me).child(them).get().addOnSuccessListener { friend ->
                if (friend.exists()) result("You're already friends.")
                else root().child("friendRequests").child(me).child(them).get().addOnSuccessListener { theirs ->
                    // They already asked you, so adding them back accepts it
                    if (theirs.exists()) {
                        becomeFriends(me, them, result)
                        result("You're now friends.")
                    } else root().child("friendRequests").child(them).child(me)
                        .setValue(mapOf("name" to myName, "at" to ServerValue.TIMESTAMP))
                        .addOnSuccessListener { result("Request sent.") }
                        .addOnFailureListener { result("Couldn't send the request.") }
                }.addOnFailureListener { result("Couldn't reach the server.") }
            }.addOnFailureListener { result("Couldn't reach the server.") }
        }
    }.addOnFailureListener { result("Couldn't reach the server.") }
}

@Composable
private fun FullScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF121212)).statusBarsPadding()) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp),
    color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    color = Color.Gray, fontSize = 13.sp)

@Composable
private fun friendName(uid: String): String =
    watch(root().child("profiles").child(uid))?.text("name")?.ifEmpty { null } ?: "Friend"

@Composable
fun FriendsScreen(
    playlists: List<UserPlaylist>,
    onPlay: (SongItem, List<SongItem>) -> Unit,
    onSave: (UserPlaylist) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uid = signedInUid()
    if (uid == null) {
        FullScreen("Friends", onBack) { Note("Log in to add friends and share playlists.") }
        return
    }
    val account = remember { context.getSharedPreferences("account", 0) }
    val myName = remember {
        (account.getString("customName", null) ?: account.getString("name", null) ?: "Listener").take(50)
    }
    var status by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { publishProfile(uid, myName) { status = it } }

    val code = watch(root().child("profiles").child(uid))?.text("code").orEmpty()
    val requests = watch(root().child("friendRequests").child(uid))?.children?.toList().orEmpty()
    val friends = watch(root().child("friends").child(uid))?.children?.mapNotNull { it.key }.orEmpty()
    val shared = watch(root().child("sharedPlaylists").child(uid))

    FullScreen("Friends", onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Heading("Your friend code")
                Text(code.ifEmpty { "..." }, Modifier.padding(horizontal = 16.dp), color = green,
                    fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                Note("Send this to a friend so they can add you.")
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(typed, { typed = it.take(8) }, Modifier.weight(1f), singleLine = true,
                        label = { Text("Friend's code") },
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White, focusedBorderColor = green))
                    Button(onClick = { addByCode(uid, myName, typed) { status = it } },
                        Modifier.padding(start = 8.dp), enabled = typed.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(green, Color.Black)) { Text("Add") }
                }
                if (status.isNotEmpty()) Note(status)
            }
            if (requests.isNotEmpty()) item { Heading("Friend requests") }
            items(requests) { request ->
                val them = request.key ?: return@items
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(request.text("name").ifEmpty { "Someone" }, Modifier.weight(1f), color = Color.White)
                    TextButton(onClick = { root().child("friendRequests").child(uid).child(them).removeValue() }) {
                        Text("Decline", color = Color.LightGray)
                    }
                    TextButton(onClick = { becomeFriends(uid, them) { status = it } }) { Text("Accept", color = green) }
                }
            }
            item { Heading("Friends") }
            if (friends.isEmpty()) item { Note("No friends yet.") }
            items(friends) { them ->
                Row(Modifier.fillMaxWidth().clickable { viewing = them }.padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(friendName(them), Modifier.weight(1f).padding(vertical = 14.dp), color = Color.White)
                    IconButton(onClick = { removing = them }) {
                        Icon(Icons.Filled.PersonRemove, "Remove friend", tint = Color.Gray)
                    }
                }
            }
            item {
                Heading("Share your playlists")
                Note("Every friend can see the ones you switch on.")
            }
            items(playlists) { p ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(p.songs, 48.dp, p.cover)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(p.name, color = Color.White)
                        Text("${p.songs.size} songs", color = Color.Gray, fontSize = 12.sp)
                    }
                    Switch(shared?.hasChild(p.id) == true, { on ->
                        val ref = root().child("sharedPlaylists").child(uid).child(p.id)
                        val task = if (on) ref.setValue(mapOf("name" to p.name, "songs" to songsToText(p.songs)))
                        else ref.removeValue()
                        task.addOnFailureListener { status = "Couldn't change sharing. The playlist may be too big." }
                    }, enabled = shared != null)
                }
            }
        }
    }

    viewing?.let { them -> FriendPlaylists(them, onPlay, onSave) { viewing = null } }

    removing?.let { them ->
        val name = friendName(them)
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove $name?") },
            text = { Text("You'll stop seeing each other's shared playlists.") },
            confirmButton = { TextButton(onClick = {
                root().updateChildren(mapOf<String, Any?>("friends/$uid/$them" to null, "friends/$them/$uid" to null))
                removing = null
            }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun FriendPlaylists(
    friend: String,
    onPlay: (SongItem, List<SongItem>) -> Unit,
    onSave: (UserPlaylist) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val name = friendName(friend)
    val data = watch(root().child("sharedPlaylists").child(friend))
    var openId by remember { mutableStateOf<String?>(null) }
    val lists = data?.children?.map {
        UserPlaylist(it.key.orEmpty(), it.text("name"), textToSongs(it.text("songs")))
    }.orEmpty()
    // Looked up each time, so it updates live and closes if they stop sharing
    val open = lists.firstOrNull { it.id == openId }
    val back = { if (open != null) openId = null else onBack() }

    FullScreen(open?.name ?: name, back) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (open == null) {
                if (data != null && lists.isEmpty()) item { Note("$name isn't sharing any playlists yet.") }
                items(lists) { p ->
                    Row(Modifier.fillMaxWidth().clickable { openId = p.id }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PlaylistCover(p.songs, 56.dp, null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(p.name, color = Color.White)
                            Text("${p.songs.size} songs", color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                item {
                    Button(onClick = {
                        onSave(open.copy(id = "friend_${System.currentTimeMillis()}"))
                        Toast.makeText(context, "Saved to your Library", Toast.LENGTH_SHORT).show()
                    }, Modifier.padding(16.dp), colors = ButtonDefaults.buttonColors(green, Color.Black)) {
                        Text("Save to my library", fontWeight = FontWeight.Bold)
                    }
                }
                items(open.songs) { song ->
                    Row(Modifier.fillMaxWidth().clickable { onPlay(song, open.songs) }
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(model = song.thumbnailUrl, contentDescription = null, modifier = Modifier.size(48.dp))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(song.title, color = Color.White, maxLines = 1)
                            Text(song.artist, color = Color.Gray, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}