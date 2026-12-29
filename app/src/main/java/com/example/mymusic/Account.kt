package com.example.mymusic

import com.google.android.gms.common.AccountPicker
import android.accounts.AccountManager
import android.accounts.Account
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.Icons
import android.app.Activity
import android.content.Context
import android.widget.Toast
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.GoogleAuthProvider
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import coil3.compose.AsyncImage
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val http = OkHttpClient()

private suspend fun get(url: String, token: String) = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
    http.newCall(request).execute().use {
        if (!it.isSuccessful) error("Google returned ${it.code}")
        JSONObject(it.body!!.string())
    }
}

private fun JSONObject.items(): List<JSONObject> {
    val a = optJSONArray("items") ?: return emptyList()
    return List(a.length()) { a.getJSONObject(it) }
}

// First 25 playlists, 50 songs each
private suspend fun youtubePlaylists(token: String): List<UserPlaylist> {
    val api = "https://www.googleapis.com/youtube/v3"
    val mine = try {
        get("$api/playlists?part=snippet&mine=true&maxResults=25", token).items()
    } catch (e: IllegalStateException) {
        if (e.message == "Google returned 404") emptyList() else throw e
    }
    return mine.map { list ->
        val id = list.getString("id")
        val entries = get("$api/playlistItems?part=snippet&maxResults=50&playlistId=$id", token).items()
        // playlistItems can't filter by category, so ask videos.list which of these are Music (10)
        val ids = entries.map { it.getJSONObject("snippet").getJSONObject("resourceId").optString("videoId") }
        val music = if (ids.isEmpty()) emptySet() else
            get("$api/videos?part=snippet&id=${ids.joinToString(",")}", token).items()
                .filter { it.getJSONObject("snippet").optString("categoryId") == "10" }
                .map { it.getString("id") }.toSet()
        val songs = entries
            .filter { it.getJSONObject("snippet").getJSONObject("resourceId").optString("videoId") in music }
            .mapNotNull { item ->
                val s = item.getJSONObject("snippet")
                val channel = s.optString("videoOwnerChannelTitle")
                if (channel.isEmpty()) return@mapNotNull null // deleted or private
                SongItem(
                    s.getString("title"),
                    channel.removeSuffix(" - Topic"),
                    "https://www.youtube.com/watch?v=" + s.getJSONObject("resourceId").getString("videoId"),
                    s.optJSONObject("thumbnails")?.optJSONObject("medium")?.optString("url"),
                    0L
                )
            }
        UserPlaylist("yt_$id", list.getJSONObject("snippet").getString("title"), songs)
    }
}

// Gives Firebase the same Google login, so presence and security rules know who this is
private suspend fun firebaseGoogle(token: String) = suspendCancellableCoroutine<AuthResult> { waiting ->
    FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(null, token))
        .addOnCompleteListener {
            if (it.isSuccessful) waiting.resume(it.result)
            else waiting.resumeWithException(it.exception ?: Exception("Unknown error"))
        }
}

private fun googleError(e: Throwable): String = when ((e as? ApiException)?.statusCode) {
    16 -> "Google sign-in was cancelled."
    7 -> "No internet connection."
    else -> "Google sign-in failed: ${e.message}"
}

