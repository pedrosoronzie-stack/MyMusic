package com.example.mymusic

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** Which saved library belongs to whoever is logged in now. */
fun libraryName(context: Context): String {
    val email = context.getSharedPreferences("account", 0).getString("email", null)?.lowercase()
    val settings = settingsPrefs(context)
    var owner = settings.getString("libraryOwner", null)
    // The first account to log in keeps everything saved before accounts were separated
    if (owner == null && !email.isNullOrEmpty()) {
        owner = email
        settings.edit().putString("libraryOwner", owner).apply()
    }
    return when {
        owner == null || email == owner -> "library"
        email.isNullOrEmpty() -> "library_guest"
        else -> "library_$email"
    }
}

private fun accountId(context: Context) =
    context.getSharedPreferences("account", 0).getString("email", null)?.lowercase().orEmpty()

/** Puts every setting back to its default when a different account takes over. */
private fun resetIfAccountChanged(context: Context): String {
    val id = accountId(context)
    val settings = settingsPrefs(context)
    val last = settings.getString("lastAccount", null)
    if (last != id) {
        if (last != null) {
            // Keep only what the app needs to remember about itself
            val keep = setOf("libraryOwner", "welcomed", "autoUpdate", "autoInstall")
            val edit = settings.edit()
            settings.all.keys.filter { it !in keep }.forEach { edit.remove(it) }
            edit.apply()
        }
        settings.edit().putString("lastAccount", id).apply()
    }
    return id
}

/** Rebuilds the app with the right library and settings whenever someone logs in or out. */
@Composable
fun PerAccount(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var current by remember { mutableStateOf(resetIfAccountChanged(context)) }
    DisposableEffect(Unit) {
        val account = context.getSharedPreferences("account", 0)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            current = resetIfAccountChanged(context)
        }
        account.registerOnSharedPreferenceChangeListener(listener)
        onDispose { account.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // Accounts already logged in are remembered for "Switch account"
    LaunchedEffect(current) { SavedAccounts.remember(context) }
    key(current) { CloudGate(content) }
}