package com.example.mymusic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Height of the floating player and nav bar, so lists can scroll clear of them. */
val LocalBarHeight = compositionLocalOf { 0.dp }

/** What is playing now, so any song list can mark it. */
object NowPlaying {
    var url by mutableStateOf<String?>(null)
    var playing by mutableStateOf(false)
}

/** Little bouncing bars beside the current song. */
@Composable
fun NowBars() {
    val motion = rememberInfiniteTransition(label = "bars")
    Row(Modifier.padding(end = 6.dp).height(12.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
        listOf(380, 520, 440).forEach { time ->
            val level by motion.animateFloat(
                0.25f, 1f, infiniteRepeatable(tween(time), RepeatMode.Reverse), label = "bar"
            )
            Box(Modifier.width(3.dp).fillMaxHeight(if (NowPlaying.playing) level else 0.35f)
                .background(Color(0xFF1DB954)))
        }
    }
}

private val colors = mutableMapOf<String, Color>()

// Average of the cover, favouring its colorful pixels, darkened so white text stays readable
private fun pick(pixels: IntArray): Color {
    var r = 0f
    var g = 0f
    var b = 0f
    var total = 0f
    val hsv = FloatArray(3)
    pixels.forEach {
        android.graphics.Color.colorToHSV(it, hsv)
        val weight = 0.05f + hsv[1] * hsv[2]
        r += android.graphics.Color.red(it) * weight
        g += android.graphics.Color.green(it) * weight
        b += android.graphics.Color.blue(it) * weight
        total += weight
    }
    android.graphics.Color.RGBToHSV((r / total).toInt(), (g / total).toInt(), (b / total).toInt(), hsv)
    hsv[1] = (hsv[1] * 1.25f).coerceAtMost(0.85f)
    hsv[2] = hsv[2].coerceIn(0.28f, 0.45f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** The main color of a cover picture, fading smoothly when the picture changes. */
@Composable
fun rememberCoverColor(url: String?): Color {
    val context = LocalContext.current
    var color by remember { mutableStateOf(colors[url] ?: Color(0xFF3A3A3A)) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        colors[url]?.let { color = it; return@LaunchedEffect }
        val result = SingletonImageLoader.get(context)
            .execute(ImageRequest.Builder(context).data(url).size(48).allowHardware(false).build())
        val bitmap = (result as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        color = withContext(Dispatchers.Default) {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            pick(pixels)
        }.also { colors[url] = it }
    }
    return animateColorAsState(color, tween(500), label = "cover").value
}

@Composable
fun ActionChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Button(onClick, contentPadding = PaddingValues(horizontal = 14.dp),
        colors = ButtonDefaults.buttonColors(Color(0xFF2A2A2A), Color.White)) {
        Icon(icon, null, Modifier.padding(end = 6.dp).size(18.dp))
        Text(label)
    }
}