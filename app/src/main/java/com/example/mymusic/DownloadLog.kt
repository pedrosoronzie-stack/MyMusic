package com.example.mymusic

import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.Job
import android.widget.Toast
import android.content.SharedPreferences
import android.content.Context
import android.net.Uri
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val DATABASE_URL = "https://freefy-c39d2-default-rtdb.asia-southeast1.firebasedatabase.app"

/** Settings key. Off unless the user turns it on. */
const val SYNC_DOWNLOADS = "syncDownloads"

private fun cloudKey(context: Context, url: String): String =
    Uri.parse(url).getQueryParameter("v")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }
    // Database keys can't contain . # $ [ ] /, so fall back to the file's hashed name
        ?: Downloads.file(context, url).name

private fun cloudFolder(uid: String) =
    FirebaseDatabase.getInstance(DATABASE_URL).getReference("users").child(uid).child("downloads")

/** Songs you deleted yourself, so "Download all" doesn't bring them back. */
private fun removedSongs(context: Context) = context.getSharedPreferences("removedDownloads", 0)

fun wasRemoved(context: Context, url: String) = removedSongs(context).contains(url)

/** The songs saved in your account, or null if they can't be read (guest or offline). */
suspend fun cloudDownloads(context: Context): List<SongItem>? {
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return null
    return withTimeoutOrNull(8000) {
        suspendCancellableCoroutine<List<SongItem>?> { waiting ->
            cloudFolder(uid).get().addOnCompleteListener { task ->
                val data = if (task.isSuccessful) task.result else null
                waiting.resume(data?.children?.mapNotNull { entry ->
                    val id = entry.child("videoId").getValue(String::class.java) ?: return@mapNotNull null
                    val url = "https://www.youtube.com/watch?v=$id"
                    if (wasRemoved(context, url)) return@mapNotNull null
                    SongItem(
                        entry.child("title").getValue(String::class.java).orEmpty(),
                        entry.child("artist").getValue(String::class.java).orEmpty(),
                        url,
                        "https://i.ytimg.com/vi/$id/mqdefault.jpg",
                        0L
                    )
                })
            }
        }
    }
}

/** Call when the user deletes a download. */
fun forgetDownload(context: Context, song: SongItem) {
    removedSongs(context).edit().putBoolean(song.url, true).apply()
    if (!settingsPrefs(context).getBoolean(SYNC_DOWNLOADS, false)) return
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
    runCatching { cloudFolder(uid).child(cloudKey(context, song.url)).removeValue() }
}

/** Notes a finished download under users/{uid}/downloads. The audio itself stays on the phone. */
fun logDownload(context: Context, song: SongItem) {
    if (!settingsPrefs(context).getBoolean(SYNC_DOWNLOADS, false)) return
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
    removedSongs(context).edit().remove(song.url).apply()
    val videoId = Uri.parse(song.url).getQueryParameter("v")
    val key = cloudKey(context, song.url)
    runCatching {
        cloudFolder(uid).child(key)
            .setValue(
                mapOf(
                    "title" to song.title,
                    "artist" to song.artist,
                    "videoId" to (videoId ?: key),
                    "timestamp" to ServerValue.TIMESTAMP
                )
            )
    }
}

/** Android can restore settings after a reinstall, so a fresh install switches syncing off again. */
fun resetDownloadSyncOnNewInstall(context: Context) {
    watchDownloadSync(context.applicationContext)
    // Files in this folder are never backed up
    val marker = java.io.File(context.noBackupFilesDir, "installed")
    if (!marker.exists()) {
        settingsPrefs(context).edit().remove(SYNC_DOWNLOADS).apply()
        runCatching { marker.createNewFile() }
    }
    // Catches up on anything missed earlier, for example while offline
    if (settingsPrefs(context).getBoolean(SYNC_DOWNLOADS, false)) uploadExistingDownloads(context, announce = false)
}

private val syncScope = MainScope()
private var syncListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
private var syncJob: Job? = null

/** Runs the upload the moment the sync switch is turned on. */
private fun watchDownloadSync(context: Context) {
    val prefs = settingsPrefs(context)
    syncListener?.let { prefs.unregisterOnSharedPreferenceChangeListener(it) }
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { changed, key ->
        if (key == SYNC_DOWNLOADS && changed.getBoolean(key, false)) uploadExistingDownloads(context, announce = true)
    }
    // Kept in a property, or Android would drop the listener
    syncListener = listener
    prefs.registerOnSharedPreferenceChangeListener(listener)
}

/** Sends the songs saved on this phone that the account doesn't have yet. */
private fun uploadExistingDownloads(context: Context, announce: Boolean) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
    syncJob?.cancel()
    syncJob = syncScope.launch {
        fun tell(text: String) {
            if (announce) Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
        val onPhone = LibraryStore(context).songs("downloads")
            .filter { Downloads.file(context, it.url).exists() }
        if (onPhone.isEmpty()) {
            tell("No downloaded songs to save yet.")
            return@launch
        }
        // If the account can't be read (offline), send them all; Firebase uploads once it can
        val saved = cloudDownloads(context)?.map { cloudKey(context, it.url) }?.toSet().orEmpty()
        if (!settingsPrefs(context).getBoolean(SYNC_DOWNLOADS, false)) return@launch
        val missing = onPhone.associateBy { cloudKey(context, it.url) }.filterKeys { it !in saved }
        if (missing.isEmpty()) {
            tell("Your downloads are already saved to your account.")
            return@launch
        }
        // They're on the phone again, so forget that they were once deleted
        val removed = removedSongs(context).edit()
        missing.values.forEach { removed.remove(it.url) }
        removed.apply()
        val entries: Map<String, Any> = missing.mapValues { (key, song) ->
            mapOf(
                "title" to song.title,
                "artist" to song.artist,
                "videoId" to (Uri.parse(song.url).getQueryParameter("v") ?: key),
                "timestamp" to ServerValue.TIMESTAMP
            )
        }
        tell("Saving ${missing.size} downloaded songs...")
        // One write for the whole list, even with hundreds of songs
        cloudFolder(uid).updateChildren(entries).addOnCompleteListener {
            tell(
                if (it.isSuccessful) "Saved ${missing.size} downloaded songs to your account."
                else "Couldn't save your downloads. They'll be tried again next time."
            )
        }
    }
}