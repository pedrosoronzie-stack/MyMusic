package com.example.mymusic

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Boost in dB for a band at this frequency
private val presets: List<Pair<String, (Int) -> Float>> = listOf(
    "Flat" to { _ -> 0f },
    "Bass" to { hz -> if (hz < 150) 7f else if (hz < 500) 4f else 0f },
    "Vocal" to { hz -> if (hz in 500..5000) 4f else -2f },
    "Treble" to { hz -> if (hz > 3000) 6f else if (hz > 800) 2f else 0f }
)

@Composable
fun EqualizerDialog(onDismiss: () -> Unit) {
    val prefs = settingsPrefs(LocalContext.current)
    val bands = PlaybackService.eqBands
    val limit = PlaybackService.eqLimitDb
    var on by remember { mutableStateOf(prefs.getBoolean("eqOn", false)) }
    var levels by remember {
        val saved = prefs.getString("eqLevels", "").orEmpty().split(",").mapNotNull { it.toFloatOrNull() }
        mutableStateOf(List(bands.size) { saved.getOrElse(it) { 0f } })
    }
    fun save(new: List<Float>, enabled: Boolean) {
        levels = new
        on = enabled
        prefs.edit().putBoolean("eqOn", enabled).putString("eqLevels", new.joinToString(",")).apply()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Equalizer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (bands.isEmpty()) Text("This phone doesn't support the equalizer.")
                else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("On", Modifier.weight(1f))
                        Switch(on, { save(levels, it) })
                    }
                    presets.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                            row.forEach { (label, curve) ->
                                OutlinedButton(
                                    onClick = { save(bands.map { curve(it).coerceIn(-limit, limit) }, true) },
                                    modifier = Modifier.weight(1f)
                                ) { Text(label, color = Color(0xFF1DB954)) }
                            }
                        }
                    }
                    bands.forEachIndexed { i, hz ->
                        val name = if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"
                        Text("$name   ${levels[i].toInt()} dB", fontSize = 12.sp)
                        Slider(
                            value = levels[i],
                            onValueChange = { v -> save(levels.toMutableList().also { it[i] = v }, true) },
                            valueRange = -limit..limit
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}