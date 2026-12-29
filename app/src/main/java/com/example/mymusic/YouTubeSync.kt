package com.example.mymusic

import android.accounts.Account
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val http = OkHttpClient()
private const val API = "https://www.googleapis.com/youtube/v3"

/** How long to wait before syncing again on its own. Every sync uses YouTube quota. */
private const val AUTO_EVERY_MS = 15 * 60_000L
private val lastAuto = mutableMapOf<String, Long>()

suspend fun get(url: String, token: String) = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
    http.newCall(request).execute().use {
        if (!it.isSuccessful) error("Google returned ${it.code}")
        JSONObject(it.body!!.string())
    }
}

/** Every item from every page of a list request. */
private suspend fun allItems(url: String, token: String): List<JSONObject> {
    val all = mutableListOf<JSONObject>()
    var page = ""
    do {
        val json = get(if (page.isEmpty()) url else "$url&pageToken=$page", token)
        val items = json.optJSONArray("items")
        if (items != null) for (i in 0 until items.length()) all.add(items.getJSONObject(i))
        page = json.optString("nextPageToken")
    } while (page.isNotEmpty())
    return all
}

private fun videoId(item: JSONObject) =
    item.getJSONObject("snippet").getJSONObject("resourceId").optString("videoId")

/** All playlists and all their songs. [knownMusic] ids skip the category lookup, to save quota. */
suspend fun youtubePlaylists(token: String, knownMusic: Set<String> = emptySet()): List<UserPlaylist> {
    val mine = try {
        allItems("$API/playlists?part=snippet&mine=true&maxResults=50", token)
    } catch (e: IllegalStateException) {
        if (e.message == "Google returned 404") emptyList() else throw e
    }
    return mine.map { list ->
        val id = list.getString("id")
        val entries = allItems("$API/playlistItems?part=snippet&maxResults=50&playlistId=$id", token)
        // playlistItems can't filter by category, so ask videos.list which of these are Music (10)
        val music = knownMusic.toMutableSet()
        entries.map(::videoId).filter { it !in music }.distinct().chunked(50).forEach { ids ->
            val found = get("$API/videos?part=snippet&id=${ids.joinToString(",")}", token).optJSONArray("items")
            if (found != null) for (i in 0 until found.length()) {
                val video = found.getJSONObject(i)
                if (video.getJSONObject("snippet").optString("categoryId") == "10") music.add(video.getString("id"))
            }
        }
        val songs = entries.filter { videoId(it) in music }.mapNotNull { item ->
            val s = item.getJSONObject("snippet")
            val channel = s.optString("videoOwnerChannelTitle")
            if (channel.isEmpty()) return@mapNotNull null // deleted or private
            SongItem(
                s.getString("title"),
                channel.removeSuffix(" - Topic"),
                "https://www.youtube.com/watch?v=" + videoId(item),
                s.optJSONObject("thumbnails")?.optJSONObject("medium")?.optString("url"),
                0L
            )
        }
        UserPlaylist("yt_$id", list.getJSONObject("snippet").getString("title"), songs)
    }
}

/** Merges a fetched copy into [local], saves it and remembers what YouTube had. */
fun applyYouTube(
    store: LibraryStore,
    local: List<UserPlaylist>,
    remote: List<UserPlaylist>,
    restoreDeleted: Boolean
): List<UserPlaylist> {
    val (merged, seen) = mergeYouTube(local, remote, store.youtubeSeen(), restoreDeleted)
    store.savePlaylists(merged)
    store.saveYoutubeSeen(seen)
    return merged
}

/** A token only if Google gives one without showing anything. */
private suspend fun silentToken(context: Context, email: String): String? =
    suspendCancellableCoroutine { waiting ->
        val request = AuthorizationRequest.builder().setRequestedScopes(
            listOf("profile", "email", "https://www.googleapis.com/auth/youtube.readonly").map(::Scope)
        ).setAccount(Account(email, "com.google")).build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { if (waiting.isActive) waiting.resume(if (it.hasResolution()) null else it.accessToken) }
            .addOnFailureListener { if (waiting.isActive) waiting.resume(null) }
    }

class YouTubeRefresh(val running: Boolean, val now: () -> Unit)

/**
 * Syncs quietly when the app opens or returns, and on [YouTubeRefresh.now].
 * Only for accounts that have synced before. [onFetched] receives YouTube's copy.
 */
@Composable
fun rememberYouTubeSync(
    store: LibraryStore,
    playlists: List<UserPlaylist>,
    onFetched: (List<UserPlaylist>) -> Unit
): YouTubeRefresh {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(playlists)
    val deliver by rememberUpdatedState(onFetched)

    fun sync(asked: Boolean) {
        val email = context.getSharedPreferences("account", 0).getString("email", null)
        if (running || email.isNullOrEmpty()) return
        val seen = store.youtubeSeen()
        if (seen.isEmpty() && current.none { it.id.startsWith("yt_") }) return
        val now = System.currentTimeMillis()
        if (!asked && now - (lastAuto[email] ?: 0L) < AUTO_EVERY_MS) return
        running = true
        scope.launch {
            try {
                val token = silentToken(context, email) ?: return@launch
                lastAuto[email] = now
                deliver(youtubePlaylists(token, seen.values.flatten().toSet()))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline or out of quota: keep what's on the phone and try again later
            } finally {
                running = false
            }
        }
    }

    DisposableEffect(Unit) {
        val lifecycle = (context as ComponentActivity).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) sync(asked = false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return YouTubeRefresh(running) { sync(asked = true) }
}