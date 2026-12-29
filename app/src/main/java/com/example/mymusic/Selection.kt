package com.example.mymusic

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val green = Color(0xFF1DB954)

/** The songs picked with a long press. Shared by every song list in the app. */
object Selection {
    var active by mutableStateOf(false)
        private set
    private val picked = mutableStateListOf<SongItem>()

    // The lists on screen, newest last. "Select all" uses the newest one.
    private val lists = mutableStateListOf<List<SongItem>>()

    val count get() = picked.size
    val canSelectAll get() = lists.lastOrNull()?.isNotEmpty() == true

    fun has(song: SongItem) = picked.any { it.url == song.url }

    /** Picked songs, in the order they appear in the list. */
    fun songs(): List<SongItem> {
        val order = HashMap<String, Int>()
        lists.lastOrNull()?.forEachIndexed { i, s -> if (s.url !in order) order[s.url] = i }
        return picked.sortedBy { order[it.url] ?: Int.MAX_VALUE }
    }

    fun start() {
        active = true
    }

    fun toggle(song: SongItem) {
        if (has(song)) picked.removeAll { it.url == song.url } else picked.add(song)
        active = picked.isNotEmpty()
    }

    fun selectAll() {
        val have = picked.mapTo(HashSet()) { it.url }
        lists.lastOrNull()?.let { list -> picked.addAll(list.distinctBy { it.url }.filter { it.url !in have }) }
    }

    fun clear() {
        picked.clear()
        active = false
    }

    fun register(list: List<SongItem>) {
        lists.add(list)
    }

    fun unregister(list: List<SongItem>) {
        val i = lists.indexOfLast { it === list }
        if (i >= 0) lists.removeAt(i)
    }
}

/** Lets "Select all" know which songs are on this page. */
@Composable
fun SelectableList(songs: List<SongItem>) {
    DisposableEffect(songs) {
        Selection.register(songs)
        onDispose { Selection.unregister(songs) }
    }
}

/** Tap plays, long press selects. While selecting, a tap selects too. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.songClick(song: SongItem, onClick: () -> Unit): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    background(if (Selection.active && Selection.has(song)) Color(0x331DB954) else Color.Transparent)
        .combinedClickable(
            onClick = { if (Selection.active) Selection.toggle(song) else onClick() },
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                focus.clearFocus()
                Selection.toggle(song)
            }
        )
}

@Composable
fun SelectionMark(song: SongItem, modifier: Modifier = Modifier) {
    val on = Selection.has(song)
    Icon(
        if (on) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
        if (on) "Selected" else "Not selected",
        modifier.padding(12.dp).size(24.dp),
        tint = if (on) green else Color.Gray
    )
}

/** Set by the app so pages in their own window can show the same bar. */
val LocalSelectionBar = staticCompositionLocalOf<@Composable () -> Unit> { {} }

/**
 * The bar shown while selecting, with its options sheet.
 * [source] is the list the songs can be removed from, or null if there is none.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(
    playlists: List<UserPlaylist>,
    source: String?,
    sourceName: String?,
    canMove: Boolean,
    onQueue: (List<SongItem>) -> Unit,
    onLike: (List<SongItem>) -> Unit,
    onDownload: (List<SongItem>) -> Unit,
    onAddTo: (UserPlaylist, List<SongItem>, Boolean) -> Unit,
    onRemove: (List<SongItem>) -> Unit
) {
    if (!Selection.active) return
    val context = LocalContext.current
    var options by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<Boolean?>(null) } // null: picker closed
    var creating by remember { mutableStateOf<Boolean?>(null) }
    BackHandler { Selection.clear() }

    fun finish(action: (List<SongItem>) -> Unit) {
        val songs = Selection.songs()
        options = false
        moving = null
        creating = null
        Selection.clear()
        action(songs)
    }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xFF282828)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = { Selection.clear() }) { Icon(Icons.Filled.Close, "Cancel", tint = Color.White) }
        Text("${Selection.count} selected", Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold)
        if (Selection.canSelectAll) TextButton(onClick = { Selection.selectAll() }) {
            Text("Select all", color = Color.White, fontSize = 13.sp)
        }
        Button(
            onClick = { options = true },
            enabled = Selection.count > 0,
            colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color.Black)
        ) { Text("Options", fontWeight = FontWeight.Bold) }
    }

    if (options) ModalBottomSheet(onDismissRequest = { options = false }, containerColor = Color(0xFF1F1F1F)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val songs = Selection.songs()
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                PlaylistCover(songs, 48.dp)
                Text("${songs.size} songs selected", Modifier.padding(start = 12.dp),
                    color = Color.White, fontWeight = FontWeight.Bold)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Color(0xFF333333))
            SheetRow(Icons.Filled.Share, "Share") {
                finish { list ->
                    val text = list.joinToString("\n") { "${it.title} - ${it.url}" }
                    context.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                        "Share songs"))
                }
            }
            SheetRow(Icons.Outlined.AddCircleOutline, "Add to Liked Songs") { finish(onLike) }
            SheetRow(Icons.AutoMirrored.Filled.PlaylistAdd, "Copy to playlist") { options = false; moving = false }
            if (canMove) SheetRow(Icons.AutoMirrored.Filled.DriveFileMove, "Move to playlist") {
                options = false
                moving = true
            }
            SheetRow(Icons.Filled.Download, "Download offline") { finish(onDownload) }
            SheetRow(Icons.Filled.AddToQueue, "Add to Queue") { finish(onQueue) }
            if (sourceName != null) SheetRow(Icons.Filled.Delete, "Remove from $sourceName") { finish(onRemove) }
        }
    }

    moving?.let { move ->
        AlertDialog(
            onDismissRequest = { moving = null },
            containerColor = Color(0xFF242424),
            title = { Text(if (move) "Move to playlist" else "Copy to playlist", color = Color.White) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    SheetRow(Icons.Filled.Add, "New playlist") { moving = null; creating = move }
                    playlists.filter { it.id != source }.forEach { playlist ->
                        SheetRow(Icons.AutoMirrored.Filled.QueueMusic, playlist.name) {
                            finish { onAddTo(playlist, it, move) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moving = null }) { Text("Cancel", color = Color.Gray) } }
        )
    }

    creating?.let { move ->
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = null },
            containerColor = Color(0xFF242424),
            title = { Text("New playlist", color = Color.White) },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Playlist name...") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = green))
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        val new = UserPlaylist(System.currentTimeMillis().toString(), name.trim())
                        finish { onAddTo(new, it, move) }
                    }
                }) { Text(if (move) "Create and move" else "Create and copy", color = green) }
            },
            dismissButton = { TextButton(onClick = { creating = null }) { Text("Cancel", color = Color.Gray) } }
        )
    }
}

@Composable
private fun SheetRow(icon: ImageVector, label: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = action).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color.LightGray)
        Text(label, Modifier.padding(start = 16.dp), color = Color.White)
    }
}