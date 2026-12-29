package com.example.mymusic

/** The video id, so two spellings of one YouTube link count as the same song. */
fun videoKey(url: String) = url.substringAfter("v=").substringBefore('&')

/**
 * Combines the phone's playlists with a fresh copy from YouTube without losing local edits.
 * [seen] is what YouTube had at the last sync, per playlist:
 *  - on the phone but never on YouTube: added in the app, so keep it
 *  - was on YouTube and now isn't: removed on YouTube, so drop it
 *  - was on YouTube but not on the phone: removed in the app, so leave it out
 * [restoreDeleted] brings back whole playlists that were deleted in the app.
 */
fun mergeYouTube(
    local: List<UserPlaylist>,
    remote: List<UserPlaylist>,
    seen: Map<String, Set<String>>,
    restoreDeleted: Boolean
): Pair<List<UserPlaylist>, Map<String, Set<String>>> {
    val incoming = remote.associateBy { it.id }
    val nowSeen = seen.toMutableMap()
    val merged = local.mapNotNull { mine ->
        if (!mine.id.startsWith("yt_")) return@mapNotNull mine
        val before = seen[mine.id]
        val theirs = incoming[mine.id]
        if (theirs == null) {
            // Gone from YouTube: only what was added in the app survives
            nowSeen[mine.id] = emptySet()
            val own = mine.songs.filter { before == null || videoKey(it.url) !in before }
            return@mapNotNull if (own.isEmpty()) null else mine.copy(songs = own)
        }
        val theirKeys = theirs.songs.mapTo(HashSet()) { videoKey(it.url) }
        val myKeys = mine.songs.mapTo(HashSet()) { videoKey(it.url) }
        val kept = mine.songs.filter {
            val key = videoKey(it.url)
            key in theirKeys || before == null || key !in before
        }
        val fresh = theirs.songs.distinctBy { videoKey(it.url) }.filter {
            val key = videoKey(it.url)
            key !in myKeys && (before == null || key !in before)
        }
        mine.copy(name = theirs.name, songs = kept + fresh)
    }
    val have = local.mapTo(HashSet()) { it.id }
    val added = remote.filter { it.id !in have && (restoreDeleted || it.id !in seen) }
    remote.forEach { list -> nowSeen[list.id] = list.songs.mapTo(HashSet()) { videoKey(it.url) } }
    return (merged + added) to nowSeen
}