package dev.pgaxis.musicaxs.side_pages

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.funcs.toQueueItem
import dev.pgaxis.musicaxs.models.QueueItem
import dev.pgaxis.musicaxs.orbit.OrbitQueueMove
import dev.pgaxis.musicaxs.repositories.OrbitRepository
import dev.pgaxis.musicaxs.repositories.PlaylistRepository
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.services.QueueSource
import dev.pgaxis.musicaxs.services.canPlayInOrbit
import dev.pgaxis.musicaxs.settings.SettingsSave
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@UnstableApi
class QueueViewModel(application: Application) : AndroidViewModel(application) {
    val context = getApplication<Application>()
    val settings = SettingsSave.getInstance(context)
    val playlistRepo = PlaylistRepository.getInstance(context)
    val queue = mutableStateListOf<MediaItem>()
    val queueItems = mutableStateListOf<QueueItem>()
    val sharedQueue = MusicService.orbitSharedQueueState
    val currentEntryId = MusicService.currentQueueEntryIdState

    private var draggedEntry: Pair<String, Int>? = null

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _lastIndex = MutableStateFlow(_currentIndex.value)
    val lastIndex: StateFlow<Int> = _lastIndex.asStateFlow()

    val availableOwners: StateFlow<Set<String>> = OrbitRepository.getInstance().loadedOwners

    val currentTitle: StateFlow<String> = combine(
        MusicService.queueSourceState,
        MusicService.playlistIdState,
        MusicService.playlistRenamedState,
        sharedQueue
    ) { source, _, state, isShared ->
        if (isShared) return@combine context.getString(R.string.orbit_shared_queue)
        when(source) {
            QueueSource.MANUAL -> context.getString(R.string.queue)
            QueueSource.PLAYLIST -> {
                val name = getPlaylistName()
                if (state) MusicService.changePlaylistRenamedState(false)
                name
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, context.getString(R.string.queue))

    init {
        viewModelScope.launch {
            combine(MusicService.queueState, sharedQueue) { items, isShared -> items to isShared }
                .collectLatest { [items, isShared] ->
                    if (isShared && draggedEntry != null) return@collectLatest
                    if (!isShared) draggedEntry = null
                    if (!MusicService.hasPendingMove) showQueue(items)
                }
        }
        viewModelScope.launch {
            MusicService.currentIndexState.collectLatest {
                _lastIndex.value = _currentIndex.value
                _currentIndex.value = it
            }
        }
    }

    fun onDragStarted(id: String) {
        if (!sharedQueue.value) return
        val index = queue.indexOfFirst { it.mediaId == id }
        if (index >= 0) draggedEntry = id to index
    }

    fun onMove(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices) return
        if (sharedQueue.value && queue[from].mediaId != draggedEntry?.first) return
        queue.add(to, queue.removeAt(from))
        queueItems.add(to, queueItems.removeAt(from))
        if (!sharedQueue.value) MusicService.moveQueueItem(from, to)
    }

    fun onDragStopped() {
        val drag = draggedEntry
        draggedEntry = null
        if (!sharedQueue.value) {
            MusicService.flushPendingMove()
            return
        }
        if (drag == null) return
        val [id, originalIndex] = drag
        val target = queue.indexOfFirst { it.mediaId == id }
        if (target >= 0 && target != originalIndex) {
            MusicService.moveSharedQueueItem(OrbitQueueMove(
                id = id,
                beforeId = queue.getOrNull(target + 1)?.mediaId,
                afterId = queue.getOrNull(target - 1)?.mediaId,
                preferAfter = target > originalIndex
            ))
        }
        showQueue(MusicService.queueState.value)
    }

    fun isUnavailable(index: Int): Boolean =
        sharedQueue.value && queue.getOrNull(index)?.canPlayInOrbit() != true

    fun playAt(index: Int) {
        val item = queue.getOrNull(index) ?: return
        MusicService.playQueueItem(index, item.mediaId)
    }

    fun removeAt(index: Int) {
        if (sharedQueue.value) {
            queue.getOrNull(index)?.let { MusicService.removeQueueEntry(it.mediaId) }
        } else {
            MusicService.removeFromQueue(getApplication(), index)
        }
    }

    private fun showQueue(items: List<MediaItem>) {
        queue.clear()
        queue.addAll(items)
        queueItems.clear()
        queueItems.addAll(items.map { it.toQueueItem() })
    }

    private fun getPlaylistName(): String {
        return when(settings.lastPlaylistId) {
            -1L -> context.getString(R.string.queue)
            0L -> context.getString(R.string.tab_favourites)
            1L -> context.getString(R.string.pls_scr_rec_added)
            2L -> context.getString(R.string.pls_scr_rec_played)
            3L -> context.getString(R.string.pls_scr_most_played)
            4L -> context.getString(R.string.tab_podcasts)
            else -> {
                val playlist = playlistRepo.playlistById(settings.lastPlaylistId)
                if (playlist != null) {
                    "${context.getString(R.string.que_scr_playlist)} ${playlist.name}"
                } else {
                    context.getString(R.string.queue)
                }
            }
        }
    }
}