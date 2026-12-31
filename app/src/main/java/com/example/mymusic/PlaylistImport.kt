package com.example.mymusic

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.work.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

private const val DATABASE_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"

object ImportRequest {
    /** null = closed, "" = open with an empty box, otherwise the shared link. */
    var link by mutableStateOf<String?>(null)

    fun receive(intent: Intent?) {
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT) ?: intent?.dataString ?: return
        if (playlistId(text) != null) link = text
    }
}

private fun saveLink(playlist: UserPlaylist) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
    val id = playlist.id.removePrefix("yt_")
    FirebaseDatabase.getInstance(DATABASE_URL).getReference("users").child(uid)
        .child("youtubePlaylists").child(id)
        .setValue(mapOf("url" to "https://www.youtube.com/playlist?list=$id", "name" to playlist.name))
}

/** Hosts the import screen, the clipboard question and the background refresh. */
@Composable
fun PlaylistImportHost(playlists: List<UserPlaylist>, onImport: (List<UserPlaylist>) -> Unit) {
    val context = LocalContext.current
    var found by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "playlistRefresh", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PlaylistRefreshWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        )
        // The clipboard can only be read once the window has focus
        delay(1500)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        val id = playlistId(text) ?: return@LaunchedEffect
        val prefs = context.getSharedPreferences("clipboard", 0)
        if (prefs.getString("asked", null) != id && playlists.none { it.id == "yt_$id" }) {
            prefs.edit().putString("asked", id).apply()
            found = text
        }
    }

    found?.let { link ->
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("Import copied playlist?") },
            text = { Text("There's a YouTube playlist link on your clipboard.") },
            confirmButton = { TextButton(onClick = { ImportRequest.link = link; found = null }) { Text("Import") } },
            dismissButton = { TextButton(onClick = { found = null }) { Text("Not now") } }
        )
    }
    ImportRequest.link?.let { start -> key(start) { ImportScreen(start, onImport) } }
}

@Composable
private fun ImportScreen(start: String, onImport: (List<UserPlaylist>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val green = Color(0xFF1ED760)

    fun startImport() {
        val id = playlistId(link)
        if (id == null) {
            status = "That isn't a YouTube playlist link."
            return
        }
        busy = true
        status = "Reading the playlist..."
        scope.launch {
            try {
                val playlist = fetchPlaylist(id)
                onImport(listOf(playlist))
                saveLink(playlist)
                status = "Added \"${playlist.name}\" (${playlist.songs.size} songs) to your Library."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = "Couldn't read it. Check your connection and that it's Public or Unlisted."
            }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (start.isNotEmpty()) startImport() }

    Dialog(onDismissRequest = { ImportRequest.link = null },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF121212)).statusBarsPadding().padding(24.dp)) {
            TextButton(onClick = { ImportRequest.link = null }) { Text("Close", color = Color.White) }
            Text("Import a playlist", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Text("In YouTube, tap Share > FreeFy, or paste the link here.", Modifier.padding(vertical = 8.dp),
                color = Color.LightGray)
            OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Playlist link") },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White, focusedBorderColor = green))
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                link = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            }) { Text("Paste playlist link", color = green) }
            Button(onClick = ::startImport, Modifier.fillMaxWidth().height(50.dp), enabled = !busy && link.isNotBlank(),
                colors = ButtonDefaults.buttonColors(green, Color.Black)) {
                Text(if (busy) "Importing..." else "Import", fontWeight = FontWeight.Bold)
            }
            Text(status, Modifier.padding(top = 12.dp), color = Color.White)
            Text("Private playlist? Set it to Unlisted on YouTube before sharing.", Modifier.padding(top = 12.dp),
                color = Color.Gray, fontSize = 13.sp)
        }
    }
}