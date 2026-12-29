package com.example.mymusic

import android.app.Activity
import com.google.firebase.auth.FirebaseAuth
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val bg = Color(0xFF121212)
private val tile = Color(0xFF242424)
private val green = Color(0xFF1DB954)

// Days since 1970 in the phone's time zone
fun dayOf(ms: Long) = (ms + TimeZone.getDefault().getOffset(ms)) / 86_400_000
private fun date(ms: Long, pattern: String) = SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
            Box(Modifier.fillMaxWidth().padding(4.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                Text(title, Modifier.align(Alignment.Center), color = Color.White, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 16.dp, bottom = 8.dp),
    color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)

@Composable
private fun SongLine(song: SongItem, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().songClick(song, onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model = song.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(58.dp).clip(RoundedCornerShape(4.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(song.title, color = Color.White, maxLines = 1)
            Text(detail, color = Color.Gray, fontSize = 13.sp, maxLines = 1)
        }
        if (Selection.active) SelectionMark(song) else Icon(Icons.Filled.PlayCircle, "Play", tint = Color.Gray)
    }
}

@Composable
fun RecentsPage(onBack: () -> Unit, onPlay: (SongItem) -> Unit) {
    val context = LocalContext.current
    val history = remember { LibraryStore(context).history().asReversed() }
    val today = dayOf(System.currentTimeMillis())
    SelectableList(remember(history) { history.map { it.first }.distinctBy { it.url } })
    DisposableEffect(Unit) { onDispose { Selection.clear() } }
    Page("Recents", onBack) {
        if (history.isEmpty()) Text("Songs you play will show up here.", Modifier.padding(16.dp), color = Color.Gray)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp)) {
            history.groupBy { dayOf(it.second) }.forEach { (day, plays) ->
                item {
                    Heading(when (day) {
                        today -> "Today"
                        today - 1 -> "Yesterday"
                        else -> date(plays.first().second, "EEEE, MMM d")
                    })
                }
                // One row per song per day, with how often it played
                items(plays.groupBy { it.first.url }.values.toList()) { same ->
                    val (song, time) = same.first()
                    val count = if (same.size > 1) "${same.size} plays • " else ""
                    SongLine(song, "$count${song.artist} • ${date(time, "h:mm a")}") { onPlay(song) }
                }
            }
        }
        Box(Modifier.navigationBarsPadding()) { Column { LocalSelectionBar.current() } }
    }
}

@Composable
private fun StatCard(label: String, value: String, art: String?, round: Boolean = false) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(tile).padding(12.dp)) {
        Text(label, color = Color.LightGray, fontSize = 12.sp)
        Text(value, color = Color.White, fontSize = if (art == null) 44.sp else 17.sp,
            fontWeight = FontWeight.ExtraBold, maxLines = 2)
        if (art != null) AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.padding(top = 8.dp).fillMaxWidth().aspectRatio(1f)
                .clip(if (round) CircleShape else RoundedCornerShape(4.dp)))
    }
}

@Composable
fun StatsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { LibraryStore(context) }
    val history = remember { store.history() }
    // Weeks start on Monday; day 0 (Jan 1 1970) was a Thursday
    fun weekStart(day: Long) = day - (day + 3) % 7
    val thisWeek = weekStart(dayOf(System.currentTimeMillis()))
    fun minutes(start: Long) = (start until start + 7).sumOf { store.listened(it) } / 60
    fun range(start: Long) =
        "${date(start * 86_400_000 + 43_200_000, "MMM d")} – ${date((start + 6) * 86_400_000 + 43_200_000, "MMM d")}"
    val week = history.filter { weekStart(dayOf(it.second)) == thisWeek }.map { it.first }
    val topSong = week.groupBy { it.url }.values.maxByOrNull { it.size }
    val topArtist = week.groupBy { it.artist }.values.maxByOrNull { it.size }

    Page("Listening stats", onBack) {
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            item {
                Heading("This week")
                Text(range(thisWeek), color = Color.Gray, modifier = Modifier.padding(bottom = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatCard("Minutes listened", "${minutes(thisWeek)}", null)
                        if (topSong != null) StatCard("Top song", topSong[0].title, topSong[0].thumbnailUrl)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (topArtist != null) StatCard("Top artist", topArtist[0].artist, topArtist[0].thumbnailUrl, true)
                        StatCard("Songs played", "${week.size}", null)
                    }
                }
                Heading("Past weeks")
            }
            items((1..4).map { thisWeek - it * 7 }) { start ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(8.dp))
                    .background(tile).padding(14.dp)) {
                    Text(range(start), color = Color.White, fontWeight = FontWeight.Bold)
                    val mins = minutes(start)
                    Text(if (mins == 0L) "No listening stats for this week" else "$mins minutes listened",
                        color = Color.Gray, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun ToggleTile(icon: ImageVector, label: String, key: String, modifier: Modifier) {
    val prefs = settingsPrefs(LocalContext.current)
    var on by remember { mutableStateOf(prefs.getBoolean(key, false)) }
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(tile)
        .clickable { on = !on; prefs.edit().putBoolean(key, on).apply() }.padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (on) green else Color.White)
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(if (on) "On" else "Off", color = if (on) green else Color.Gray, fontSize = 12.sp)
    }
}

