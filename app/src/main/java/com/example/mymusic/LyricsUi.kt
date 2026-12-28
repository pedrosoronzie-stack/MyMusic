package com.example.mymusic

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Preview card under the player controls; expands to full screen. */
@Composable
fun LyricsCard(
    song: SongItem, durationMs: Long, position: () -> Long, onSeek: (Long) -> Unit,
    full: Boolean, onFull: (Boolean) -> Unit, onReveal: () -> Unit,
    isPlaying: Boolean, onTogglePlay: () -> Unit, onShare: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val seconds = if (song.durationSeconds > 0) song.durationSeconds else durationMs / 1000
    var lyrics by remember(song.url) { mutableStateOf<Lyrics?>(null) }
    var menu by remember { mutableStateOf(false) }
    // Stays true until the closing animation has finished
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = full
    var searching by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(song.url, seconds > 0) {
        if (seconds > 0) lyrics = LyricsRepo.load(context, song, seconds)
    }
    LaunchedEffect(song.url) {
        while (true) {
            now = position()
            delay(250)
        }
    }
    fun use(new: Lyrics) {
        lyrics = new
        LyricsRepo.save(context, song.url, new)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching {
            val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            use(if (parseLrc(text).isEmpty()) Lyrics(plain = text, source = "Your file")
            else Lyrics(synced = text, source = "Your file"))
        }
    }

    val l = lyrics
    val lines = l?.lines.orEmpty()
    val active = lines.indexOfLast { it.timeMs + (l?.offsetMs ?: 0) <= now }
    val color = rememberCoverColor(song.thumbnailUrl)

    @Composable
    fun Tools() = Row {
        TextButton(onClick = { searching = true }) { Text("Search", color = Color.White) }
        TextButton(onClick = { picker.launch("*/*") }) { Text("Import .lrc", color = Color.White) }
    }

    // Only the title peeks under the player; tapping it scrolls the whole card into view
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(16.dp)).background(color)
        .clickable(onClick = onReveal).padding(16.dp)) {
        Text("Lyrics preview", Modifier.padding(bottom = 16.dp), color = Color.White, fontSize = 15.sp,
            fontWeight = FontWeight.Bold)
        val dim = Color.White.copy(alpha = 0.6f)
        when {
            l == null -> Text("Looking for lyrics...", color = Color.White)
            l.isEmpty -> Text("No synced lyrics available", color = Color.White)
            lines.isEmpty() -> Text(l.plain, color = Color.White, fontSize = 20.sp, lineHeight = 30.sp,
                fontWeight = FontWeight.Bold, maxLines = 8)
            else -> lines.drop((active - 2).coerceAtLeast(0)).take(6).forEach {
                Text(it.text.ifEmpty { "♪" }, Modifier.padding(vertical = 7.dp), fontSize = 20.sp,
                    lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                    color = if (it == lines.getOrNull(active)) Color.White else dim)
            }
        }
        Button(onClick = { onFull(true) }, Modifier.padding(top = 16.dp),
            colors = ButtonDefaults.buttonColors(Color.White, Color.Black)) {
            Text("Show lyrics", fontWeight = FontWeight.Bold)
        }
    }

    if (shown.currentState || shown.targetState) Dialog(onDismissRequest = { onFull(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val list = rememberLazyListState()
        LaunchedEffect(active) { if (active >= 0) list.animateScrollToItem((active - 3).coerceAtLeast(0)) }
        fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
        AnimatedVisibility(
            shown,
            enter = slideInVertically(tween(420, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(250)),
            exit = slideOutVertically(tween(320, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(320))
        ) {
            Column(Modifier.fillMaxSize().background(color).statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onFull(false) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Close", Modifier.size(30.dp), tint = Color.White)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(song.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1)
                        Text(song.artist, color = Color.White, fontSize = 13.sp, maxLines = 1)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Color.White) }
                        DropdownMenu(menu, { menu = false }) {
                            fun nudge(ms: Long) { l?.let { use(it.copy(offsetMs = it.offsetMs + ms)) } }
                            DropdownMenuItem({ Text("Search lyrics") }, { menu = false; searching = true })
                            DropdownMenuItem({ Text("Import .lrc") }, { menu = false; picker.launch("*/*") })
                            DropdownMenuItem({ Text("Show lyrics 5s sooner") }, { nudge(-5000) })
                            DropdownMenuItem({ Text("Show lyrics 5s later") }, { nudge(5000) })
                            DropdownMenuItem({ Text("Offset ${(l?.offsetMs ?: 0) / 1000}s • ${l?.source.orEmpty()}") },
                                { }, enabled = false)
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp), list,
                    contentPadding = PaddingValues(vertical = 24.dp)) {
                    if (l == null || lines.isEmpty()) item {
                        Text(if (l == null) "Looking for lyrics..." else l.plain.ifEmpty { "No synced lyrics available" },
                            color = Color.White, fontSize = 22.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                        if (l != null && l.isEmpty) Tools()
                    }
                    itemsIndexed(lines) { i, line ->
                        val tone by animateColorAsState(
                            if (i == active) Color.White else Color.White.copy(alpha = 0.5f), tween(300), label = "line")
                        // The line being sung grows, then shrinks back as the next one takes over
                        val zoom by animateFloatAsState(
                            if (i == active) 1.15f else 1f,
                            spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow), label = "zoom")
                        Text(line.text.ifEmpty { "♪" },
                            // Narrower than the screen, so the zoomed line isn't cut off
                            Modifier.fillMaxWidth(0.86f).graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                transformOrigin = TransformOrigin(0f, 0.5f)
                            }.clickable {
                                val target = (line.timeMs + (l?.offsetMs ?: 0)).coerceAtLeast(0)
                                onSeek(target)
                                now = target
                            }.padding(vertical = 10.dp),
                            color = tone, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                    }
                }
                val total = (seconds * 1000).coerceAtLeast(1)
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Slider(
                        value = now.coerceIn(0, total).toFloat(),
                        onValueChange = { now = it.toLong(); onSeek(now) },
                        valueRange = 0f..total.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f))
                    )
                    Row {
                        Text(clock(now), Modifier.weight(1f), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                        Text(clock(total), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                    }
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        Box(Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(Color.White)
                            .clickable(onClick = onTogglePlay), Alignment.Center) {
                            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play or pause",
                                Modifier.size(36.dp), tint = Color.Black)
                        }
                        IconButton(onClick = onShare, modifier = Modifier.align(Alignment.CenterEnd)) {
                            Icon(Icons.Filled.Share, "Share", tint = Color.White)
                        }
                    }
                }
            }
        }
    }

    if (searching) {
        var query by remember { mutableStateOf(cleanTitle(song.title)) }
        var results by remember { mutableStateOf(emptyList<JSONObject>()) }
        var status by remember { mutableStateOf("") }
        fun go() = scope.launch {
            status = "Searching..."
            results = runCatching { LyricsRepo.search(query) }.getOrDefault(emptyList())
            status = if (results.isEmpty()) "Nothing found" else ""
        }
        AlertDialog(
            onDismissRequest = { searching = false },
            title = { Text("Search lyrics") },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true)
                    Text(status)
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(results) { r ->
                            val synced = if (r.isNull("syncedLyrics")) "plain" else "synced"
                            Text("${r.optString("trackName")} • ${r.optString("artistName")} ($synced)",
                                Modifier.fillMaxWidth().clickable {
                                    use(LyricsRepo.toLyrics(r))
                                    searching = false
                                }.padding(vertical = 10.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { go() }) { Text("Search") } },
            dismissButton = { TextButton(onClick = { searching = false }) { Text("Cancel") } }
        )
    }
}