package dev.pgaxis.musicaxs.repositories

import android.content.Context
import android.net.Uri
import dev.pgaxis.axs.AxsFile
import dev.pgaxis.axs.AxsKeyNotFoundException
import dev.pgaxis.axs.AxsObject
import dev.pgaxis.axs.AxsString
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.models.defaultAlbumId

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

    private fun key(song: Song) = encodeKey("${song.uri}:${song.dateAdded}")

    // AXS uses dots as path separators.
    private fun encodeKey(key: String) = Uri.encode(key).replace(".", "%2E")
}
