package com.example.mymusic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.app.DownloadManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.withResumed
import java.io.File
import android.content.*
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val LATEST = "https://api.github.com/repos/pedrosoronzie-stack/MyMusic/releases/latest"
private val green = Color(0xFF1DB954)

fun settingsPrefs(c: Context): SharedPreferences = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
private fun version(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"

@Composable
fun ProfileAvatar() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("account", Context.MODE_PRIVATE) }
    var photo by remember { mutableStateOf(prefs.getString("customPhoto", null) ?: prefs.getString("photo", null)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> photo = p.getString("customPhoto", null) ?: p.getString("photo", null) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val size = Modifier.size(30.dp).clip(CircleShape)
    if (photo.isNullOrEmpty()) Icon(Icons.Filled.AccountCircle, "Profile", size, tint = Color.White)
    else AsyncImage(model = photo, contentDescription = "Profile", modifier = size,
        contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}

private data class Update(val tag: String, val apk: String)

private fun newer(a: String, b: String): Boolean {
    fun parts(v: String) = v.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
    val x = parts(a)
    val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}

// Returns null when already up to date
private suspend fun findUpdate(context: Context): Update? = withContext(Dispatchers.IO) {
    OkHttpClient().newCall(Request.Builder().url(LATEST).build()).execute().use { r ->
        if (r.code == 404) return@use null // no releases yet
        check(r.isSuccessful) { "GitHub returned ${r.code}" }
        val json = JSONObject(r.body!!.string())
        val tag = json.getString("tag_name")
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it).getString("browser_download_url") }
            .firstOrNull { it.endsWith(".apk") }
        if (apk != null && newer(tag, version(context))) Update(tag, apk) else null
    }
}

private suspend fun install(context: Context, update: Update, onProgress: (Long, Long) -> Unit) {
    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    // Remove an earlier copy of this version
    File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "FreeFy-${update.tag}.apk").delete()
    val id = manager.enqueue(
        DownloadManager.Request(Uri.parse(update.apk)).setTitle("FreeFy ${update.tag}")
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "FreeFy-${update.tag}.apk")
    )
    while (true) {
        delay(400)
        val status = manager.query(DownloadManager.Query().setFilterById(id)).use {
            if (!it.moveToFirst()) return@use DownloadManager.STATUS_FAILED
            onProgress(
                it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            )
            it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        }
        if (status == DownloadManager.STATUS_FAILED) error("Download failed")
        if (status == DownloadManager.STATUS_SUCCESSFUL) break
    }
    val installer = Intent(Intent.ACTION_VIEW)
        .setDataAndType(manager.getUriForDownloadedFile(id), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    val activity = context as? ComponentActivity
    if (activity != null) activity.lifecycle.withResumed { context.startActivity(installer) }
    else context.startActivity(installer)
}

/** manual = true shows "up to date" and errors; the launch check stays silent. */
@Composable
fun UpdateDialog(manual: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Update?>(null) }
    var status by remember { mutableStateOf("Checking for updates...") }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableLongStateOf(0L) }
    var total by remember { mutableLongStateOf(0L) }
    var started by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        try {
            update = findUpdate(context)
            status = update?.let { "Version ${it.tag} is available." } ?: "You're on the latest version."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Couldn't check: ${e.message}"
        }
    }
    if (!manual && update == null) return
    fun download(found: Update) {
        busy = true
        done = 0L
        total = 0L
        started = System.currentTimeMillis()
        status = "Downloading..."
        scope.launch {
            try {
                install(context, found) { d, t -> done = d; total = t }
                status = "Ready! Follow the install prompt."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Update failed: ${e.message}"
            }
            busy = false
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF1F4D36), Color(0xFF181818))))
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.size(64.dp).background(green, CircleShape), Alignment.Center) {
                Text("↓", color = Color.Black, style = MaterialTheme.typography.headlineLarge)
            }
            Text(if (update != null) "New update" else "App update", Modifier.padding(top = 16.dp),
                color = Color.White, style = MaterialTheme.typography.headlineSmall)
            Text(status, Modifier.padding(top = 8.dp), color = Color.LightGray,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (busy) {
                val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(8.dp),
                    color = green, trackColor = Color(0xFF333333)
                )
                val elapsed = System.currentTimeMillis() - started
                val left = if (done > 0 && total > 0) (total - done) * elapsed / done / 1000 else -1L
                Text("${(fraction * 100).toInt()}%", color = Color.White,
                    style = MaterialTheme.typography.titleLarge)
                if (left >= 0) Text(
                    "%.1f of %.1f MB • about %d s left".format(done / 1e6, total / 1e6, left),
                    color = Color.Gray, style = MaterialTheme.typography.bodySmall
                )
            } else {
                update?.let { found ->
                    Button(
                        onClick = { download(found) },
                        modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(50.dp),
                        colors = ButtonDefaults.buttonColors(green, Color.Black)
                    ) { Text("Update now") }
                }
                TextButton(onClick = onDismiss) { Text(if (update != null) "Later" else "Close", color = Color.LightGray) }
            }
        }
    }
}

