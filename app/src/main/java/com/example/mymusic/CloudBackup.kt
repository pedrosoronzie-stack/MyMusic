package com.example.mymusic

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.FirebaseDatabase
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray

private const val BACKUP_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"

/** Things that belong to this phone, not to the account. */
private val phoneOnly = setOf("libraryOwner", "welcomed", "lastAccount")

/**
 * Mirrors the library (likes, playlists, recents, stats, searches) and the settings to
 * users/{uid}/backup. Downloaded audio is never uploaded.
 */
object CloudBackup {
    private val handler = Handler(Looper.getMainLooper())
    private var uid: String? = null
    private var sources = emptyMap<String, SharedPreferences>()
    private val listeners = mutableListOf<Pair<SharedPreferences, SharedPreferences.OnSharedPreferenceChangeListener>>()
    private var scheduled = false
    private val queued = mutableSetOf<String>()

    private fun currentUid() = FirebaseAuth.getInstance().currentUser?.uid

    private fun folder(user: String) =
        FirebaseDatabase.getInstance(BACKUP_URL).getReference("users").child(user).child("backup")

    // Survives restarts, so changes made offline are still uploaded later
    private fun dirty(context: Context, user: String) = context.getSharedPreferences("cloudDirty_$user", 0)

    // Never included in Android's own backup, so a reinstall always restores
    private fun marker(context: Context) = File(context.noBackupFilesDir, "cloudRestored")

    fun isRestored(context: Context, user: String) =
        runCatching { marker(context).readText() == user }.getOrDefault(false)

    fun forgetRestore(context: Context) {
        stop()
        marker(context).delete()
    }

    private fun prefsFor(context: Context) = mapOf(
        "library" to context.getSharedPreferences(libraryName(context), Context.MODE_PRIVATE),
        "settings" to settingsPrefs(context)
    )

    // Cached Home lists are rebuilt anyway; odd characters aren't allowed in database keys
    private fun wanted(part: String, key: String) =
        key.none { it in ".#$[]/" } && !(part == "settings" && key in phoneOnly) &&
                !(part == "library" && key.startsWith("home_"))

    private fun encode(value: Any?): String? = when (value) {
        is String -> "s:$value"
        is Boolean -> "b:$value"
        is Int -> "i:$value"
        is Long -> "l:$value"
        is Float -> "f:$value"
        else -> null
    }

    private fun SharedPreferences.Editor.decode(key: String, text: String) {
        val value = text.drop(2)
        when (text.take(2)) {
            "s:" -> putString(key, value)
            "b:" -> putBoolean(key, value.toBoolean())
            "i:" -> value.toIntOrNull()?.let { putInt(key, it) }
            "l:" -> value.toLongOrNull()?.let { putLong(key, it) }
            "f:" -> value.toFloatOrNull()?.let { putFloat(key, it) }
        }
    }

    // A playlist cover picked from the gallery is a file that a reinstall removes
    private fun dropMissingCovers(text: String) = runCatching {
        val lists = JSONArray(text.drop(2))
        for (i in 0 until lists.length()) {
            val list = lists.getJSONObject(i)
            val cover = list.optString("cover")
            val path = if (cover.startsWith("/")) cover else Uri.parse(cover).takeIf { it.scheme == "file" }?.path
            if (path != null && !File(path).exists()) list.put("cover", "")
        }
        "s:$lists"
    }.getOrDefault(text)

