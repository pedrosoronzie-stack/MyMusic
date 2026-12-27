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

/** Rebuilds the app with the right library whenever someone logs in or out. */
@Composable
fun PerAccount(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var library by remember { mutableStateOf(libraryName(context)) }
    DisposableEffect(Unit) {
        val account = context.getSharedPreferences("account", 0)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> library = libraryName(context) }
        account.registerOnSharedPreferenceChangeListener(listener)
        onDispose { account.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    key(library) { content() }
}