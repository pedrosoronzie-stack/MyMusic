package com.example.mymusic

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
    // Files in this folder are never backed up
    val marker = java.io.File(context.noBackupFilesDir, "installed")
    if (marker.exists()) return
    settingsPrefs(context).edit().remove(SYNC_DOWNLOADS).apply()
    runCatching { marker.createNewFile() }
}