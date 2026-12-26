package com.example.mymusic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem

data class SongItem(
    val title: String,
    val artist: String,
    val url: String,
    val thumbnailUrl: String?,
    val durationSeconds: Long
)

object YouTubeMusicClient {

    private var isInitialized = false

    fun init() {
        if (!isInitialized) {
            NewPipe.init(NewPipeDownloader.getInstance())
            isInitialized = true
        }
    }

    suspend fun search(query: String): List<SongItem> = withContext(Dispatchers.IO) {
        init()
        val extractor = ServiceList.YouTube.getSearchExtractor(query)
        extractor.fetchPage()

        extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .map { item ->
                SongItem(
                    title = item.name,
                    artist = item.uploaderName ?: "Unknown Artist",
                    url = item.url,
                    thumbnailUrl = item.thumbnails.lastOrNull()?.url,
                    durationSeconds = item.duration
                )
            }
    }

    suspend fun getAudioStreamUrl(videoUrl: String): String? = withContext(Dispatchers.IO) {
        init()
        val streamExtractor: StreamExtractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
        streamExtractor.fetchPage()

        // Pick the highest bitrate audio-only stream (m4a / webm / opus)
        val bestAudio = streamExtractor.audioStreams
            .maxByOrNull { it.averageBitrate }

        bestAudio?.content
    }
}