@Composable
fun AccountDialog(
    onDismiss: () -> Unit,
    onImport: (List<UserPlaylist>) -> Unit,
    onGuest: () -> Unit = onDismiss,
    startGoogle: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("account", Context.MODE_PRIVATE) }
    var name by remember { mutableStateOf(prefs.getString("name", null)) }
    var email by remember { mutableStateOf(prefs.getString("email", "")) }
    var photo by remember { mutableStateOf(prefs.getString("photo", null)) }
    var status by remember { mutableStateOf("") }
    val client = remember { Identity.getAuthorizationClient(context as Activity) }

    fun load(token: String?) {
        if (token == null) { status = "Sign-in was not completed."; return }
        status = "Syncing playlists..."
        scope.launch {
            status = try {
                val me = get("https://www.googleapis.com/oauth2/v3/userinfo", token)
                // Someone logged in with email keeps that account and only borrows the playlists
                val emailUser = prefs.getString("provider", null) == "email"
                // Never pull another account's playlists into this one
                val signedInAs = prefs.getString("email", null)
                check(signedInAs.isNullOrEmpty() || me.optString("email").equals(signedInAs, ignoreCase = true)) {
                    "Google used a different account, so nothing was synced."
                }
                // No half-logins: if Firebase says no, stop here so there's only ever one account
                // An existing account keeps its own name and photo; Google's are only for new ones
                val saved = if (emailUser) null else {
                    val result = firebaseGoogle(token)
                    createUserProfile(result)
                    result.user?.uid?.let { savedProfile(it) }
                }
                var syncError: String? = null
                // Fetch before saving the account: saving rebuilds the app and would stop this
                val lists = try {
                    youtubePlaylists(token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    syncError = e.message
                    emptyList()
                }
                val before = prefs.getString("email", null)
                if (!emailUser) {
                    name = saved?.first ?: me.optString("name", "Google user")
                    email = me.optString("email")
                    photo = if (saved != null) saved.second.ifEmpty { null } else me.optString("picture")
                    prefs.edit().putString("name", name).putString("email", email)
                        .putString("photo", photo).apply()
                }
                // Only after a successful fetch: synced playlists then mirror this account exactly
                if (syncError == null) {
                    if (prefs.getString("email", null) == before) onImport(lists)
                    else {
                        // The account changed, so save the playlists straight into its library
                        val store = LibraryStore(context)
                        store.savePlaylists(store.playlists().filterNot { it.id.startsWith("yt_") } + lists)
                    }
                }
                if (syncError == null && lists.isEmpty()) "No YouTube playlists on this account."
                else if (syncError == null) "Synced ${lists.size} playlists to your Library."
                else "Signed in, but playlists couldn't sync: $syncError".also {
                    Toast.makeText(context.applicationContext, it, Toast.LENGTH_LONG).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Show Firebase's own reason; it isn't about a password here
                "Google sign-in failed: " +
                        if (e is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException) e.message
                        else authError(e)
            }
        }
    }

    val consent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        try {
            load(client.getAuthorizationResultFromIntent(result.data).accessToken)
        } catch (e: Exception) {
            status = googleError(e)
        }
    }

    // Asks Google for access using one particular account
    fun authorize(accountName: String) {
        val request = AuthorizationRequest.builder().setRequestedScopes(
            listOf("profile", "email", "https://www.googleapis.com/auth/youtube.readonly").map(::Scope)
        ).setAccount(Account(accountName, "com.google")).build()
        runCatching {
            client.authorize(request)
                .addOnSuccessListener { result ->
                    val pending = result.pendingIntent
                    if (result.hasResolution() && pending != null) {
                        consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                    } else load(result.accessToken)
                }
                .addOnFailureListener { status = googleError(it) }
        }.onFailure { status = googleError(it) }
    }

    val chooser = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val chosen = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (chosen != null) authorize(chosen) else status = "Google sign-in was cancelled."
    }

    fun signIn() {
        val current = prefs.getString("email", null)
        // Logged in: only that account, no picker. Signed out: ask which one.
        if (!current.isNullOrEmpty()) authorize(current)
        else runCatching { chooser.launch(
            AccountPicker.newChooseAccountIntent(
                AccountPicker.AccountChooserOptions.Builder()
                    .setAllowableAccountsTypes(listOf("com.google"))
                    .setAlwaysShowAccountPicker(true)
                    .build()
            )
        ) }.onFailure { status = "Google sign-in isn't available on this device." }
    }

    LaunchedEffect(Unit) { if (startGoogle && prefs.getString("name", null) == null) signIn() }

    val green = Color(0xFF1DB954)
    val pill = Modifier.fillMaxWidth().height(52.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF121212)).statusBarsPadding().padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconButton(onClick = onDismiss, Modifier.align(Alignment.Start)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (photo != null) AsyncImage(model = photo, contentDescription = null,
                modifier = Modifier.size(110.dp).clip(CircleShape))
            else Icon(Icons.Filled.GraphicEq, null, Modifier.size(64.dp), tint = Color.White)
            Text(name ?: "Log in to FreeFy", Modifier.padding(top = 20.dp), color = Color.White,
                fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text(if (name == null) "Bring your YouTube playlists with you" else email.orEmpty(),
                Modifier.padding(top = 6.dp, bottom = 28.dp), color = Color.Gray, fontSize = 13.sp)
            if (name == null) {
                OutlinedButton(onClick = ::signIn, pill) {
                    Text("G", color = Color(0xFF4285F4), fontSize = 20.sp, fontWeight = FontWeight.Black)
                    Text("Continue with Google", Modifier.weight(1f), color = Color.White,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
                TextButton(onClick = onGuest, Modifier.padding(top = 12.dp)) {
                    Text("Continue as guest", color = Color.White, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(onClick = ::signIn, pill, colors = ButtonDefaults.buttonColors(green, Color.Black)) {
                    Text("Sync playlists", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = {
                    signOut(context)
                    name = null; photo = null; status = ""
                }, pill.padding(top = 4.dp)) { Text("Log out", color = Color.White, fontWeight = FontWeight.Bold) }
            }
            if (status.isNotEmpty()) Text(status, Modifier.padding(top = 16.dp), color = Color.LightGray,
                fontSize = 13.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1.4f))
        }
    }
}