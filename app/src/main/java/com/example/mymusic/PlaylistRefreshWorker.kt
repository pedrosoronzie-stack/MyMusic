package com.example.mymusic

import android.app.ActivityManager
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth

/** Adds new YouTube songs while the app is closed. */
class PlaylistRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private fun appOpen(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }

    override suspend fun doWork(): Result {
        // While the app is on screen it refreshes itself; writing now could be overwritten
        if (appOpen()) return Result.success()
        val library = libraryName(applicationContext)
        val store = LibraryStore(applicationContext)
        val fresh = fetchImported(store.playlists())
        if (fresh.isEmpty() || appOpen() || libraryName(applicationContext) != library) return Result.success()
        applyYouTube(store, store.playlists(), fresh, restoreDeleted = false)
        // Marked as not yet uploaded, so the next app start backs it up
        FirebaseAuth.getInstance().currentUser?.uid?.let {
            applicationContext.getSharedPreferences("cloudDirty_$it", 0).edit()
                .putBoolean("library/playlists", true).putBoolean("library/youtubeSeen", true).apply()
        }
        return Result.success()
    }
}