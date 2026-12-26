package com.example.mymusic

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem

private val photos = ConcurrentHashMap<String, String>()

private suspend fun artistPhoto(name: String): String = withContext(Dispatchers.IO) {
    photos[name] ?: run {
        YouTubeMusicClient.init()
        val search = ServiceList.YouTube.getSearchExtractor(name, listOf("channels"), "")
        search.fetchPage()
        val channels = search.initialPage.items.filterIsInstance<ChannelInfoItem>()
        val match = channels.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: channels.firstOrNull()
        (match?.thumbnails?.lastOrNull()?.url ?: "").also { photos[name] = it }
    }
}

/** The artist's channel picture, with a person icon while loading or if there is none. */
@Composable
fun ArtistImage(name: String) {
    var url by remember(name) { mutableStateOf(photos[name].orEmpty()) }
    LaunchedEffect(name) {
        try {
            url = artistPhoto(name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    if (url.isEmpty()) Icon(Icons.Filled.Person, name, tint = Color(0xFF1ED760))
    else AsyncImage(model = url, contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}