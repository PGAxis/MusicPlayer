package dev.pgaxis.musicaxs.side_pages

import android.app.Application
import android.app.PendingIntent
import android.content.ContentValues
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pgaxis.musicaxs.models.Album
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.models.defaultAlbumId
import dev.pgaxis.musicaxs.repositories.AlbumAssignments
import dev.pgaxis.musicaxs.repositories.AlbumRepository
import dev.pgaxis.musicaxs.repositories.SongRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.arrayOf
import kotlin.math.pow
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

private sealed interface AlbumChoice {
    val id: String
    data class Existing(override val id: String) : AlbumChoice
    data class New(override val id: String) : AlbumChoice
}

class SongDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val context = getApplication<Application>()
    private val songRepo = SongRepository.getInstance()
    private val albumRepo = AlbumRepository.getInstance()
    private val albumAssignments = AlbumAssignments.getInstance(context)
    val libraryAlbums = albumRepo.albums

    var title by mutableStateOf("")
        private set
    var artist by mutableStateOf("")
        private set
    var album by mutableStateOf("")
        private set
    var track by mutableStateOf("")
        private set
    var duration by mutableStateOf("")
        private set
    var fileSize by mutableStateOf("")
        private set
    var mimeType by mutableStateOf("")
        private set
    var filePath: String? by mutableStateOf("")
        private set

    var isLoading by mutableStateOf(true)
        private set

    var isSaving by mutableStateOf(false)
        private set

    var isEditable by mutableStateOf(false)
        private set

    var canAssignAlbum by mutableStateOf(false)
        private set
    var saveFailed by mutableStateOf(false)
        private set

    private var albumChoice by mutableStateOf<AlbumChoice?>(null)
    private var originalTitle = ""
    private var originalArtist = ""
    private var originalAlbum = ""
    private var originalAlbumId = ""
    private var originalTrack = ""

    private var currentUri: Uri? = null
    private var currentSong: Song? = null

    val albumTargetId: String get() = albumChoice?.id ?: defaultAlbumId(album)
    val creatingAlbum: Boolean get() = albumChoice is AlbumChoice.New

    private val hasTagChanges: Boolean
        get() = title != originalTitle ||
                artist != originalArtist ||
                album != originalAlbum ||
                track != originalTrack

    val isModified: Boolean get() = hasTagChanges || albumTargetId != originalAlbumId

    fun load(uri: Uri) {
        currentUri = uri

        viewModelScope.launch(Dispatchers.IO) {
            val song = songRepo.resolveSong(uri)
                ?: songRepo.filteredSongs.value.find { it.uri == uri }
                ?: songRepo.resolveSong(context, uri)?.let { albumAssignments.applyTo(listOf(it)).first() }

            val projection = arrayOf(
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATA
            )

            context.contentResolver.query(uri, projection, null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val m = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)) ?: ""
                        val s = formatBytes(cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)))
                        val path = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA))

                        val t = song?.title ?: ""
                        val a = song?.artist ?: ""
                        val al = song?.album ?: ""
                        val tr = (song?.track ?: 0).toString()
                        val d = formatDuration(song?.durationMs ?: 0L)

                        withContext(Dispatchers.Main) {
                            currentSong = song
                            title = t; artist = a; album = al; track = tr
                            duration = d; mimeType = m; fileSize = s
                            isEditable = m in setOf("audio/mpeg", "audio/mp4", "audio/opus", "audio/ogg", "audio/x-m4a")
                            originalTitle = t; originalArtist = a
                            originalAlbum = al; originalTrack = tr
                            originalAlbumId = song?.libraryAlbumId ?: defaultAlbumId(al)
                            albumChoice = AlbumChoice.Existing(originalAlbumId)
                            canAssignAlbum = song != null
                            filePath = path?.let { formatStoragePath(it) }
                            isLoading = false
                        }
                    }
                }
        }
    }

    fun updateTitle(v: String) { title = v }
    fun updateArtist(v: String) { artist = v }
    fun updateAlbum(v: String) {
        if (album == v) return
        album = v
        albumChoice = if (v == originalAlbum) AlbumChoice.Existing(originalAlbumId) else null
    }

    fun selectAlbum(existing: Album) {
        album = existing.name
        albumChoice = AlbumChoice.Existing(existing.id)
    }

    fun createAlbum() {
        val name = if (isEditable) album.trim() else album
        if (name.isBlank()) return
        album = name
        val nameExists = originalAlbum == name || libraryAlbums.value.any { it.name == name } ||
            songRepo.filteredSongs.value.any { it.album == name }
        albumChoice = AlbumChoice.New(if (nameExists) UUID.randomUUID().toString() else defaultAlbumId(name))
    }

    fun useDefaultAlbum() {
        albumChoice = AlbumChoice.Existing(defaultAlbumId(album))
    }
    fun updateTrack(v: String) { track = v.filter { it.isDigit() } }

    fun createWriteRequest(): PendingIntent? {
        val uri = currentUri ?: return null

        return if (hasTagChanges && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createWriteRequest(
                context.contentResolver,
                listOf(uri)
            )
        } else null
    }

    fun safeSet(tag: Tag, key: FieldKey, value: String) {
        try {
            tag.setField(key, value)
        } catch (_: Exception) {
            tag.deleteField(key)
            tag.setField(key, value)
        }
    }

    fun save(onDone: () -> Unit = {}) {
        val uri = currentUri ?: return
        if (!isModified || isSaving) return
        val song = currentSong
        val savedTitle = title
        val savedArtist = artist
        val savedAlbum = album
        val savedTrack = track
        val savedAlbumId = albumTargetId
        val saveTags = hasTagChanges
        val saveAssignment = savedAlbum != originalAlbum || savedAlbumId != originalAlbumId
        isSaving = true
        saveFailed = false

        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val path = if (saveTags) resolveSystemPath(uri) else null
                    try {
                        if (saveTags) {
                            writeTags(uri, path, savedTitle, savedArtist, savedAlbum, savedTrack)
                        }
                        if (saveAssignment && song != null) {
                            albumAssignments.save(song, savedAlbum, savedAlbumId)
                        }
                    } finally {
                        if (path != null) scanEditedFile(path)
                    }
                }

                originalTitle = savedTitle
                originalArtist = savedArtist
                originalAlbum = savedAlbum
                originalTrack = savedTrack
                originalAlbumId = savedAlbumId
                albumChoice = AlbumChoice.Existing(savedAlbumId)
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                saveFailed = true
            } finally {
                isSaving = false
            }
        }
    }

    private fun writeTags(uri: Uri, path: String?, title: String, artist: String, album: String, track: String) {
        if (path == null) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, title)
                put(MediaStore.Audio.Media.ARTIST, artist)
                put(MediaStore.Audio.Media.ALBUM, album)
                put(MediaStore.Audio.Media.TRACK, track.toIntOrNull() ?: 0)
            }
            if (context.contentResolver.update(uri, values, null, null) == 0) {
                throw IOException("Unable to update song metadata")
            }
            return
        }

        val cacheFile = File.createTempFile("edit_", ".${extensionForMime(mimeType)}", context.cacheDir)
        try {
            File(path).copyTo(cacheFile, overwrite = true)
            val audio = AudioFileIO.read(cacheFile)
            val tag = (audio as? MP3File)?.let { it.iD3v2Tag ?: ID3v24Tag().also { t -> it.iD3v2Tag = t } }
                ?: audio.tagOrCreateAndSetDefault
            safeSet(tag, FieldKey.TITLE, title)
            safeSet(tag, FieldKey.ARTIST, artist)
            safeSet(tag, FieldKey.ALBUM, album)
            tag.deleteField(FieldKey.TRACK)
            tag.deleteField(FieldKey.TRACK_TOTAL)
            tag.setField(FieldKey.TRACK, track.ifBlank { "0" })
            audio.commit()

            val output = context.contentResolver.openOutputStream(uri, "rwt")
                ?: throw IOException("Unable to open song for writing")
            output.use { out -> cacheFile.inputStream().use { it.copyTo(out) } }
        } finally {
            cacheFile.delete()
        }
    }

    private suspend fun scanEditedFile(path: String) {
        withTimeoutOrNull(5_000L.milliseconds) {
            suspendCancellableCoroutine { continuation ->
                MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, _ ->
                    continuation.resume(Unit)
                }
            }
        }
    }

    private fun resolveSystemPath(uri: Uri): String? {
        val projection = arrayOf(MediaStore.Audio.Media.DATA)

        context.contentResolver.query(uri, projection, null, null, null)
            ?.use { cursor ->
                return if (cursor.moveToFirst()) {
                    cursor.getString(0)
                } else null
            }

        return null
    }

    private fun formatStoragePath(path: String): String {
        return when {
            path.startsWith("/storage/emulated/0") ->
                "/Internal storage" + path.removePrefix("/storage/emulated/0")

            path.startsWith("/storage/") -> {
                val withoutPrefix = path.removePrefix("/storage/")
                val firstSlash = withoutPrefix.indexOf('/')

                if (firstSlash != -1) {
                    val relative = withoutPrefix.substring(firstSlash)
                    "/SD card$relative"
                } else {
                    "/SD card"
                }
            }

            else -> path
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalSeconds = (ms + 500) / 1000

        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s)
        else "%d:%02d".format(m, s)
    }

    private fun extensionForMime(mime: String): String = when (mime) {
        "audio/mpeg" -> "mp3"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/opus" -> "opus"
        "audio/ogg", "audio/vorbis" -> "ogg"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/x-wav", "audio/wav" -> "wav"
        else -> "mp3"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"

        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (kotlin.math.log10(bytes.toDouble()) / kotlin.math.log10(1000.0)).toInt()

        val value = bytes / 1000.0.pow(digitGroups.toDouble())

        return if (value >= 10 || value % 1 == 0.0) {
            "%d %s".format(value.toLong(), units[digitGroups])
        } else {
            "%.1f %s".format(value, units[digitGroups])
        }
    }
}
