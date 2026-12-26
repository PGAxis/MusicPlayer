package dev.pgaxis.musicaxs.settings

import android.content.Context
import android.net.Uri
import dev.pgaxis.musicaxs.repositories.AlbumAssignments
import dev.pgaxis.musicaxs.services.PortableTracks
import java.io.File

internal object SettingsTransfer {
    // AXS needs a seekable path. Never bind or modify the document selected by the user.
    @Synchronized
    private fun <T> staging(context: Context, action: (File) -> T): T {
        val temp = context.cacheDir.resolve("transfer.axs")
        temp.delete()
        return try {
            action(temp)
        } finally {
            temp.delete()
        }
    }

    fun export(context: Context, uri: Uri, data: TransferFile) = staging(context) { path ->
        val library = PortableTracks.scan(context, includeAlbums = data.settings != null)
        val backup = if (data.settings != null) {
            data.copy(albums = AlbumAssignments.getInstance(context).snapshot(library))
        } else data
        val ids = backup.referencedIds()
        val tracks = ids.mapNotNull(library.byId::get)
        backup.copy(index = TrackIndex(tracks)).write(path)
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { out ->
            path.inputStream().use { it.copyTo(out) }
        }
        ids.size - tracks.size
    }

    fun read(context: Context, uri: Uri) = staging(context) { path ->
        checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            path.outputStream().use { input.copyTo(it) }
        }
        val backup = TransferFile.read(path)
        backup.resolve(PortableTracks.scan(context, includeAlbums = backup.albums != null))
    }
}
