package dev.pgaxis.musicaxs.settings

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import dev.pgaxis.musicaxs.models.Order
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class FavouritesSave private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: FavouritesSave? = null

        fun getInstance(context: Context): FavouritesSave =
            instance ?: synchronized(this) {
                instance ?: FavouritesSave(context.applicationContext)
                    .also { instance = it }
            }
    }

    private val store = FavouriteStore(context.filesDir, "favourites")

    private val _favourites = mutableStateMapOf<Long, Long>()

    private val _order = MutableStateFlow(Order.CUSTOM)
    val orderFlow: StateFlow<Order> = _order.asStateFlow()

    fun isFavourite(uri: Uri): Boolean = idOf(uri) in _favourites

    fun toggle(uri: Uri, liked: Boolean) {
        val id = idOf(uri)

        if (liked) {
            if (id in _favourites) return

            _favourites[id] = _favourites.size.toLong()
        } else {
            if (_favourites.remove(id) == null) return

            normalizeOrder()
        }

        save()
    }

    val order: Order
        get() = _order.value

    fun setOrderState(order: Order) {
        if (_order.value == order) return
        _order.value = order
        save()
    }

    val orderedIdsFlow: Flow<List<Long>> = snapshotFlow {
        _favourites.entries
            .sortedBy { it.value }
            .map { it.key }
    }

    internal fun snapshot() = FavouriteData(_favourites.keys.sortedBy { _favourites[it] }, order)

    private fun save() = store.save(snapshot().ids, order)

    internal fun restore(data: FavouriteData) {
        applyData(data)
        save()
        store.flush()
    }

    private fun applyData(data: FavouriteData) {
        _order.value = data.order
        _favourites.clear()
        data.ids.forEachIndexed { index, id -> _favourites[id] = index.toLong() }
    }

    fun reorder(songIds: List<Long>) {
        if (songIds.size != _favourites.size ||
            songIds.toSet() != _favourites.keys
        ) {
            throw IllegalArgumentException(
                "New order must contain every favourite ID exactly once"
            )
        }

        songIds.forEachIndexed { index, id ->
            _favourites[id] = index.toLong()
        }

        save()
    }

    fun removeDeletedSongs(context: Context) {
        val deletedIds = _favourites.keys - queryExistingSongIds(context)

        if (deletedIds.isEmpty()) return

        deletedIds.forEach { id ->
            _favourites.remove(id)
        }

        normalizeOrder()
        save()
    }

    private fun normalizeOrder() {
        _favourites.entries
            .sortedBy { it.value }
            .map { it.key }
            .forEachIndexed { index, id ->
                _favourites[id] = index.toLong()
            }
    }

    private fun queryExistingSongIds(context: Context): Set<Long> {
        val ids = mutableSetOf<Long>()

        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID),
            null,
            null,
            null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)

            while (cursor.moveToNext()) {
                ids.add(cursor.getLong(idCol))
            }
        }

        return ids
    }

    private fun idOf(uri: Uri): Long =
        uri.lastPathSegment?.toLongOrNull()
            ?: throw IllegalArgumentException("Not a MediaStore URI: $uri")

    init {
        applyData(store.data)
    }
}