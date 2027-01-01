package com.example.mymusic

import android.content.Context
import android.content.Intent
import android.util.Patterns
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.AuthResult
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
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
    is FirebaseAuthUserCollisionException ->
        if (e.errorCode == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL")
            "This email uses a different sign-in method. Log in with your password instead."
        else "That email already has an account. Try logging in."
    is java.io.IOException -> "No internet connection."
    is FirebaseAuthWeakPasswordException -> "Choose a stronger password."
    is FirebaseAuthInvalidUserException, is FirebaseAuthInvalidCredentialsException -> "Wrong email or password. Used Google before? Tap Forgot password."
    is FirebaseNetworkException -> "No internet connection."
    is FirebaseTooManyRequestsException -> "Too many attempts. Wait a bit and try again."
    else -> e?.localizedMessage ?: "Something went wrong."
}

/** Signs out everywhere. Presence goes offline first, while we are still allowed to write it. */
fun signOut(context: Context) {
    ListenTogetherManager.instance.leave()
    PresenceManager.stop()
    // Logging out also removes this account from "Switch account"
    FirebaseAuth.getInstance().currentUser?.uid?.let { SavedAccounts.forget(context, it) }
    runCatching { FirebaseAuth.getInstance().signOut() }
    // Show the login screen again, and turn download syncing back off
    settingsPrefs(context).edit().putBoolean("welcomed", false).remove(SYNC_DOWNLOADS).apply()
    // Clearing this makes PerAccount rebuild the whole app, so no old screen is left behind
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

/** Email sign up and log in, plus guest. */
@Composable
fun AuthFlow(
    startSignUp: Boolean,
    onImport: (List<UserPlaylist>) -> Unit,
    onGuest: () -> Unit,
    onClose: () -> Unit,
    adding: Boolean = false // true: add a second account, keeping this one until it works
) {
    var signUp by remember { mutableStateOf(startSignUp) }
    key(signUp) {
        EmailAuthScreen(signUp, adding, onClose, onSwitch = { signUp = !signUp }, onGuest = onGuest)
    }
}

@Composable
private fun EmailAuthScreen(
    signUp: Boolean,
    adding: Boolean,
    onBack: () -> Unit,
    onSwitch: () -> Unit,
    onGuest: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var isNotice by remember { mutableStateOf(false) } // true: good news, not an error
    var pending by remember { mutableStateOf<AuthResult?>(null) } // waiting for the email link
    val focus = LocalFocusManager.current
    val green = Color(0xFF1DB954)
    val address = email.trim()

    fun problem(needPassword: Boolean): String? = when {
        signUp && name.isBlank() -> "Enter a username."
        !Patterns.EMAIL_ADDRESS.matcher(address).matches() -> "Enter a valid email address."
        needPassword && signUp && password.length < 6 -> "Password needs at least 6 characters."
        needPassword && password.isEmpty() -> "Enter your password."
        else -> null
    }

    fun auth() = if (adding) SavedAccounts.loginAuth(context) else FirebaseAuth.getInstance()

    // Makes the signed-in user the app's account
    fun enter(result: AuthResult, user: FirebaseUser, profileName: String?, accountName: String?) {
        if (!adding) {
            createUserProfile(result, profileName)
            saveAccount(context, user, accountName)
            return
        }
        busy = true
        SavedAccounts.remember(context)
        ListenTogetherManager.instance.leave()
        PresenceManager.stop()
        FirebaseAuth.getInstance().updateCurrentUser(user).addOnCompleteListener {
            busy = false
            if (it.isSuccessful) {
                createUserProfile(result, profileName)
                saveAccount(context, user, accountName)
                auth().signOut()
                onBack()
            } else message = authError(it.exception)
        }
    }

    fun submit() {
        problem(true)?.let { message = it; return }
        busy = true
        message = ""
        isNotice = false
        focus.clearFocus()
        val auth = auth()
        val task = if (signUp) auth.createUserWithEmailAndPassword(address, password)
        else auth.signInWithEmailAndPassword(address, password)
        task.addOnCompleteListener { done ->
            val result = if (done.isSuccessful) done.result else null
            val user = result?.user
            if (result == null || user == null) {
                busy = false
                message = authError(done.exception)
            } else if (!signUp && user.isEmailVerified) {
                busy = false
                enter(result, user, null, null)
            } else {
                // Not verified yet: stay on this screen until the email link is tapped.
                // The app only counts you as logged in once saveAccount runs.
                fun send() = user.sendEmailVerification().addOnCompleteListener {
                    busy = false
                    if (it.isSuccessful) pending = result
                    else {
                        auth.signOut()
                        message = authError(it.exception)
                    }
                }
                if (signUp) user.updateProfile(
                    UserProfileChangeRequest.Builder().setDisplayName(name.trim()).build()
                ).addOnCompleteListener { send() }
                else send()
            }
        }
    }

    fun reset() {
        problem(false)?.let { message = it; return }
        busy = true
        FirebaseAuth.getInstance().sendPasswordResetEmail(address).addOnCompleteListener {
            busy = false
            isNotice = it.isSuccessful
            message = if (it.isSuccessful) "If that email has an account, a reset link is on its way."
            else authError(it.exception)
        }
    }

    pending?.let { result ->
        VerifyEmailDialog(
            result,
            auth(),
            onVerified = { user ->
                pending = null
                enter(result, user, user.displayName?.takeIf { it.isNotBlank() } ?: name.trim().ifEmpty { null },
                    name.trim().takeIf { signUp })
            },
            onCancel = {
                pending = null
                auth().signOut()
            }
        )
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
            if (message.isNotEmpty()) Text(message, Modifier.padding(top = 8.dp), color = if (isNotice) Color.LightGray else Color(0xFFFFB4AB))

            Button(
                onClick = ::submit, enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(52.dp),
                colors = ButtonDefaults.buttonColors(green, Color.Black)
            ) { Text(if (busy) "Please wait..." else if (signUp) "Sign up" else "Log in", fontWeight = FontWeight.Bold) }

            if (!adding) TextButton(onClick = onGuest, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
                Text("Continue as guest", color = Color.White)
            }
            TextButton(onClick = onSwitch, Modifier.align(Alignment.CenterHorizontally), enabled = !busy) {
                Text(if (signUp) "Already have an account? Log in" else "New here? Sign up free", color = green)
            }
        }
    }
}