@Composable
private fun Line(icon: ImageVector?, title: String, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 16.dp), tint = Color.White)
        Column {
            Text(title, color = Color.White, fontSize = 16.sp)
            Text(detail, color = Color.Gray, fontSize = 13.sp)
        }
    }
}

private class Item(
    val section: String, val group: String, val title: String, val subtitle: String,
    val key: String? = null, val default: Boolean = true, val enabled: Boolean = true,
    val onClick: (() -> Unit)? = null
)

@Composable
private fun SettingRow(item: Item) {
    val prefs = settingsPrefs(LocalContext.current)
    var on by remember(item.title) { mutableStateOf(item.key != null && prefs.getBoolean(item.key, item.default)) }
    fun flip() {
        on = !on
        prefs.edit().putBoolean(item.key ?: return, on).apply()
    }
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = item.enabled && (item.key != null || item.onClick != null)) {
                if (item.key != null) flip() else item.onClick?.invoke()
            }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(item.title, color = if (item.enabled) Color.White else Color.Gray, fontSize = 16.sp)
            Text(item.subtitle, color = Color.Gray, fontSize = 13.sp)
        }
        if (item.key != null) Switch(on, { flip() }, enabled = item.enabled, colors = SwitchDefaults.colors(
            checkedTrackColor = green, checkedThumbColor = Color.White,
            uncheckedTrackColor = Color(0xFF535353), uncheckedThumbColor = Color.White,
            uncheckedBorderColor = Color.Transparent
        ))
    }
}

@Composable
private fun CrossfadeSlider() {
    val prefs = settingsPrefs(LocalContext.current)
    var seconds by remember {
        mutableFloatStateOf(prefs.getInt("crossSec", if (prefs.getBoolean("fade", true)) 5 else 0).toFloat())
    }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row {
            Text("Crossfade", Modifier.weight(1f), color = Color.White, fontSize = 16.sp)
            Text(if (seconds.toInt() == 0) "Off" else "${seconds.toInt()}s", color = green)
        }
        Text("Blend the end of one song into the next", color = Color.Gray, fontSize = 13.sp)
        Slider(
            value = seconds,
            onValueChange = {
                seconds = it.roundToInt().toFloat()
                prefs.edit().putInt("crossSec", seconds.toInt()).apply()
            },
            valueRange = 0f..12f,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = green,
                inactiveTrackColor = Color(0xFF535353))
        )
        Row {
            Text("0s", Modifier.weight(1f), color = Color.Gray, fontSize = 12.sp)
            Text("12s", color = Color.Gray, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E1E1E)), content = content)

