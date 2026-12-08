package dev.pgaxis.musicaxs.templates

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.models.Album

@Composable
fun albumSubtitle(album: Album): String {
    val artist = album.artist ?: stringResource(R.string.various_artists)
    return album.edition?.let { stringResource(R.string.album_edition_artist, artist, it) } ?: artist
}
