package dev.pgaxis.musicaxs.tabs

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pgaxis.musicaxs.models.Album
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import dev.pgaxis.musicaxs.repositories.AlbumRepository

sealed interface AlbumsUiState {
    data object Loading : AlbumsUiState
    data class Ready(val albums: List<Album>) : AlbumsUiState
    data class Error(val message: String) : AlbumsUiState
}

class AlbumsViewModel(app: Application) : AndroidViewModel(app) {
    private val _uiState = MutableStateFlow<AlbumsUiState>(AlbumsUiState.Loading)
    val uiState: StateFlow<AlbumsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val repo = AlbumRepository.getInstance()
            combine(repo.albums, repo.isLoaded) { albums, loaded ->
                if (loaded) AlbumsUiState.Ready(albums) else AlbumsUiState.Loading
            }.collect {
                _uiState.value = it
            }
        }
    }
}