/** "Check your email" box. It notices by itself when the link has been tapped. */
@Composable
private fun VerifyEmailDialog(
    result: AuthResult,
    auth: FirebaseAuth,
    onVerified: (FirebaseUser) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val user = result.user ?: return
    var note by remember { mutableStateOf("") }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val green = Color(0xFF1DB954)

    suspend fun check(): Boolean {
        if (done || !succeeded(user.reload())) return false
        val fresh = auth.currentUser ?: return false
        if (!fresh.isEmailVerified || done) return false
        done = true
        // A new token, so the database also sees the email as verified
        succeeded(fresh.getIdToken(true))
        onVerified(fresh)
        return true
    }
    LaunchedEffect(Unit) {
        while (!check()) delay(3000)
    }

    AlertDialog(
        onDismissRequest = {}, // only the Cancel button closes it, so a stray tap can't
        containerColor = Color(0xFF242424),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D0D0),
        icon = { Icon(Icons.Filled.MarkEmailUnread, null, Modifier.size(40.dp), tint = green) },
        title = { Text("Check your email") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("We sent a verification link to", textAlign = TextAlign.Center)
                Text(user.email.orEmpty(), color = Color.White, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center)
                Text("Tap the link, then come back here. You'll be signed in automatically. " +
                        "If you don't see it, check your spam folder.",
                    Modifier.padding(top = 12.dp), textAlign = TextAlign.Center)
                if (note.isNotEmpty()) Text(note, Modifier.padding(top = 12.dp), color = Color.White,
                    textAlign = TextAlign.Center)
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure { note = "Open your email app to find the link." }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(green, Color.Black)
                ) { Text("Open email app", fontWeight = FontWeight.Bold) }
                TextButton(onClick = {
                    scope.launch { if (!check()) note = "Not verified yet. Tap the link in the email first." }
                }) { Text("I've verified", color = green) }
                TextButton(onClick = {
                    user.sendEmailVerification().addOnCompleteListener {
                        note = if (it.isSuccessful) "Email sent again." else authError(it.exception)
                    }
                }) { Text("Resend email", color = Color.White) }
                TextButton(onClick = onCancel) { Text("Cancel", color = Color.Gray) }
            }
        }
    )
}

private suspend fun succeeded(task: Task<*>): Boolean = suspendCancellableCoroutine { waiting ->
    task.addOnCompleteListener { waiting.resume(it.isSuccessful) }
}