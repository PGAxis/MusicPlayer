package dev.pgaxis.musicaxs.settings

import dev.pgaxis.musicaxs.models.Order
import dev.pgaxis.musicaxs.models.PodcastFeed
import dev.pgaxis.musicaxs.repositories.AlbumAssignment
import dev.pgaxis.musicaxs.repositories.AlbumData
import dev.pgaxis.musicaxs.services.AlbumTag
import dev.pgaxis.musicaxs.services.M3uHandler
import dev.pgaxis.musicaxs.services.PortableTracks
import dev.pgaxis.musicaxs.services.TrackReference
import dev.pgaxis.musicaxs.settings.PlayCountTracker.PlayData
import dev.pgaxis.musicaxs.settings.PlayCountTracker.PlayRecord
import dev.pgaxis.musicaxs.settings.SettingsSave.QueueEntry
import dev.pgaxis.musicaxs.settings.SettingsSave.SettingsData
import dev.pgaxis.musicaxs.settings.ShuffleSave.ShuffleData
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TransferTest {
    @get:Rule val folder = TemporaryFolder()

    private fun uri(id: Int) = "content://media/external/audio/media/$id"
    private val first = TrackReference(1, "Music/A/01.mp3", "Artist - One", 120)
    private val second = TrackReference(2, "Music/B/01.mp3", "Artist - Two", 120)
    private val index = TrackIndex(listOf(first, second))
    private val backup = TransferFile(
        index,
        SettingsData(
            lastSongUri = uri(1), lastQueueIndex = 3, lastPositionMs = 321,
            lastQueue = listOf(1, 3, 2, 1).map { QueueEntry(uri(it), "Title", "Artist") },
            filteredSongs = listOf(2, 3), maxArtItemsInput = "7",
            podcastFeeds = listOf(PodcastFeed("https://example.org", "Show", "Description", null, 2))
        ),
        ShuffleData(true, listOf(1, 1, 2, 3).map(::uri)),
        AppPreferences("cs", "Telefon", true),
        FavouriteData(listOf(2, 1), Order.ALPHABETICAL),
        PlayData(listOf(PlayRecord(uri(1), 8, 99999999999L)))
    )

    @Test fun axsRoundTripForEverySelection() {
        for (mask in 1..7) {
            val settings = mask and 1 != 0
            val selected = backup.copy(
                settings = backup.settings.takeIf { settings },
                shuffle = backup.shuffle.takeIf { settings },
                preferences = backup.preferences.takeIf { settings },
                favourites = backup.favourites.takeIf { mask and 2 != 0 },
                plays = backup.plays.takeIf { mask and 4 != 0 }
            )
            val path = folder.root.resolve("backup-$mask.axs")
            selected.write(path)
            assertEquals(selected, TransferFile.read(path))
        }
    }

    @Test fun preservesOrderAcrossMultiDigitIndices() {
        val tracks = (1..100).map { first.copy(id = it.toLong(), path = "Hudba/Živě/$it.mp3") }
        val data = TransferFile(TrackIndex(tracks), favourites = FavouriteData(tracks.map { it.id }.reversed()))
        val path = folder.root.resolve("tracks.axs")
        data.write(path)
        assertEquals(data, TransferFile.read(path))
    }

    @Test fun absentSectionsStayAbsentAndEmptyFavouritesStayPresent() {
        val file = TransferFile(TrackIndex(), favourites = FavouriteData())
        val path = folder.root.resolve("empty.axs")
        file.write(path)
        assertEquals(file, TransferFile.read(path))
    }

    @Test fun rejectUnrelatedFiles() {
        val path = folder.newFile()
        path.writeText("some other data")
        assertTrue(runCatching { TransferFile.read(path) }.isFailure)
    }

    @Test fun remapAcrossDevices() {
        val (restored, skipped) = backup.resolve(PortableTracks(listOf(first.copy(id = 12), second.copy(id = 14))))
        assertEquals(1, skipped)
        assertEquals(listOf(14L, 12L), restored.favourites!!.ids)
        assertEquals(listOf(14L), restored.settings!!.filteredSongs)
        assertEquals(2, restored.settings.lastQueueIndex)
        assertEquals(321L, restored.settings.lastPositionMs)
        assertEquals(listOf(12, 14, 12).map(::uri), restored.settings.lastQueue.map { it.uri })
        assertEquals(ShuffleData(true, listOf(12, 12, 14).map(::uri)), restored.shuffle)
        assertEquals(PlayRecord(uri(12), 8, 99999999999L), restored.plays!!.records.single())
    }

    @Test fun movedFilesAndReusedIdsRestoreAllSectionsIncludingAlbumOnlyTracks() {
        val albumOnly = TrackReference(10, "Music/extra.mp3", "Other - Track", 180)
        val assignment = AlbumAssignment(10, 123, "Live", "edition-2")
        val data = backup.copy(albums = AlbumData(listOf(assignment)))
        assertTrue(10L in data.referencedIds())
        val path = folder.root.resolve("moved.axs")
        data.copy(index = TrackIndex(index.tracks + albumOnly)).write(path)
        val library = PortableTracks(
            listOf(
                first.copy(id = 2, path = "New/renamed.flac"),
                second.copy(id = 1, path = "Moved/01.mp3"),
                albumOnly.copy(id = 42, path = "Songs/extra.mp3")
            ),
            mapOf(42L to AlbumTag("Live", 999))
        )
        val (restored, skipped) = TransferFile.read(path).resolve(library)
        assertEquals(1, skipped)
        assertEquals(AlbumData(listOf(assignment.copy(songId = 42, dateAdded = 999))), restored.albums)
        assertEquals(listOf(1L), restored.settings!!.filteredSongs)
        assertEquals(uri(2), restored.settings.lastSongUri)
        assertEquals(listOf(2, 1, 2).map(::uri), restored.settings.lastQueue.map { it.uri })
        assertEquals(ShuffleData(true, listOf(2, 2, 1).map(::uri)), restored.shuffle)
        assertEquals(listOf(1L, 2L), restored.favourites!!.ids)
        assertEquals(uri(2), restored.plays!!.records.single().uri)
    }

    @Test fun changedAlbumTagAndOlderBackupsLeaveAssignmentsAlone() {
        val library = PortableTracks(index.tracks, mapOf(1L to AlbumTag("Edited", 555)))
        val data = backup.copy(albums = AlbumData(listOf(AlbumAssignment(1, 123, "Live", "edition-2"))))
        assertNull(data.resolve(library).first.albums)
        assertNull(backup.resolve(library).first.albums)
        assertEquals(AlbumData(), backup.copy(albums = AlbumData()).resolve(library).first.albums)
    }

    @Test fun sameFilenameAndDurationWithSwappedArtists() {
        val other = second.copy(label = "Different artist - One")
        val library = PortableTracks(listOf(first.copy(path = other.path), other.copy(path = first.path)))
        assertEquals(1L, library.match(first)?.id)
        assertEquals(2L, library.match(other)?.id)
    }

    @Test fun migrateBothJsonFormsAndPlaylistTimestamps() {
        val old = """{"31":4321111111111,"22":1231111111111}"""
        assertEquals(listOf(22L, 31L), legacyFavourites(old).ids)
        val json = folder.newFile("favourites.json")
        json.writeText("""{"favourites":$old,"order":"DATE_ADD"}""")
        val store = FavouriteStore(folder.root, "favourites")
        assertEquals(FavouriteData(listOf(22L, 31L), Order.DATE_ADD), store.data)
        assertFalse(json.exists())
        assertEquals(store.data, FavouriteStore(folder.root, "favourites").data)
    }

    @Test fun missingSongsDoNotReplaceLocalFavouritesOrPlayCounts() {
        val (restored, skipped) = backup.resolve(PortableTracks(emptyList()))
        assertEquals(3, skipped)
        assertNull(restored.plays)
        assertNull(restored.favourites)
        assertEquals(ShuffleData(), restored.shuffle)
        assertEquals("", restored.settings!!.lastSongUri)
    }

    @Test fun rejectUnrelatedAxsAndIncompleteSettings() {
        val path = folder.root.resolve("test.axs")
        val file = dev.pgaxis.axs.AxsFile(path.path)
        file.open()
        file.bind(SettingsData())
        file.close()
        assertTrue(runCatching { TransferFile.read(path) }.isFailure)
        file.open()
        file.set("MusicaxsBackup", 1)
        file.bind(TrackIndex())
        file.close()
        assertTrue(runCatching { TransferFile.read(path) }.isFailure)
    }

    @Test fun conflictingMetadataDoesNotSelectWrongFilename() {
        val library = PortableTracks(listOf(first, second.copy(path = "Music/renamed.mp3")))
        assertEquals(2L, library.match(second)?.id)
        assertNull(PortableTracks(listOf(first)).match(second))
    }

    @Test fun playlistMatching() {
        val tracks = PortableTracks(index.tracks)
        val input = "\uFEFF#EXTM3U\n/storage/emulated/0/Music/B/01.mp3\n01.mp3\n" +
            "#EXTINF:120,Artist - One\ncontent://media/external/audio/media/2\n" +
            "#EXTINF:120,Artist - Two\nMoved/renamed.mp3\n"
        assertEquals(listOf(second, null, first, second),
            M3uHandler.parse(input.byteInputStream()).map(tracks::match))
    }
}
