package com.example.mymusic

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File

/** Changes the name and photo shown in MyMusic only, not the Google account. */
@Composable
fun EditProfileDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("account", 0) }
    var name by remember { mutableStateOf(prefs.getString("customName", null) ?: prefs.getString("name", "").orEmpty()) }
    var photo by remember { mutableStateOf(prefs.getString("customPhoto", null) ?: prefs.getString("photo", null)) }
    var picked by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) try {
            val file = File(context.filesDir, "avatar_${System.currentTimeMillis()}.jpg")
            context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            picked = Uri.fromFile(file).toString()
            photo = picked
        } catch (_: Exception) {
        }
    }
    fun pick() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit profile") },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val shape = Modifier.size(96.dp).clip(CircleShape).clickable { pick() }
                if (photo.isNullOrEmpty()) Icon(Icons.Filled.AccountCircle, "Profile photo", shape)
                else AsyncImage(model = photo, contentDescription = "Profile photo", modifier = shape,
                    contentScale = ContentScale.Crop)
                TextButton(onClick = { pick() }) { Text("Change photo") }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val edit = prefs.edit()
                if (name.isNotBlank()) edit.putString("customName", name.trim())
                picked?.let { edit.putString("customPhoto", it) }
                edit.apply()
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}