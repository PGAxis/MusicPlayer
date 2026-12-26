package dev.pgaxis.musicaxs.repositories

import android.content.Context
import android.net.Uri
import androidx.annotation.Keep
import dev.pgaxis.axs.AxsFile
import dev.pgaxis.axs.AxsKeyNotFoundException
import dev.pgaxis.axs.AxsObject
import dev.pgaxis.axs.AxsString
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.models.defaultAlbumId
import dev.pgaxis.musicaxs.services.MEDIA_PREFIX
import dev.pgaxis.musicaxs.services.PortableTracks

@Keep
internal data class AlbumAssignment(
    val songId: Long,
    val dateAdded: Long,
    val albumName: String,
    val albumId: String
)

@Keep
internal data class AlbumData(var assignments: List<AlbumAssignment> = emptyList())

internal class AlbumAssignments private constructor(context: Context) {
    companion object {
        private const val ASSIGNMENTS = "assignments"

        @Volatile
        private var instance: AlbumAssignments? = null

        fun getInstance(context: Context): AlbumAssignments =
            instance ?: synchronized(this) {
                instance ?: AlbumAssignments(context.applicationContext).also { instance = it }
            }
    }

    private val file by lazy {
        AxsFile(context.filesDir.resolve("album_assignments.axs").path).apply { open() }
    }

    fun applyTo(songs: List<Song>): List<Song> {
        val assignments = (file.get(ASSIGNMENTS) as? AxsObject)?.children.orEmpty()
        return songs.map { song ->
            val assignment = (assignments[key(song)] as? AxsString)?.value
            // A different tag name means an external edit. Let it group by name again.
            if (assignment == null || assignment.substringAfter('\n', "") != song.album) song
            else song.copy(libraryAlbumId = assignment.substringBefore('\n'))
        }
    }

    fun save(song: Song, albumName: String, albumId: String) {
        val path = "$ASSIGNMENTS.${key(song)}"
        if (albumId == defaultAlbumId(albumName)) {
            try {
                file.delete(path)
            } catch (_: AxsKeyNotFoundException) {
                // The song already uses the default album.
            }
        } else {
            file.set(path, AxsString("$albumId\n$albumName"))
        }
    }

    fun snapshot(library: PortableTracks): AlbumData {
        val saved = (file.get(ASSIGNMENTS) as? AxsObject)?.children.orEmpty()
        if (saved.isEmpty()) return AlbumData()
        return AlbumData(library.albumTags.mapNotNull { [id, tag] ->
            val value = (saved[key(id, tag.dateAdded)] as? AxsString)?.value ?: return@mapNotNull null
            if (value.substringAfter('\n', "") != tag.name) return@mapNotNull null
            AlbumAssignment(id, tag.dateAdded, tag.name, value.substringBefore('\n'))
        })
    }

    fun restore(data: AlbumData) {
        val values = data.assignments.associate {
            key(it.songId, it.dateAdded) to AxsString("${it.albumId}\n${it.albumName}")
        }
        file.set(ASSIGNMENTS, AxsObject(values))
    }

    private fun key(song: Song) = key(song.id, song.dateAdded)
    private fun key(id: Long, dateAdded: Long) = encodeKey("$MEDIA_PREFIX$id:$dateAdded")

    // AXS uses dots as path separators.
    private fun encodeKey(key: String) = Uri.encode(key).replace(".", "%2E")
}
