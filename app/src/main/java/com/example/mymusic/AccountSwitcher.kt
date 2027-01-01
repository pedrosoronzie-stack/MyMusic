package com.example.mymusic

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONObject

data class SavedAccount(val uid: String, val details: Map<String, String>) {
    val email get() = details["email"].orEmpty()
    val name get() = details["customName"] ?: details["name"] ?: email
    val photo get() = details["customPhoto"] ?: details["photo"]
}

/**
 * Accounts this phone can switch between. Each one keeps its own Firebase sign-in in a
 * separate FirebaseApp, so no password is ever stored by the app.
 */
object SavedAccounts {
    private fun prefs(context: Context) = context.getSharedPreferences("savedAccounts", Context.MODE_PRIVATE)

    private fun authFor(context: Context, appName: String): FirebaseAuth {
        val app = FirebaseApp.getApps(context).firstOrNull { it.name == appName }
            ?: FirebaseApp.initializeApp(context.applicationContext, FirebaseApp.getInstance().options, appName)
        return FirebaseAuth.getInstance(app)
    }

    private fun slot(context: Context, uid: String) = authFor(context, "account_$uid")

    /** Signs in a new account without touching the one in use. */
    fun loginAuth(context: Context) = authFor(context, "addAccount")

    fun list(context: Context): List<SavedAccount> = prefs(context).all.mapNotNull { (uid, value) ->
        runCatching {
            val json = JSONObject(value as String)
            SavedAccount(uid, json.keys().asSequence().associateWith { json.getString(it) })
        }.getOrNull()
    }.sortedBy { it.email }

    /** Saves whoever is logged in now, so you can switch back to them later. */
    fun remember(context: Context) {
        runCatching {
            val account = context.getSharedPreferences("account", 0)
            val user = FirebaseAuth.getInstance().currentUser ?: return
            val email = account.getString("email", null) ?: return
            if (!user.email.equals(email, ignoreCase = true)) return
            val details = JSONObject()
            account.all.forEach { (key, value) -> if (value is String) details.put(key, value) }
            prefs(context).edit().putString(user.uid, details.toString()).apply()
            slot(context, user.uid).updateCurrentUser(user)
        }
    }

    fun forget(context: Context, uid: String) {
        runCatching { slot(context, uid).signOut() }
        prefs(context).edit().remove(uid).apply()
    }

    /** [done] gets null on success, or a message to show. */
    fun switchTo(context: Context, target: SavedAccount, done: (String?) -> Unit) {
        val app = context.applicationContext
        val user = runCatching { slot(app, target.uid).currentUser }.getOrNull()
        if (user == null) return done("Log in to this account again with Add account.")
        remember(app) // keeps the latest name and photo of the account you're leaving
        ListenTogetherManager.instance.leave()
        PresenceManager.stop() // goes offline while we may still write as the old account
        FirebaseAuth.getInstance().updateCurrentUser(user).addOnCompleteListener {
            if (it.isSuccessful) {
                // PerAccount notices this and rebuilds the app for the new account
                val edit = app.getSharedPreferences("account", 0).edit().clear()
                target.details.forEach { (key, value) -> edit.putString(key, value) }
                edit.apply()
                done(null)
            } else done(
                if (it.exception is FirebaseNetworkException) "No internet connection."
                else "Couldn't switch. Log in to this account again with Add account."
            )
        }
    }
}

@Composable
fun SwitchAccountDialog(onImport: (List<UserPlaylist>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val green = Color(0xFF1DB954)
    var accounts by remember { mutableStateOf(SavedAccounts.list(context)) }
    val current = remember { context.getSharedPreferences("account", 0).getString("email", null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<SavedAccount?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Color(0xFF242424),
        title = { Text("Switch account", color = Color.White) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                accounts.forEach { account ->
                    val active = account.email.equals(current, ignoreCase = true)
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !busy && !active) {
                            busy = true
                            message = ""
                            SavedAccounts.switchTo(context, account) { problem ->
                                busy = false
                                if (problem == null) onDismiss() else message = problem
                            }
                        }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val round = Modifier.size(40.dp).clip(CircleShape)
                        if (account.photo.isNullOrEmpty()) Box(round.background(Color(0xFFB39DDB)), Alignment.Center) {
                            Text(account.name.take(1).uppercase(), color = Color.Black, fontWeight = FontWeight.Bold)
                        } else AsyncImage(model = account.photo, contentDescription = null, modifier = round,
                            contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(account.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(account.email, color = Color.Gray, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        if (active) Icon(Icons.Filled.CheckCircle, "Current account", tint = green)
                        else IconButton(onClick = { removing = account }, enabled = !busy) {
                            Icon(Icons.Filled.Close, "Remove from this phone", tint = Color.Gray)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !busy) { message = ""; adding = true }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.PersonAdd, null, Modifier.size(40.dp).padding(8.dp), tint = green)
                    Text("Add account", Modifier.padding(start = 12.dp), color = Color.White)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = green)
                if (message.isNotEmpty()) Text(message, Modifier.padding(top = 8.dp), color = Color.LightGray)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Close", color = green) } }
    )

    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove this account?") },
            text = { Text("${account.email} will need its password to be added again.") },
            confirmButton = {
                TextButton(onClick = {
                    SavedAccounts.forget(context, account.uid)
                    accounts = SavedAccounts.list(context)
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }

    if (adding) AuthFlow(false, onImport, onGuest = {}, onClose = {
        adding = false
        accounts = SavedAccounts.list(context)
    }, adding = true)
}