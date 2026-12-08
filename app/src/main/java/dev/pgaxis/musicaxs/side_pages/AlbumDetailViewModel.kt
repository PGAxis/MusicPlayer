package dev.pgaxis.musicaxs.side_pages

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pgaxis.musicaxs.models.Album
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.repositories.AlbumRepository
import dev.pgaxis.musicaxs.repositories.SongRepository
import dev.pgaxis.musicaxs.settings.SettingsSave
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class AlbumDetailState(val album: Album?, val songs: List<Song>)

class AlbumDetailViewModel(application: Application) : AndroidViewModel(application) {
    private val _albumId = MutableStateFlow<String?>(null)
    val settings = SettingsSave.getInstance(getApplication())
    private val albumRepo = AlbumRepository.getInstance()

    val state: StateFlow<AlbumDetailState?> = combine(
        _albumId,
        albumRepo.albums,
        albumRepo.isLoaded,
        SongRepository.getInstance().songs
    ) { id, albums, loaded, songs ->
        if (id == null || !loaded) return@combine null
        // Navigation can restore a MediaStore album ID from before library albums were introduced.
        val legacyId = id.toLongOrNull()
        val libraryId = if (legacyId == null) id
            else songs.firstOrNull { it.albumId == legacyId }?.libraryAlbumId
        AlbumDetailState(
            album = albums.find { it.id == libraryId },
            songs = songs.filter { it.libraryAlbumId == libraryId }.sortedBy { it.track }
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun init(albumId: String) {
        _albumId.value = albumId
    }
}
