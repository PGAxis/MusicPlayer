package dev.pgaxis.musicaxs.funcs

import android.net.Uri
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.google.gson.JsonObject
import dev.pgaxis.musicaxs.models.OrbitSong
import dev.pgaxis.musicaxs.models.PodcastEpisode
import dev.pgaxis.musicaxs.models.PodcastFeed
import dev.pgaxis.musicaxs.models.QueueItem
import dev.pgaxis.musicaxs.models.QueueItemSource
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.orbit.OrbitAudioProtocol

fun String.splitByArtistSeparator(regex: Regex?): List<String> =
    if (regex == null) listOf(trim()).filter { it.isNotEmpty() }
    else split(regex).map { it.trim() }.filter { it.isNotEmpty() }

fun Song.toMediaItem(
    source: QueueItemSource = QueueItemSource.LOCAL,
    deviceId: String? = null
) = MediaItem.Builder()
    .setUri(uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setArtworkUri(uri)
            .setExtras(Bundle().apply {
                putString("source", source.name)
                deviceId?.let { putString("deviceId", it) }
            })
            .build()
    )
    .build()

fun Song.toQueueItem(source: QueueItemSource = QueueItemSource.LOCAL): QueueItem {
    return QueueItem(
        uri = uri.toString(),
        title = title,
        artist = artist,
        albumArtUri = albumArtUri?.toString(),
        durationMs = durationMs,
        source = source
    )
}

fun PodcastEpisode.toMediaItem(feed: PodcastFeed) = MediaItem.Builder()
    .setUri(playbackUrl)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(feed.title)
            .setArtworkUri(feed.artUrl?.toUri())
            .setExtras(Bundle().apply {
                putString("source", QueueItemSource.PODCAST.name)
                putString("podcastUrl", audioUrl)
            })
            .build()
    )
    .build()

fun PodcastEpisode.toQueueItem(feed: PodcastFeed): QueueItem {
    return QueueItem(
        uri = audioUrl,
        title = title,
        artist = feed.title,
        albumArtUri = feed.artUrl,
        durationMs = durationMs,
        source = QueueItemSource.PODCAST
    )
}

fun MediaItem.toQueueItem(): QueueItem {
    val extras = mediaMetadata.extras
    val source = extras?.getString("source")
        ?.let { runCatching { QueueItemSource.valueOf(it) }.getOrNull() }
        ?: QueueItemSource.LOCAL
    val deviceId = extras?.getString("deviceId")
    return QueueItem(
        uri = localConfiguration?.uri?.toString() ?: "",
        title = mediaMetadata.title?.toString() ?: "",
        artist = mediaMetadata.artist?.toString() ?: "",
        albumArtUri = mediaMetadata.artworkUri?.toString(),
        durationMs = 0L,
        source = source,
        deviceId = deviceId
    )
}

fun OrbitSong.placeholderUri(): Uri = Uri.Builder()
    .scheme(OrbitAudioProtocol.SCHEME)
    .authority(ownerDeviceId)
    .appendPath(localSongId.toString())
    .build()

fun OrbitSong.artworkUri(): Uri? = if (hasAlbumArt) placeholderUri() else null

fun OrbitSong.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(orbitId)
    .setUri(placeholderUri())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setDurationMs(durationMs)
            .setArtworkUri(artworkUri())
            .setExtras(Bundle().apply {
                putString("source", QueueItemSource.GUEST.name)
                putString("deviceId", ownerDeviceId)
            })
            .build()
    )
    .build()

fun OrbitSong.toQueueItem(): QueueItem = QueueItem(
    uri = placeholderUri().toString(),
    title = title,
    artist = artist,
    albumArtUri = artworkUri()?.toString(),
    durationMs = durationMs,
    source = QueueItemSource.GUEST,
    deviceId = ownerDeviceId
)

fun JsonObject.first(vararg names: String) =
    names.firstNotNullOfOrNull { get(it) }
