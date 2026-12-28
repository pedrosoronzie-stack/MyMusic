package com.example.mymusic

import android.util.Patterns
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
fun EmailAuthScreen(signUp: Boolean, onBack: () -> Unit, onGoogle: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    // Names typed at sign-up, kept on this phone so logging in again restores them
    val names = remember { context.getSharedPreferences("profiles", 0) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    val green = Color(0xFF1DB954)
    val address = email.trim().lowercase()
    val valid = Patterns.EMAIL_ADDRESS.matcher(address).matches()

    fun submit() {
        val shownName = name.trim().ifEmpty { names.getString(address, null) ?: address.substringBefore('@') }
        names.edit().putString(address, shownName).apply()
        context.getSharedPreferences("account", 0).edit().clear()
            .putString("name", shownName).putString("email", address)
            .putString("provider", "email").apply()
        onDone()
    }

    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF121212)).statusBarsPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Text(if (signUp) "Create your account" else "Log in", Modifier.padding(vertical = 16.dp),
                color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)

            @Composable
            fun Field(label: String, value: String, type: KeyboardType, onChange: (String) -> Unit) {
                Text(label, Modifier.padding(top = 12.dp, bottom = 6.dp), color = Color.White,
                    fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value, onChange, Modifier.fillMaxWidth(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = type),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = green
                    )
                )
            }
            if (signUp) Field("Name", name, KeyboardType.Text) { name = it }
            Field("Email", email, KeyboardType.Email) { email = it }

            Button(
                onClick = { submit() },
                enabled = valid && (!signUp || name.isNotBlank()),
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp).height(52.dp),
                colors = ButtonDefaults.buttonColors(green, Color.Black)
            ) { Text(if (signUp) "Sign up" else "Log in", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = onGoogle, Modifier.fillMaxWidth().padding(vertical = 20.dp).height(52.dp)) {
                Text("Continue with Google", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}