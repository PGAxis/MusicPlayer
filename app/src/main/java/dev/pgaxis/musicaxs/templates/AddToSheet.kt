package dev.pgaxis.musicaxs.templates

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pgaxis.musicaxs.BannerCenter
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.settings.FavouritesSave
import dev.pgaxis.musicaxs.repositories.PlaylistRepository
import dev.pgaxis.musicaxs.services.PlaylistToQueue

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToSheet(
    song: Song,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val favourites = remember { FavouritesSave.getInstance(context) }
    val playlists = remember { PlaylistRepository.getInstance(context).playlists.value }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
                .background(MaterialTheme.colorScheme.background)
        ) {
            Text(
                text = stringResource(R.string.add_to),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )

            HorizontalDivider()

            val addedToQueueMessage = stringResource(R.string.added_to_queue, song.title)

            ListItem(
                leadingContent = {
                    Icon(painterResource(R.drawable.queue), null, Modifier.size(15.dp))
                },
                modifier = Modifier.clickable {
                    MusicService.addToQueue(context, song)
                    BannerCenter.show(message = addedToQueueMessage)
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.queue))
            }


            val isFav = favourites.isFavourite(song.uri)
            val addedToFavouritesMessage = stringResource(R.string.added_to_favourites, song.title)
            val removedFromFavouritesMessage = stringResource(R.string.removed_from_favourites, song.title)
            ListItem(
                leadingContent = {
                    Icon(
                        painterResource(if (isFav) R.drawable.heart_filled else R.drawable.heart_outline),
                        null, Modifier.size(15.dp)
                    )
                },
                modifier = Modifier.clickable {
                    if (MusicService.currentUri == song.uri) MusicService.like(favourites)
                    else favourites.toggle(song.uri, !isFav)
                    BannerCenter.show(message = if (!isFav) addedToFavouritesMessage else removedFromFavouritesMessage)
                    onDismiss()
                }
            ) {
                Text(
                    stringResource(if (isFav) R.string.rm_from_fav else R.string.add_to_fav),
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            if (playlists.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.add_to_playlist),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                playlists.forEach { playlist ->
                    val addedToPlaylistMessage = stringResource(R.string.added_to_playlist, song.title, playlist.name)
                    ListItem(
                        leadingContent = {
                            Image(
                                painterResource(R.drawable.small_icon_w_bg),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clip(RoundedCornerShape(5.dp))
                            )
                        },
                        modifier = Modifier.clickable {
                            PlaylistRepository.getInstance(context).addSong(playlist.id, song.id)
                            PlaylistToQueue(context).addSongIfCurrent(playlist.id, song)
                            BannerCenter.show(message = addedToPlaylistMessage)
                            onDismiss()
                        }
                    ) {
                        Text(playlist.name, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }

            }
        }
    }
}
