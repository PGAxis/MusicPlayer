package dev.pgaxis.musicaxs.services

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream
import java.io.OutputStream

object M3uHandler {
    fun export(context: Context, ids: List<Long>, out: OutputStream): Int {
        val tracks = PortableTracks.scan(context)
        val writer = out.bufferedWriter()
        writer.write("#EXTM3U\n")
        val selected = ids.mapNotNull(tracks.byId::get)
        selected.forEach { track ->
            val label = track.label.replace(Regex("[\r\n]"), " ")
            writer.write("#EXTINF:${track.seconds},$label\n")
            writer.write("./${track.path}\n")
        }
        writer.flush()
        return ids.size - selected.size
    }

    data class ImportedPlaylist(val songIds: List<Long>, val skipped: Int)

    fun import(context: Context, input: InputStream): ImportedPlaylist {
        val tracks = PortableTracks.scan(context)
        val entries = parse(input)
        val ids = entries.mapNotNull { tracks.match(it)?.id }
        return ImportedPlaylist(ids, entries.size - ids.size)
    }

    internal fun parse(input: InputStream): List<TrackReference> = buildList {
        var label = ""
        var seconds = -1L
        input.bufferedReader().forEachLine { raw ->
            val line = raw.removePrefix("\uFEFF").trim()
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                seconds = line.substringAfter(':').substringBefore(',').toLongOrNull() ?: -1
                label = line.substringAfter(',', "").trim()
            } else if (line.isNotEmpty() && !line.startsWith('#')) {
                // Older exports sometimes contained only a device-specific content URI.
                val path = if (line.startsWith("content://")) "" else line
                add(TrackReference(0, path, label, seconds))
                label = ""
                seconds = -1
            }
        }
    }

    fun playlistNameFrom(context: Context, uri: Uri): String {
        val name = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
            }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: ""
        return name.replace(Regex("\\.m3u8?$", RegexOption.IGNORE_CASE), "").trim()
    }
}