private const val HOUR = 60 * 60 * 1000L

// Its own file, so switching accounts doesn't reset it
private fun updatePrefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)

@Composable
fun LaunchUpdateCheck() {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var asked = false
        var installed = ""
        while (true) {
            val settings = settingsPrefs(context)
            val notify = settings.getBoolean("autoUpdate", true)
            val auto = settings.getBoolean("autoInstall", true)
            try {
                if (notify || auto) {
                    val found = findUpdate(context)
                    val prefs = updatePrefs(context)
                    if (found == null) prefs.edit().remove("firstSeenUpdateAt").apply()
                    else {
                        var since = prefs.getLong("firstSeenUpdateAt", 0L)
                        if (since == 0L) {
                            since = System.currentTimeMillis()
                            prefs.edit().putLong("firstSeenUpdateAt", since).apply()
                        }
                        if (auto && System.currentTimeMillis() - since >= HOUR) {
                            // Ask once per version each time the app is opened
                            if (installed != found.tag) {
                                show = false
                                install(context, found) { _, _ -> }
                                installed = found.tag
                            }
                        } else if (notify && !asked) {
                            asked = true
                            show = true
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline or GitHub is busy: try again later
            }
            delay(HOUR)
        }
    }
    if (show) UpdateDialog(manual = false) { show = false }
    WhatsNewDialog()
}

private suspend fun releaseNotes(versionName: String): String? = withContext(Dispatchers.IO) {
    try {
        val url = LATEST.removeSuffix("/latest") + "?per_page=20"
        OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use { r ->
            val releases = org.json.JSONArray(r.body!!.string())
            (0 until releases.length()).map { releases.getJSONObject(it) }
                .firstOrNull { it.getString("tag_name").removePrefix("v") == versionName }
                ?.optString("body")
                ?.replace("\r", "")
                ?.replace("**", "")
                ?.replace(Regex("(?m)^#+\\s*"), "")
                ?.replace(Regex("(?m)^\\s*[-*]\\s+"), "• ")
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != "null" }
        }
    } catch (_: Exception) {
        null
    }
}

/** Shown once after the app has been updated. */
@Composable
private fun WhatsNewDialog() {
    val context = LocalContext.current
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    @Suppress("DEPRECATION")
    val code = remember { info.versionCode }
    var show by remember {
        val prefs = updatePrefs(context)
        val last = prefs.getInt("lastSeenVersionCode", 0)
        // Nothing recorded: tell updated installs, but not brand new ones
        val updated = if (last == 0) info.firstInstallTime != info.lastUpdateTime else code > last
        if (!updated) prefs.edit().putInt("lastSeenVersionCode", code).apply()
        mutableStateOf(updated)
    }
    if (!show) return
    val name = info.versionName.orEmpty()
    val notes by produceState("• Bug fixes and improvements") { releaseNotes(name)?.let { value = it } }
    fun close() {
        updatePrefs(context).edit().putInt("lastSeenVersionCode", code).apply()
        show = false
    }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text("FreeFy just updated to v$name") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) { Text(notes) }
        },
        confirmButton = { TextButton(onClick = ::close) { Text("Got it", color = green) } }
    )
}

@Composable
private fun MenuRow(label: String, onClick: () -> Unit) =
    Text(label, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp))

@Composable
private fun SettingSwitch(label: String, key: String) {
    val prefs = settingsPrefs(LocalContext.current)
    var on by remember { mutableStateOf(prefs.getBoolean(key, true)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, { on = it; prefs.edit().putBoolean(key, it).apply() })
    }
}

