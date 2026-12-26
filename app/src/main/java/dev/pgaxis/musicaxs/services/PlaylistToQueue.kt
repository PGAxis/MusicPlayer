package dev.pgaxis.musicaxs.services

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.repositories.PlaylistRepository
import dev.pgaxis.musicaxs.repositories.SongRepository
import dev.pgaxis.musicaxs.settings.SettingsSave
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class PlaylistToQueue(
    private val context: Context
) {
    private val settings = SettingsSave.getInstance(context)

    // Process-wide lock so overlapping syncs (e.g. one from the ON_START
    // observer and one from a library scan) can never both queue the same song.
    private companion object {
        val syncMutex = Mutex()
    }

    @OptIn(UnstableApi::class)
    private fun isCurrentPlaylist(playlistId: Long): Boolean {
        if (MusicService.orbitSharedQueueState.value) return false
        val current = settings.lastPlaylistId
        val matched = current == playlistId
        Log.d("PlaylistToQueue", "try: $playlistId, current: $current, matched: $matched")
        return matched
    }

    @OptIn(UnstableApi::class)
    fun addSongIfCurrent(playlistId: Long, song: Song) {
        if (!isCurrentPlaylist(playlistId)) return

        Handler(Looper.getMainLooper()).post {
            if (!isCurrentPlaylist(playlistId) || MusicService.playerInstance == null) return@post
            MusicService.addToQueue(
                context = context,
                song = song,
                applyShuffleRandomness = MusicService.isShuffled,
                resetPlaylist = false
            )
        }
    }

    @OptIn(UnstableApi::class)
    fun removeIfCurrent(playlistId: Long, song: Song, index: Int): Boolean {
        if (!isCurrentPlaylist(playlistId)) return false
        if (MusicService.isShuffled) {
            MusicService.removeFromQueue(context, song.uri.toString())
        } else {
            MusicService.removeFromQueue(context, index)
        }
        return true
    }

    @OptIn(UnstableApi::class)
    fun reorderIfCurrent(playlistId: Long, songs: List<Song>): Boolean {
        if (!isCurrentPlaylist(playlistId)) return false
        MusicService.reorderQueueTo(context, songs.map { it.uri.toString() })
        return true
    }

    @OptIn(UnstableApi::class)
    suspend fun syncQueueWithPlaylist() {
        if (MusicService.orbitSharedQueueState.value || settings.queueSource != QueueSource.PLAYLIST) return
        val playlistId = settings.lastPlaylistId

        syncMutex.withLock {
            // Re-check inside the lock: state may have changed while waiting.
            if (MusicService.orbitSharedQueueState.value || settings.queueSource != QueueSource.PLAYLIST) return@withLock
            if (playlistId != settings.lastPlaylistId) return@withLock

            val playlist = PlaylistRepository.getInstance(context).playlistById(playlistId) ?: return@withLock

            val currentHash = playlist.songIds.stableHash(playlistId)
            if (currentHash == settings.lastSyncedPlaylistHash) return@withLock

            val songsById = SongRepository.getInstance().songs.value.associateBy { it.id }
            val playlistSongs = playlist.songIds.mapNotNull { songsById[it] }
            if (playlistSongs.isEmpty()) return@withLock

            // Both callers run on IO. Read and update the live queue in one main-thread
            // turn, and keep the lock until insertion and hash recording have finished.
            val synced = withContext(Dispatchers.Main.immediate) {
                if (!isCurrentPlaylist(playlistId) || settings.queueSource != QueueSource.PLAYLIST) {
                    return@withContext false
                }
                if (!MusicService.syncMissingFromPlaylist(context, playlistSongs)) return@withContext false
                settings.lastSyncedPlaylistHash = currentHash
                true
            }
            if (synced) settings.flush()
        }
    }
}
