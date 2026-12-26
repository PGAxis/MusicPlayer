package dev.pgaxis.musicaxs.services

import android.content.Context
import android.provider.MediaStore.Audio.Media
import androidx.annotation.Keep

internal const val MEDIA_PREFIX = "content://media/external/audio/media/"
private val storageRoot = Regex("^(/storage/(emulated/\\d+|[^/]+)|/sdcard)/")

@Keep
data class TrackReference(
    val id: Long,
    val path: String,
    val label: String,
    val seconds: Long
) {
    fun uri() = "$MEDIA_PREFIX$id"
}

internal fun portablePath(path: String): String = path.replace('\\', '/')
    .replace(storageRoot, "")
    .removePrefix("./")

internal data class AlbumTag(val name: String, val dateAdded: Long)

internal class PortableTracks(
    tracks: List<TrackReference>,
    val albumTags: Map<Long, AlbumTag> = emptyMap()
) {
    val byId = tracks.associateBy { it.id }
    private val byFilename by lazy { tracks.groupBy { it.path.substringAfterLast('/').lowercase() } }
    private val byLabel by lazy { tracks.groupBy { it.label.lowercase() } }

    fun match(ref: TrackReference): TrackReference? {
        val path = portablePath(ref.path)
        val candidates = byFilename[path.substringAfterLast('/').lowercase()].orEmpty()
        fun compatible(track: TrackReference) = ref.seconds <= 0 ||
            kotlin.math.abs(track.seconds - ref.seconds) <= 1

        val files = candidates.filter {
            compatible(it) && (ref.label.isBlank() || it.label.equals(ref.label, true))
        }
        files.singleOrNull { it.path.equals(path, true) }?.let { return it }
        files.singleOrNull()?.let { return it }
        if (ref.label.isBlank()) return null
        return byLabel[ref.label.lowercase()]?.singleOrNull(::compatible)
    }

    companion object {
        fun scan(context: Context, includeAlbums: Boolean = false): PortableTracks {
            val projection = buildList {
                addAll(listOf(Media._ID, Media.DATA, Media.DISPLAY_NAME, Media.ARTIST, Media.TITLE, Media.DURATION))
                if (includeAlbums) addAll(listOf(Media.ALBUM, Media.DATE_ADDED))
            }.toTypedArray()
            val cursor = checkNotNull(context.contentResolver.query(
                Media.EXTERNAL_CONTENT_URI, projection, null, null, null
            ))
            return cursor.use {
                val tracks = mutableListOf<TrackReference>()
                val tags = mutableMapOf<Long, AlbumTag>()
                while (it.moveToNext()) {
                    val path = it.getString(1) ?: it.getString(2) ?: continue
                    if (includeAlbums) tags[it.getLong(0)] = AlbumTag(it.getString(6) ?: "Unknown", it.getLong(7))
                    tracks += TrackReference(
                        it.getLong(0), portablePath(path),
                        "${it.getString(3)} - ${it.getString(4)}", it.getLong(5) / 1000
                    )
                }
                PortableTracks(tracks, tags)
            }
        }
    }
}
