package com.example.mymusic

import android.content.Context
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest

fun authError(e: Exception?): String = when (e) {
    is FirebaseAuthUserCollisionException -> "That email already has an account. Try logging in."
    is FirebaseAuthWeakPasswordException -> "Choose a stronger password."
    is FirebaseAuthInvalidUserException, is FirebaseAuthInvalidCredentialsException -> "Wrong email or password."
    is FirebaseNetworkException -> "No internet connection."
    is FirebaseTooManyRequestsException -> "Too many attempts. Wait a bit and try again."
    else -> e?.localizedMessage ?: "Something went wrong."
}

/** Signs out everywhere. Presence goes offline first, while we are still allowed to write it. */
fun signOut(context: Context) {
    PresenceManager.stop()
    runCatching { FirebaseAuth.getInstance().signOut() }
    context.getSharedPreferences("account", 0).edit().clear().apply()
}

private fun saveAccount(context: Context, user: FirebaseUser, name: String?) {
    val email = user.email.orEmpty().lowercase()
    val shown = name?.takeIf { it.isNotBlank() }
        ?: user.displayName?.takeIf { it.isNotBlank() }
        ?: email.substringBefore('@')
    context.getSharedPreferences("account", 0).edit().clear()
        .putString("name", shown).putString("email", email)
        .putString("provider", "email").apply()
}

/** Sign up and log in, plus Google and guest. */
@Composable
fun AuthFlow(
    startSignUp: Boolean,
    onImport: (List<UserPlaylist>) -> Unit,
    onGuest: () -> Unit,
    onClose: () -> Unit
) {
    var signUp by remember { mutableStateOf(startSignUp) }
    var google by remember { mutableStateOf(false) }
    if (google) AccountDialog(onDismiss = { google = false }, onImport = onImport, onGuest = onGuest, startGoogle = true)
    else key(signUp) {
        EmailAuthScreen(signUp, onClose, onSwitch = { signUp = !signUp }, onGoogle = { google = true }, onGuest = onGuest)
    }
}

@Composable
private fun EmailAuthScreen(
    signUp: Boolean,
    onBack: () -> Unit,
    onSwitch: () -> Unit,
    onGoogle: () -> Unit,
    onGuest: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val green = Color(0xFF1DB954)
    val address = email.trim()

    fun problem(needPassword: Boolean): String? = when {
        signUp && name.isBlank() -> "Enter a username."
        !Patterns.EMAIL_ADDRESS.matcher(address).matches() -> "Enter a valid email address."
        needPassword && signUp && password.length < 6 -> "Password needs at least 6 characters."
        needPassword && password.isEmpty() -> "Enter your password."
        else -> null
    }

    fun submit() {
        problem(true)?.let { message = it; return }
        busy = true
        message = ""
        val auth = FirebaseAuth.getInstance()
        val task = if (signUp) auth.createUserWithEmailAndPassword(address, password)
        else auth.signInWithEmailAndPassword(address, password)
        task.addOnCompleteListener { done ->
            val user = if (done.isSuccessful) done.result?.user else null
            if (user == null) {
                busy = false
                message = authError(done.exception)
            } else if (signUp) {
                val username = name.trim()
                user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(username).build())
                    .addOnCompleteListener { saveAccount(context, user, username) }
            } else saveAccount(context, user, null)
        }
    }

    fun reset() {
        problem(false)?.let { message = it; return }
        busy = true
        FirebaseAuth.getInstance().sendPasswordResetEmail(address).addOnCompleteListener {
            busy = false
            message = if (it.isSuccessful) "If that email has an account, a reset link is on its way."
            else authError(it.exception)
        }
    }

    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color(0xFF121212)).statusBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Text(if (signUp) "Create your account" else "Log in to FreeFy", Modifier.padding(vertical = 16.dp),
                color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)

            @Composable
            fun Field(label: String, value: String, type: KeyboardType, onChange: (String) -> Unit) {
                OutlinedTextField(
                    value, onChange, Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true,
                    label = { Text(label) },
                    keyboardOptions = KeyboardOptions(keyboardType = type),
                    visualTransformation = if (type == KeyboardType.Password) PasswordVisualTransformation()
                    else VisualTransformation.None,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = green, focusedLabelColor = green
                    )
                )
            }
            if (signUp) Field("Username", name, KeyboardType.Text) { name = it }
            Field("Email", email, KeyboardType.Email) { email = it }
            Field("Password", password, KeyboardType.Password) { password = it }

            if (!signUp) TextButton(onClick = ::reset, Modifier.align(Alignment.End), enabled = !busy) {
                Text("Forgot password?", color = Color.LightGray)
            }
            if (message.isNotEmpty()) Text(message, Modifier.padding(top = 8.dp), color = Color(0xFFFFB4AB))

            Button(
                onClick = ::submit, enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp),
                colors = ButtonDefaults.buttonColors(green, Color.Black)
            ) { Text(if (busy) "Please wait..." else if (signUp) "Sign up" else "Log in", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = onGoogle, Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp), enabled = !busy) {
                Text("Continue with Google", color = Color.White, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = onGuest, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
                Text("Continue as guest", color = Color.White)
            }
            TextButton(onClick = onSwitch, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
                Text(if (signUp) "Already have an account? Log in" else "New here? Sign up free", color = green)
            }
        }
    }
}