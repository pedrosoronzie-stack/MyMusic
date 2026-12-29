package com.example.mymusic

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth

/** True when this login has a password (Google logins don't). */
fun hasPassword() =
    FirebaseAuth.getInstance().currentUser?.providerData?.any { it.providerId == "password" } == true

@Composable
fun ChangePasswordDialog(onDismiss: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun save() {
        val user = FirebaseAuth.getInstance().currentUser
        val email = user?.email
        when {
            user == null || email == null -> message = "Log out and log in again first."
            current.isEmpty() -> message = "Enter your current password."
            new.length < 6 -> message = "New password needs at least 6 characters."
            new != again -> message = "The new passwords don't match."
            else -> {
                busy = true
                message = ""
                // Firebase wants the old password checked again before changing it
                user.reauthenticate(EmailAuthProvider.getCredential(email, current)).addOnCompleteListener { check ->
                    if (!check.isSuccessful) {
                        busy = false
                        message = authError(check.exception).replace("Wrong email or password.",
                            "Your current password is wrong.")
                    } else user.updatePassword(new).addOnCompleteListener {
                        busy = false
                        message = if (it.isSuccessful) "Password changed." else authError(it.exception)
                        if (it.isSuccessful) { current = ""; new = ""; again = "" }
                    }
                }
            }
        }
    }

    @Composable
    fun Field(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation()
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change password") },
        text = {
            Column {
                Field("Current password", current) { current = it }
                Field("New password", new) { new = it }
                Field("Confirm new password", again) { again = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(show, { show = it })
                    Text("Show passwords")
                }
                if (message.isNotEmpty()) Text(message, color = Color(0xFF1ED760))
            }
        },
        confirmButton = { TextButton(onClick = ::save, enabled = !busy) { Text(if (busy) "Saving..." else "Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}