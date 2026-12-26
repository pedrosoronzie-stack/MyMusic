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
    val durationSeconds: Long,
    val uploadedAt: Long = 0
)

object YouTubeMusicClient {

    private var isInitialized = false

    @Synchronized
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
                    durationSeconds = item.duration,
                    uploadedAt = item.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: 0
                )
            }
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        init()
        ServiceList.YouTube.suggestionExtractor.suggestionList(query)
    }

    suspend fun getAudioStreamUrl(videoUrl: String): String? = withContext(Dispatchers.IO) {
        init()
        val streamExtractor: StreamExtractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
        streamExtractor.fetchPage()

        // Pick the highest bitrate audio-only stream (m4a / webm / opus)
        val bestAudio = streamExtractor.audioStreams
            .filter { it.isUrl && it.deliveryMethod == org.schabi.newpipe.extractor.stream.DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { it.averageBitrate }

        bestAudio?.content
    }
}