package dev.pgaxis.musicaxs.settings

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.Flow

class FavouritedPlaylistsSave private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: FavouritedPlaylistsSave? = null

        fun getInstance(context: Context): FavouritedPlaylistsSave =
            instance ?: synchronized(this) {
                instance ?: FavouritedPlaylistsSave(context.applicationContext).also { instance = it }
            }
    }

    private val store = FavouriteStore(context.filesDir, "favourited_playlists")
    private val favourites = mutableStateListOf<Long>().apply { addAll(store.data.ids) }

    fun isFavourited(playlistId: Long): Boolean = playlistId in favourites

    fun toggle(playlistId: Long) {
        if (!favourites.remove(playlistId)) favourites.add(playlistId)
        store.save(favourites.toList())
    }

    val idsFlow: Flow<List<Long>> = snapshotFlow { favourites.toList() }
}
