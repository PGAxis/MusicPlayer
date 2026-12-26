package dev.pgaxis.musicaxs.settings

import androidx.annotation.Keep
import dev.pgaxis.axs.AxsArray
import dev.pgaxis.axs.AxsFile
import dev.pgaxis.axs.AxsInt
import dev.pgaxis.axs.AxsObject
import dev.pgaxis.axs.axsValueOf
import dev.pgaxis.musicaxs.repositories.AlbumData
import dev.pgaxis.musicaxs.services.MEDIA_PREFIX
import dev.pgaxis.musicaxs.models.QueueItemSource
import dev.pgaxis.musicaxs.models.TabType
import dev.pgaxis.musicaxs.services.PortableTracks
import dev.pgaxis.musicaxs.services.QueueSource
import dev.pgaxis.musicaxs.services.TrackReference
import dev.pgaxis.musicaxs.settings.PlayCountTracker.PlayData
import dev.pgaxis.musicaxs.settings.SettingsSave.SettingsData
import dev.pgaxis.musicaxs.settings.ShuffleSave.ShuffleData
import java.io.File

@Keep
data class TrackIndex(var tracks: List<TrackReference> = emptyList())

@Keep
data class AppPreferences(
    var language: String = "",
    var orbitName: String = "",
    var sharedQueue: Boolean = false
)

internal data class TransferFile(
    val index: TrackIndex,
    val settings: SettingsData? = null,
    val shuffle: ShuffleData? = null,
    val preferences: AppPreferences? = null,
    val favourites: FavouriteData? = null,
    val plays: PlayData? = null,
    val albums: AlbumData? = null
) {
    fun write(path: File) {
        require(!path.exists())
        val file = AxsFile(path.path)
        file.open()
        try {
            file.bind(index)
            settings?.let { file.bind(it) }
            shuffle?.let { file.bind(it) }
            preferences?.let { file.bind(it) }
            favourites?.let { file.bind(it) }
            plays?.let { file.bind(it) }
            albums?.let { file.bind(it) }
            file.set("MusicaxsBackup", 1)
        } finally {
            file.close()
        }
        check(read(path) == this)
    }

    companion object {
        fun read(path: File): TransferFile {
            require(path.isFile)
            val file = AxsFile(path.path)
            file.open()
            try {
                require(file.get("MusicaxsBackup") == AxsInt(1))
                val index = requireNotNull(file.section(TrackIndex()))
                val settings = file.section(SettingsData())
                val shuffle = file.section(ShuffleData())
                val preferences = file.section(AppPreferences())
                val favourites = file.section(FavouriteData())
                val plays = file.section(PlayData())
                val albums = file.section(AlbumData())
                require(albums == null || settings != null)
                require(settings != null || favourites != null || plays != null)
                require((settings == null) == (shuffle == null) && (settings == null) == (preferences == null))
                settings?.let {
                    require(it.repeatMode in 0..2 && it.smartLimit >= 0 && it.maxArtItems >= 0)
                    require(it.tabs.any { tab -> tab.tab == TabType.SONGS.name && tab.visible })
                    require(it.tabs.map { tab -> TabType.valueOf(tab.tab) }.distinct().size == it.tabs.size)
                }
                return TransferFile(index, settings, shuffle, preferences, favourites, plays, albums)
            } finally {
                file.close()
            }
        }

        private fun <T : Any> AxsFile.section(default: T): T? {
            val node = get(requireNotNull(default::class.simpleName)) ?: return null
            require(node is AxsObject)
            val data = bind(default).get()
            for (field in data.javaClass.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
                field.isAccessible = true
                val raw = requireNotNull(node.children[field.name])
                when (val value = field.get(data)) {
                    is List<*> -> require(raw is AxsArray && raw.items.size == value.size)
                    is Enum<*> -> require(raw == axsValueOf(value.name))
                    is String -> require(raw == axsValueOf(value))
                    is Int -> require(raw == axsValueOf(value))
                    is Long -> require(raw == axsValueOf(value))
                    is Boolean -> require(raw == axsValueOf(value))
                }
            }
            return data
        }
    }
}

internal fun String.mediaId(): Long? =
    if (startsWith(MEDIA_PREFIX)) substring(MEDIA_PREFIX.length).toLongOrNull() else null