@Composable
fun SettingsPage(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onClearSearches: () -> Unit,
    onClearRecent: () -> Unit,
    onLogOut: () -> Unit
) {
    val context = LocalContext.current
    var section by remember { mutableStateOf("") }
    var query by remember { mutableStateOf<String?>(null) } // null = search closed
    var equalizer by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf(false) }
    var charts by remember { mutableStateOf(false) }
    var translateTo by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    val account = context.getSharedPreferences("account", 0)
    val email = account.getString("email", null)
    val username = account.getString("customName", null) ?: account.getString("name", null)
    val signedIn = !email.isNullOrEmpty()
    val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName

    val items = buildList {
        fun row(s: String, g: String, t: String, sub: String, key: String? = null, def: Boolean = true,
                enabled: Boolean = true, onClick: (() -> Unit)? = null) =
            add(Item(s, g, t, sub, key, def, enabled, onClick))
        if (signedIn) {
            row("Account", "Account details", "Username", username.orEmpty())
            row("Account", "Account details", "Email address", email.orEmpty())
            if (hasPassword()) {
                row("Account", "Account details", "Password", "••••••••")
                row("Account", "Manage", "Change password", "Needs your current password",
                    onClick = { password = true })
            } else {
                row("Account", "Account details", "Password", "Not set. You sign in with Google")
                row("Account", "Manage", "Set a password", "We'll email you a link to create one", onClick = {
                    FirebaseAuth.getInstance().sendPasswordResetEmail(email.orEmpty()).addOnCompleteListener {
                        note = if (it.isSuccessful) "Check your email (and spam) for the link. Then log in again."
                        else authError(it.exception)
                    }
                })
            }
            row("Account", "Manage", "Edit profile", "Name and photo", onClick = { onOpen("edit") })
            row("Account", "Manage", "Sync playlists", "Bring in your YouTube playlists", onClick = { onOpen("account") })
            row("Account", "Manage", "Log out", "Your library stays saved for next time", onClick = onLogOut)
        } else {
            row("Account", "Guest mode", "Log in or sign up", "Email or Google",
                onClick = { onOpen("account") })
            row("Account", "Guest mode", "Edit profile", "Name and photo", onClick = { onOpen("edit") })
        }
        row("Playback", "Track transitions", "Gapless playback",
            "No pause between songs when crossfade is off", "gapless")
        row("Playback", "Listening controls", "Autoplay", "Play similar songs when your queue ends", "autoplay")
        row("Playback", "Listening controls", "Mono audio", "Left and right speakers play the same audio", "mono", false)
        row("Playback", "Listening controls", "Device broadcast status",
            "Let other apps see what you're playing", "broadcast", false)
        row("Playback", "Listening controls", "Equalizer", "Bass, vocal, treble", onClick = { equalizer = true })
        row("Playback", "Lyrics", "Translate lyrics", "Shows a translation under each line", "translateLyrics", false)
        row("Playback", "Lyrics", "Translation language",
            TranslationSettings.label(TranslationSettings.target(context)), onClick = { translateTo = true })
        row("Playback", "Charts", "Top chart source", ChartSettings.label, onClick = { charts = true })
        row("Playback", "Video controls", "Larger video in Now Playing Bar", "Coming with music videos",
            "bigVideo", false, false)
        row("Playback", "Video controls", "Picture in picture", "Coming with music videos", "pip", false, false)
        row("Privacy", "History", "Clear search history", "Removes your recent searches",
            onClick = { onClearSearches(); note = "Search history cleared" })
        row("Privacy", "History", "Clear recently played", "Also clears Recents and weekly top songs",
            onClick = { onClearRecent(); LibraryStore(context).clearHistory(); note = "Recently played cleared" })
        row("Privacy", "Downloads", "Sync downloaded songs to database",
            if (signedIn) "Saves title, artist and time to your account. Audio stays on this phone"
            else "Log in to use this", SYNC_DOWNLOADS, false, signedIn)
        row("About", "App", "Version", "FreeFy $version")
        row("About", "App", "Check for updates", "From GitHub", onClick = { onOpen("update") })
        row("About", "App", "Check for updates on launch", "Tell me when there's a new version", "autoUpdate")
        row("About", "App", "Auto-update after 24 hours",
            "Downloads a waiting update, then asks you to install it", "autoInstall")
    }
    val typed = query
    val shown = when {
        !typed.isNullOrBlank() -> items.filter { "${it.title} ${it.subtitle} ${it.group}".contains(typed, true) }
        else -> items.filter { it.section == section }
    }

    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        fun back() {
            when {
                query != null -> query = null
                section.isNotEmpty() -> { section = ""; note = "" }
                else -> onBack()
            }
        }
        BackHandler { back() }
        Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { back() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
                if (typed != null) OutlinedTextField(typed, { query = it }, Modifier.weight(1f),
                    placeholder = { Text("Search settings") }, singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, focusedBorderColor = green))
                else Text(section.ifEmpty { "Settings" }, Modifier.weight(1f), color = Color.White,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                IconButton(onClick = { query = if (query == null) "" else null }) {
                    Icon(if (typed == null) Icons.Filled.Search else Icons.Filled.Close, "Search", tint = Color.White)
                }
            }
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                item {
                    if (section.isEmpty() && typed.isNullOrBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ToggleTile(Icons.Filled.DataUsage, "Data saver", "dataSaver", Modifier.weight(1f))
                            ToggleTile(Icons.Filled.VisibilityOff, "Private session", "private", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(16.dp))
                        Line(Icons.Filled.AccountCircle, "Account", if (signedIn) email.orEmpty() else "Guest mode") {
                            section = "Account"
                        }
                        Line(Icons.Filled.VolumeUp, "Playback", "Crossfade • Gapless • Autoplay") { section = "Playback" }
                        Line(Icons.Filled.Lock, "Privacy", "Search history • Recently played") { section = "Privacy" }
                        Line(Icons.Filled.Info, "About", "Version • Updates") { section = "About" }
                    }
                    val showSlider = if (typed.isNullOrBlank()) section == "Playback"
                    else "crossfade track transitions".contains(typed, true)
                    if (showSlider) {
                        Heading("Track transitions")
                        Group { CrossfadeSlider() }
                        Spacer(Modifier.height(8.dp))
                    }
                    shown.groupBy { it.group }.forEach { (group, rows) ->
                        // The transitions header is already above the slider
                        if (!(showSlider && group == "Track transitions")) Heading(group)
                        Group {
                            rows.forEachIndexed { i, row ->
                                if (i > 0) HorizontalDivider(color = Color(0xFF2E2E2E))
                                SettingRow(row)
                            }
                        }
                    }
                    Text(note, Modifier.padding(top = 12.dp), color = green)
                }
            }
        }
    }
    if (equalizer) EqualizerDialog { equalizer = false }
    if (password) ChangePasswordDialog { password = false }
    if (charts) ChartDialog { charts = false }
    if (translateTo) TranslationLanguageDialog { translateTo = false }
}