@Composable
fun ProfileMenu(
    plays: Map<String, Pair<SongItem, Int>>,
    likedCount: Int,
    onClearSearches: () -> Unit,
    onClearRecent: () -> Unit,
    onImport: (List<UserPlaylist>) -> Unit,
    onDismiss: () -> Unit,
    playlists: List<UserPlaylist>,
    recent: List<SongItem>,
    onPlay: (SongItem) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onPlayFrom: (SongItem, List<SongItem>) -> Unit,
    onSavePlaylist: (UserPlaylist) -> Unit
) {
    val context = LocalContext.current
    var home by remember { mutableStateOf("drawer") }
    var page by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val account = context.getSharedPreferences("account", 0)
    val name = account.getString("customName", null) ?: account.getString("name", null) ?: "Listener"
    val photo = account.getString("customPhoto", null) ?: account.getString("photo", null)
    val back = { page = null }

    @Composable
    fun BigAvatar(size: Int) {
        val shape = Modifier.size(size.dp).clip(CircleShape).background(Color(0xFFB39DDB))
        if (photo.isNullOrEmpty()) Box(shape, Alignment.Center) {
            Text(name.take(1), color = Color.Black, fontSize = (size / 2).sp, fontWeight = FontWeight.Bold)
        } else AsyncImage(model = photo, contentDescription = null, modifier = shape,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    }

    @Composable
    fun DrawerRow(icon: ImageVector, label: String, target: String) {
        Row(Modifier.fillMaxWidth().clickable { page = target }.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Icon(icon, null, tint = Color.White)
            Text(label, Modifier.padding(start = 16.dp), color = Color.White)
        }
    }

    Dialog(
        onDismissRequest = { if (home == "profile") home = "drawer" else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        if (home == "drawer") Box(Modifier.fillMaxSize().clickable(onClick = onDismiss)) {
            AnimatedVisibility(shown, enter = slideInHorizontally { -it }) {
                Column(Modifier.fillMaxHeight().fillMaxWidth(0.85f).background(Color(0xFF1F1F1F))
                    .clickable(enabled = false) {}.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().clickable { home = "profile" }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        BigAvatar(56)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("View profile", color = Color.Gray, fontSize = 13.sp)
                        }
                    }
                    HorizontalDivider()
                    DrawerRow(Icons.Filled.Add, "Import YouTube playlists", "import")
                    DrawerRow(Icons.Filled.SwitchAccount, "Switch account", "switch")
                    DrawerRow(Icons.Filled.People, "Friends", "friends")
                    DrawerRow(Icons.Filled.Insights, "Listening stats", "Statistics")
                    DrawerRow(Icons.Filled.History, "Recents", "Recents")
                    DrawerRow(Icons.Filled.Campaign, "Your updates", "update")
                    DrawerRow(Icons.Filled.Settings, "Settings and privacy", "Settings")
                    Spacer(Modifier.weight(1f))
                    Text("FreeFy version ${version(context)}", Modifier.padding(16.dp), color = Color.Gray)
                }
            }
        } else LazyColumn(Modifier.fillMaxSize().background(Color(0xFF121212))) {
            item {
                Column(Modifier.background(Brush.verticalGradient(listOf(Color(0xFF8A739E), Color(0xFF121212))))
                    .fillMaxWidth().statusBarsPadding().padding(16.dp)) {
                    IconButton(onClick = { home = "drawer" }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                    }
                    Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        BigAvatar(100)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text("${playlists.size} playlists • $likedCount liked", color = Color.LightGray, fontSize = 13.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { page = "edit" }) { Text("Edit", color = Color.White) }
                        IconButton(onClick = { page = "Settings" }) { Icon(Icons.Filled.Settings, "Settings", tint = Color.LightGray) }
                        IconButton(onClick = { page = "Statistics" }) { Icon(Icons.Filled.MoreVert, "Stats", tint = Color.LightGray) }
                    }
                    Text("Playlists", Modifier.padding(top = 20.dp), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
            items(playlists) { p ->
                Row(Modifier.fillMaxWidth().clickable { onOpenPlaylist(p.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCover(p.songs, 56.dp, p.cover)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(p.name, color = Color.White)
                        Text("${p.songs.size} songs", color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    when (val current = page) {
        null -> {}
        "edit" -> EditProfileDialog(back)
        "import" -> LaunchedEffect(Unit) {
            ImportRequest.link = ""
            page = null
        }
        "account" -> {
            val signedIn = remember { context.getSharedPreferences("account", 0).getString("name", null) != null }
            if (signedIn) LaunchedEffect(Unit) { page = "import" }
            else AuthFlow(false, onImport, onGuest = back, onClose = back)
        }
        "switch" -> SwitchAccountDialog(onImport, back)
        "friends" -> FriendsScreen(playlists, { song, queue -> onPlayFrom(song, queue); onDismiss() },
            onSavePlaylist, back)
        "update" -> UpdateDialog(manual = true, onDismiss = back)
        "Statistics" -> StatsPage(back)
        "Recents" -> RecentsPage(back) { onPlay(it); onDismiss() }
        else -> SettingsPage(back, { page = it }, onClearSearches, onClearRecent) {
            signOut(context)
            onDismiss()
        }
    }
}