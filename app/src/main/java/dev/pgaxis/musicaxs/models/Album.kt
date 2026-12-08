package dev.pgaxis.musicaxs.models

import android.net.Uri
import dev.pgaxis.musicaxs.funcs.splitByArtistSeparator
import java.util.UUID

data class Album(
    val id: String,
    val name: String,
    val artist: String?,
    val songCount: Int,
    val albumArtUri: Uri?,
    val edition: Int? = null
)

fun defaultAlbumId(name: String): String = UUID.nameUUIDFromBytes(name.toByteArray(Charsets.UTF_8)).toString()

fun deriveAlbums(songs: List<Song>, separator: Regex?): List<Album> =
    songs.groupBy { it.libraryAlbumId }.map { [id, albumSongs] ->
        val coverSong = albumSongs.minBy { it.track }
        val artistNames = albumSongs.map { song ->
            song.artist.splitByArtistSeparator(separator)
                .filter { it.isNotEmpty() && it != "Unknown" }
        }
        val common = artistNames.first().filter { name ->
            artistNames.all { names -> names.any { it.equals(name, ignoreCase = true) } }
        }.distinct()

        Album(
            id = id,
            name = coverSong.album,
            artist = common.joinToString(", ").ifEmpty { null },
            songCount = albumSongs.size,
            albumArtUri = coverSong.uri
        )
    }.groupBy { it.name }.flatMap { [name, editions] ->
        if (editions.size == 1) editions
        else editions.sortedWith(compareBy({ it.id != defaultAlbumId(name) }, { it.id }))
            .mapIndexed { index, album -> album.copy(edition = index + 1) }
    }