/** First-launch sign-in screen. */
@Composable
fun WelcomeScreen(recheck: Boolean, onImport: (List<UserPlaylist>) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { settingsPrefs(context) }
    val account = remember { context.getSharedPreferences("account", 0) }
    var show by remember { mutableStateOf(!prefs.getBoolean("welcomed", false) && account.getString("name", null) == null) }
    var signUp by remember { mutableStateOf<Boolean?>(null) } // null = closed
    var google by remember { mutableStateOf(false) }
    LaunchedEffect(recheck) {
        if (!recheck) show = !prefs.getBoolean("welcomed", false) && account.getString("name", null) == null
    }
    if (!show) return
    fun done() {
        prefs.edit().putBoolean("welcomed", true).apply()
        show = false
    }
    // Back leaves the app instead of slipping past this screen
    Dialog(onDismissRequest = { (context as? Activity)?.moveTaskToBack(true) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1F4D36), bg, bg))).padding(28.dp),
            Arrangement.Bottom, Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            Icon(Icons.Filled.GraphicEq, null, Modifier.size(72.dp), tint = green)
            Text("All your songs.\nFree on FreeFy.", Modifier.padding(vertical = 24.dp), color = Color.White,
                fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Button(onClick = { google = true }, Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(Color.White, Color.Black)) {
                Text("G", color = Color(0xFF4285F4), fontSize = 20.sp, fontWeight = FontWeight.Black)
                Text("  Continue with Google", fontWeight = FontWeight.Bold)
            }
            Button(onClick = { signUp = true }, Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp),
                colors = ButtonDefaults.buttonColors(green, Color.Black)) {
                Text("Sign up with email", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = { signUp = false }, Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp)) {
                Text("Log in with email", color = Color.White, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = ::done) { Text("Continue as guest", color = Color.Gray) }
            Spacer(Modifier.height(32.dp))
        }
    }
    if (google) AccountDialog(onDismiss = { google = false }, onImport = onImport,
        onGuest = { google = false; done() }, startGoogle = true)
    signUp?.let { start ->
        AuthFlow(start, onImport, onGuest = { signUp = null; done() }, onClose = { signUp = null })
    }
}