internal fun TransferFile.referencedIds(): Set<Long> = buildSet {
    settings?.let { data ->
        addAll(data.filteredSongs)
        data.lastSongUri.mediaId()?.let(::add)
        data.lastQueue.mapNotNullTo(this) { it.uri.mediaId() }
    }
    shuffle?.originalQueue?.mapNotNullTo(this) { it.mediaId() }
    albums?.assignments?.mapTo(this) { it.songId }
    favourites?.let { addAll(it.ids) }
    plays?.records?.mapNotNullTo(this) { it.uri.mediaId() }
}

internal fun TransferFile.resolve(library: PortableTracks): Pair<TransferFile, Int> {
    val matches = index.tracks.mapNotNull { ref -> library.match(ref)?.let { ref.id to it } }
    val unique = matches.groupingBy { it.second.id }.eachCount()
    val mapped = matches.filter { unique[it.second.id] == 1 }.toMap()
    val skipped = (referencedIds() - mapped.keys).toMutableSet()
    val restoredAlbums = albums?.let { data ->
        val assignments = data.assignments.mapNotNull { assignment ->
            val destination = mapped[assignment.songId] ?: return@mapNotNull null
            val tag = library.albumTags[destination.id]
            if (tag == null || tag.name != assignment.albumName) {
                skipped.add(assignment.songId)
                return@mapNotNull null
            }
            assignment.copy(songId = destination.id, dateAdded = tag.dateAdded)
        }
        AlbumData(assignments).takeIf { data.assignments.isEmpty() || assignments.isNotEmpty() }
    }
    fun id(source: Long) = mapped[source]?.id
    fun uri(value: String): String? = when {
        value.startsWith("https://") || value.startsWith("http://") -> value
        else -> mapped[value.mediaId()]?.uri()
    }
    val restored = settings?.let { data ->
        val queue = data.lastQueue.mapIndexedNotNull { position, entry ->
            val local = when (entry.source) {
                QueueItemSource.LOCAL -> mapped[entry.uri.mediaId()]?.uri()?.let { entry.copy(uri = it, albumArtUri = it) }
                QueueItemSource.PODCAST -> uri(entry.uri)?.let { entry.copy(uri = it) }
                QueueItemSource.GUEST -> null
            }
            local?.let { position to it }
        }
        val song = uri(data.lastSongUri)
        val current = queue.indexOfFirst { it.first == data.lastQueueIndex && it.second.uri == song }
            .takeIf { it >= 0 } ?: queue.indexOfFirst { it.second.uri == song }.coerceAtLeast(0)
        val selected = queue.getOrNull(current)?.second?.uri ?: song.orEmpty()
        data.copy(
            filteredSongs = data.filteredSongs.mapNotNull(::id),
            lastQueue = queue.map { it.second },
            lastQueueIndex = if (queue.isEmpty()) -1 else current,
            lastSongUri = selected,
            lastPositionMs = if (selected == song) data.lastPositionMs else 0,
            lastDurationMs = if (selected == song) data.lastDurationMs else 0,
            lastPlaylistId = -1,
            lastSyncedPlaylistHash = -1,
            queueSource = QueueSource.MANUAL
        )
    }
    val original = shuffle?.originalQueue?.mapNotNull(::uri).orEmpty()
    val queue = restored?.lastQueue.orEmpty().map { it.uri }
    val validShuffle = queue.isNotEmpty() && queue.groupingBy { it }.eachCount() ==
        original.groupingBy { it }.eachCount()
    return copy(
        settings = restored,
        albums = restoredAlbums,
        shuffle = shuffle?.let { ShuffleData(it.isShuffled && validShuffle, if (validShuffle) original else queue) },
        favourites = favourites?.let { data ->
            val songs = data.ids.mapNotNull(::id).distinct()
            data.copy(ids = songs).takeIf { data.ids.isEmpty() || songs.isNotEmpty() }
        },
        plays = plays?.let { data ->
            val records = data.records.mapNotNull { record ->
                mapped[record.uri.mediaId()]?.uri()?.let { record.copy(uri = it) }
            }
            PlayData(records).takeIf { data.records.isEmpty() || records.isNotEmpty() }
        }
    ) to skipped.size
}