    /** Copies the account's data onto the phone. False if it couldn't be read. */
    suspend fun restore(context: Context, user: String): Boolean {
        stop()
        val data = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<DataSnapshot?> { waiting ->
                folder(user).get().addOnCompleteListener {
                    if (waiting.isActive) waiting.resume(if (it.isSuccessful) it.result else null)
                }
            }
        } ?: return false
        if (currentUid() != user) return false
        val unsent = dirty(context, user)
        val mark = unsent.edit()
        prefsFor(context).forEach { (part, prefs) ->
            val edit = prefs.edit()
            val inCloud = mutableSetOf<String>()
            data.child(part).children.forEach { entry ->
                val key = entry.key ?: return@forEach
                var text = entry.getValue(String::class.java) ?: return@forEach
                if (!wanted(part, key)) return@forEach
                inCloud.add(key)
                // A change this phone hasn't uploaded yet is newer than the cloud's copy.
                // Settings are cleared on logout, so a missing one comes back from the cloud
                val keepLocal = unsent.contains("$part/$key") && (part == "library" || prefs.contains(key))
                if (keepLocal) return@forEach
                if (part == "library" && key == "playlists") text = dropMissingCovers(text)
                edit.decode(key, text)
                mark.remove("$part/$key")
            }
            // Anything only this phone has gets uploaded
            prefs.all.keys.filter { wanted(part, it) && it !in inCloud }.forEach { mark.putBoolean("$part/$it", true) }
            edit.apply()
        }
        mark.apply()
        marker(context).writeText(user)
        return true
    }

    /** Starts mirroring changes. Only call after a successful [restore]. */
    fun start(context: Context, user: String) {
        stop()
        val app = context.applicationContext
        uid = user
        sources = prefsFor(app)
        sources.forEach { (part, prefs) ->
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                // Logging out clears settings; that must not erase the cloud copy
                if (key == null || currentUid() != user || !wanted(part, key)) return@OnSharedPreferenceChangeListener
                dirty(app, user).edit().putBoolean("$part/$key", true).apply()
                queued.add("$part/$key")
                schedule(app)
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            listeners.add(prefs to listener)
        }
        schedule(app)
    }

    fun stop() {
        listeners.forEach { (prefs, listener) -> prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        listeners.clear()
        handler.removeCallbacksAndMessages(null)
        scheduled = false
        queued.clear()
        uid = null
    }

    // Changes are grouped, so playing music doesn't upload constantly
    private fun schedule(context: Context) {
        if (scheduled) return
        scheduled = true
        handler.postDelayed({
            scheduled = false
            upload(context)
        }, 10_000)
    }

    private fun upload(context: Context) {
        val user = uid ?: return
        if (currentUid() != user) return
        val unsent = dirty(context, user)
        val changes = mutableMapOf<String, Any?>()
        unsent.all.keys.forEach { path ->
            val prefs = sources[path.substringBefore('/')] ?: return@forEach
            val key = path.substringAfter('/')
            // Null removes it in the cloud too, such as after "clear recents"
            changes[path] = encode(prefs.all[key])
        }
        if (changes.isEmpty()) return
        queued.clear()
        folder(user).updateChildren(changes).addOnSuccessListener {
            val edit = unsent.edit()
            changes.keys.filter { it !in queued }.forEach { edit.remove(it) }
            edit.apply()
        }
    }
}

/** Waits for the account's data before the app reads any of it. */
@Composable
fun CloudGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val user = remember {
        val signedIn = context.getSharedPreferences("account", 0).getString("name", null) != null
        if (signedIn) FirebaseAuth.getInstance().currentUser?.uid else null
    }
    var ready by remember { mutableStateOf(user == null) }
    var failed by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(user, attempt) {
        if (user == null) CloudBackup.forgetRestore(context)
        else {
            failed = false
            if (CloudBackup.isRestored(context, user) || CloudBackup.restore(context, user)) {
                ChartSettings.restore(context)
                CloudBackup.start(context, user)
                ready = true
            } else failed = true
        }
    }
    if (ready || offline) content()
    else Column(
        Modifier.fillMaxSize().background(Color(0xFF121212)).padding(32.dp),
        Arrangement.Center, Alignment.CenterHorizontally
    ) {
        if (failed) {
            Text("Couldn't restore your account. Check your internet.", color = Color.White)
            Button(onClick = { attempt++ }, Modifier.padding(top = 16.dp)) { Text("Try again") }
            // Nothing is uploaded in this state, so the cloud copy stays safe
            TextButton(onClick = { offline = true }) { Text("Continue offline", color = Color.White) }
        } else {
            CircularProgressIndicator(color = Color(0xFF1DB954))
            Text("Restoring your account...", Modifier.padding(top = 16.dp), color = Color.White)
        }
    }
}