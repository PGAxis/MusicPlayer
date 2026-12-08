package dev.pgaxis.musicaxs.services

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.pgaxis.musicaxs.funcs.toMediaItem
import dev.pgaxis.musicaxs.models.OrbitSong
import dev.pgaxis.musicaxs.models.QueueItemSource
import dev.pgaxis.musicaxs.orbit.ORBIT_HARD_SEEK_THRESHOLD_MS
import dev.pgaxis.musicaxs.orbit.ORBIT_MAX_PLAYBACK_SAMPLE_AGE_MS
import dev.pgaxis.musicaxs.orbit.OrbitAudioProtocol
import dev.pgaxis.musicaxs.orbit.OrbitClockCalibration
import dev.pgaxis.musicaxs.orbit.OrbitMessage
import dev.pgaxis.musicaxs.orbit.OrbitQueueAction
import dev.pgaxis.musicaxs.orbit.OrbitQueueEntry
import dev.pgaxis.musicaxs.orbit.OrbitQueueMove
import dev.pgaxis.musicaxs.orbit.OrbitSession
import dev.pgaxis.musicaxs.orbit.orbitSpeedForDrift
import dev.pgaxis.musicaxs.orbit.shouldRestartSharedTrack
import dev.pgaxis.musicaxs.repositories.SongRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

@UnstableApi
internal class OrbitSharedQueue(
    private val context: Context,
    private val player: ExoPlayer,
    private val scope: CoroutineScope,
    private val onPausedPositionChanged: (Long?) -> Unit,
    private val onShuffleChanged: (Boolean) -> Unit
) {
    private data class PersonalQueue(
        val items: List<MediaItem>,
        val index: Int,
        val position: Long,
        val playing: Boolean,
        val repeatMode: Int,
        val playbackParameters: PlaybackParameters
    )

    private var session: OrbitSession? = null
    val isHost get() = session?.isHost == true
    val isGuest get() = session?.isHost == false

    private var personalQueue: PersonalQueue? = null
    private var heartbeat: Job? = null
    private var queueDirty = true
    private var revision = -1L
    private var entries = emptyList<OrbitQueueEntry>()
    private var receivingRevision = -1L
    private var receivingTotal = 0
    private var receivingIndex = 0
    private val receivingEntries = mutableListOf<OrbitQueueEntry>()
    private var seekSerial = 0L
    private var lastSeekSerial = -1L
    private var guestPlayback: OrbitMessage.QueuePlayback? = null
    private val clockCalibration = OrbitClockCalibration()
    private var clockStartedAtMs = 0L
    private var legacyClockOffsetMs: Long? = null
    private var unshuffledIds: List<String>? = null
    private val songRepo = SongRepository.getInstance()

    fun setSession(next: OrbitSession?) {
        val shared = next?.takeIf { it.sharedQueue }
        if (session?.isHost == shared?.isHost && session?.hostDeviceId == shared?.hostDeviceId) return

        val previous = session
        heartbeat?.cancel()
        session = shared
        revision = -1L
        queueDirty = true
        entries = emptyList()
        receivingRevision = -1L
        receivingEntries.clear()
        seekSerial = 0
        lastSeekSerial = -1
        guestPlayback = null
        onPausedPositionChanged(null)
        clockCalibration.clear()
        clockStartedAtMs = SystemClock.elapsedRealtime()
        legacyClockOffsetMs = null
        unshuffledIds = null

        if (previous?.isHost == false) {
            val saved = personalQueue
            personalQueue = null
            player.pause()
            player.pauseAtEndOfMediaItems = false
            if (saved != null) {
                if (saved.items.isEmpty()) player.clearMediaItems()
                else player.setMediaItems(saved.items, saved.index, saved.position)
                player.repeatMode = saved.repeatMode
                player.playbackParameters = saved.playbackParameters
                if (saved.items.isNotEmpty()) {
                    player.prepare()
                    player.playWhenReady = saved.playing
                }
            }
        }

        when (shared?.isHost) {
            true -> {
                val items = player.items()
                if (items.isNotEmpty()) {
                    player.replaceMediaItems(0, items.size, items.map { it.withQueueId() })
                }
                heartbeat = scope.launch {
                    while (true) {
                        sendState()
                        delay(2000.milliseconds)
                    }
                }
            }
            false -> {
                personalQueue = PersonalQueue(
                    player.items(), player.currentMediaItemIndex, player.currentPosition,
                    player.playWhenReady, player.repeatMode, player.playbackParameters
                )
                player.pause()
                player.playbackParameters = PlaybackParameters.DEFAULT
                player.pauseAtEndOfMediaItems = true
                player.clearMediaItems()
                heartbeat = scope.launch {
                    while (true) {
                        repeat(5) {
                            OrbitService.peekInstance()?.sendToQueueHost(OrbitMessage.QueueClock(SystemClock.elapsedRealtime()))
                            delay(180.milliseconds)
                        }
                        delay(20_000.milliseconds)
                    }
                }
            }
            null -> Unit
        }
        onShuffleChanged(false)
    }

    fun timelineChanged() {
        if (isHost) queueDirty = true
    }

    fun playerChanged(events: Player.Events) {
        if (isGuest && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) updateGuestPlayback()
        if (!isHost) return
        if (events.containsAny(
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION
            )
        ) sendState()
    }

    fun positionDiscontinuity(positionMs: Long, reason: Int) {
        if (!isHost) return
        when (reason) {
            Player.DISCONTINUITY_REASON_SEEK,
            Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT,
            Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> {
                seekSerial++
                sendState(positionMs = positionMs)
            }
        }
    }

    fun sendState(to: String? = null, positionMs: Long? = null) {
        val active = session?.takeIf { it.isHost } ?: return
        val orbit = OrbitService.peekInstance() ?: return
        val before = SystemClock.elapsedRealtimeNanos()
        val sampledPosition = positionMs ?: player.currentPosition
        val after = SystemClock.elapsedRealtimeNanos()
        val sampledAtElapsedMs = (before + (after - before) / 2) / 1_000_000
        val sampledAt = System.currentTimeMillis()
        val speed = player.playbackParameters.speed
        val changed = if (queueDirty) {
            queueDirty = false
            val updated = player.items().map { it.toEntry(active.localDeviceId) }
            val changed = revision < 0 || updated != entries
            if (changed) {
                entries = updated
                revision++
            }
            changed
        } else false
        if (changed || to != null) {
            val chunks = entries.chunked(200).ifEmpty { listOf(emptyList()) }
            chunks.forEachIndexed { index, chunk ->
                orbit.sendQueueUpdate(OrbitMessage.QueueChunk(revision, index, chunks.size, chunk),
                    if (changed) null else to)
            }
        }

        orbit.sendQueueUpdate(
            OrbitMessage.QueuePlayback(
                revision, player.currentMediaItem?.mediaId, sampledPosition,
                player.playWhenReady && player.playbackState != Player.STATE_ENDED, player.isPlaying,
                player.repeatMode, unshuffledIds != null, seekSerial, sampledAt, sampledAtElapsedMs, speed
            ),
            if (changed) null else to
        )
    }

    fun add(items: List<MediaItem>, playIndex: Int? = null, startPositionMs: Long = 0L) {
        val active = session ?: return
        if (items.isEmpty()) return
        val identified = items.map { it.withQueueId() }
        val selection = playIndex?.let { identified[it.coerceIn(0, identified.lastIndex)].mediaId }
        if (active.isHost) {
            append(identified, selection, startPositionMs)
        } else {
            // Send entries in bounded frames. Select by ID after all additions have been sent.
            identified.map { it.toEntry(active.localDeviceId) }.chunked(200).forEach {
                submit(OrbitMessage.QueueEdit(OrbitQueueAction.ADD, entries = it))
            }
            selection?.let { submit(OrbitMessage.QueueEdit(OrbitQueueAction.SELECT, id = it)) }
        }
    }

    fun submit(edit: OrbitMessage.QueueEdit) {
        val active = session ?: return
        if (active.isHost) applyEdit(edit)
        else OrbitService.peekInstance()?.sendToQueueHost(edit)
    }

    fun applyEdit(edit: OrbitMessage.QueueEdit, fromGuest: Boolean = false) {
        val active = session?.takeIf { it.isHost } ?: return
        when (edit.action) {
            OrbitQueueAction.ADD -> {
                if (edit.entries.size > 200) return
                val ids = player.items().mapTo(mutableSetOf()) { it.mediaId }
                val items = edit.entries.filter {
                    it.id.startsWith(ENTRY_PREFIX) &&
                        (it.audioUrl.isWebUrl() || (it.songId != null && isKnownOwner(it.ownerId))) &&
                        ids.add(it.id)
                }.map { it.toMediaItem(active.localDeviceId) }
                append(items)
            }
            OrbitQueueAction.REMOVE -> indexOf(edit.id).takeIf { it >= 0 }?.let(player::removeMediaItem)
            OrbitQueueAction.MOVE -> {
                val id = edit.id ?: return
                val ids = player.items().map { it.mediaId }
                val from = ids.indexOf(id)
                val to = OrbitQueueMove(id, edit.beforeId, edit.afterId, edit.value == 1)
                    .destination(ids) ?: return
                if (from != to) player.moveMediaItem(from, to)
            }
            OrbitQueueAction.SELECT -> select(edit.id, allowRestart = !fromGuest)
            OrbitQueueAction.NEXT -> skip(1)
            OrbitQueueAction.PREVIOUS -> {
                val current = player.currentMediaItem
                if (current != null && shouldRestartSharedTrack(player.currentPosition)) {
                    player.seekTo(0)
                } else {
                    skip(-1)
                }
            }
            OrbitQueueAction.PLAYING -> {
                if (player.mediaItemCount == 0) return
                val playing = if (edit.value == -1) !player.playWhenReady else edit.value == 1
                if (playing && player.playbackState == Player.STATE_IDLE) player.prepare()
                player.playWhenReady = playing
            }
            OrbitQueueAction.REPEAT -> {
                if (edit.value in Player.REPEAT_MODE_OFF..Player.REPEAT_MODE_ALL) player.repeatMode = edit.value
            }
            OrbitQueueAction.CYCLE_REPEAT -> player.repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF
                else -> Player.REPEAT_MODE_ALL
            }
            OrbitQueueAction.SHUFFLE -> toggleShuffle()
        }
    }

    fun receive(message: OrbitMessage, receivedAtElapsedMs: Long) {
        val active = session?.takeIf { !it.isHost } ?: return
        when (message) {
            is OrbitMessage.QueueChunk -> {
                if (message.revision <= revision || message.total < 1 ||
                    message.index !in 0 until message.total || message.entries.size > 200
                ) return
                if (message.index == 0) {
                    receivingRevision = message.revision
                    receivingTotal = message.total
                    receivingIndex = 0
                    receivingEntries.clear()
                }
                if (message.revision != receivingRevision || message.total != receivingTotal ||
                    message.index != receivingIndex
                ) return
                receivingEntries.addAll(message.entries)
                receivingIndex++
                if (receivingIndex == receivingTotal) {
                    revision = receivingRevision
                    reconcile(receivingEntries.toList(), active.localDeviceId)
                    receivingEntries.clear()
                }
            }
            is OrbitMessage.QueuePlayback -> {
                if (message.revision != revision) return
                mirrorPlayback(message)
            }
            is OrbitMessage.QueueClock -> receiveClock(message, receivedAtElapsedMs)
            else -> Unit
        }
    }

    private fun reconcile(updated: List<OrbitQueueEntry>, localId: String) {
        val currentId = player.currentMediaItem?.mediaId
        if (currentId != null && updated.none { it.id == currentId }) {
            guestPlayback = null
            onPausedPositionChanged(null)
            player.pause()
            player.setPlaybackSpeed(1f)
        }
        if (entries.isEmpty()) {
            player.setMediaItems(updated.map { it.toMediaItem(localId) })
            entries = updated
            return
        }

        val oldById = entries.associateBy { it.id }
        val wanted = updated.mapTo(hashSetOf()) { it.id }
        val ids = updated.map { it.id }
        val live = player.items().mapTo(mutableListOf()) { it.mediaId }

        var end = live.size
        while (end > 0) {
            if (live[end - 1] in wanted) {
                end--
                continue
            }
            var start = end - 1
            while (start > 0 && live[start - 1] !in wanted) start--
            player.removeMediaItems(start, end)
            live.subList(start, end).clear()
            end = start
        }

        // A drag usually moves one entry. Use one player operation even for a long drag.
        if (live.size == ids.size) {
            val move = singleQueueMove(live, ids)
            if (move != null) {
                val [from, to] = move
                player.moveMediaItem(from, to)
                live.add(to, live.removeAt(from))
            }
        }

        var target = 0
        while (target < updated.size) {
            val entry = updated[target]
            if (entry.id !in oldById) {
                val start = target
                do { target++ } while (target < updated.size && updated[target].id !in oldById)
                val added = updated.subList(start, target)
                player.addMediaItems(start, added.map { it.toMediaItem(localId) })
                live.addAll(start, added.map { it.id })
                continue
            }
            if (live[target] != entry.id) {
                val from = live.indexOf(entry.id)
                player.moveMediaItem(from, target)
                live.add(target, live.removeAt(from))
            }
            if (oldById[entry.id] != entry) player.replaceMediaItem(target, entry.toMediaItem(localId))
            target++
        }
        entries = updated
    }

    private fun mirrorPlayback(state: OrbitMessage.QueuePlayback) {
        if (state.repeatMode in Player.REPEAT_MODE_OFF..Player.REPEAT_MODE_ALL) player.repeatMode = state.repeatMode
        onShuffleChanged(state.shuffled)
        val index = indexOf(state.currentId)
        if (index < 0 || !player.getMediaItemAt(index).canPlayInOrbit()) {
            guestPlayback = null
            onPausedPositionChanged(null)
            player.pause()
            player.setPlaybackSpeed(1f)
            return
        }

        // A paused seek can be shown as soon as the host reports it, even while the guest buffers.
        onPausedPositionChanged(state.positionMs.takeUnless { state.playing })
        val differentItem = player.currentMediaItem?.mediaId != state.currentId
        val hostSeek = state.seekSerial != lastSeekSerial
        lastSeekSerial = state.seekSerial
        val before = SystemClock.elapsedRealtimeNanos()
        val guestPosition = player.currentPosition
        val after = SystemClock.elapsedRealtimeNanos()
        val guestSampleTime = (before + (after - before) / 2) / 1_000_000
        val elapsedTimestamp = state.sampledAtElapsedMs
        val hostElapsed = clockCalibration.offsetMs?.let { guestSampleTime + it }
        val useMonotonicTime = elapsedTimestamp != null && hostElapsed != null
        val [hostNow, timestamp] = if (useMonotonicTime) {
            hostElapsed to elapsedTimestamp
        } else {
            val estimatedWallTime = legacyClockOffsetMs?.let { guestSampleTime + it }
            (estimatedWallTime ?: System.currentTimeMillis()) to state.sampledAtMs
        }
        val target = state.positionAt(hostNow, timestamp)
        val duration = player.duration.takeIf { !differentItem && it > 0 }
        val position = if (duration != null) target.coerceAtMost(duration) else target
        val error = position - guestPosition
        val advancing = state.playing && state.advancing
        val threshold = if (advancing) ORBIT_HARD_SEEK_THRESHOLD_MS else 0L
        val freshSample = !advancing || hostNow - timestamp in -25..ORBIT_MAX_PLAYBACK_SAMPLE_AGE_MS
        val shouldSeek = differentItem || hostSeek || (
            freshSample && player.playbackState != Player.STATE_BUFFERING && abs(error) > threshold
        )
        if (shouldSeek) {
            guestPlayback = null
            player.pause()
            player.seekTo(index, position)
        }
        val calibrated = useMonotonicTime || legacyClockOffsetMs != null
        val speed = if (!shouldSeek && advancing && freshSample && calibrated &&
            player.playbackState == Player.STATE_READY
        ) orbitSpeedForDrift(error, state.speed) else state.speed
        player.setPlaybackSpeed(speed)
        guestPlayback = state
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        updateGuestPlayback()
    }

    private fun updateGuestPlayback() {
        val state = guestPlayback
        val ready = player.playbackState == Player.STATE_READY
        if (!ready) player.setPlaybackSpeed(state?.speed ?: 1f)
        player.playWhenReady = state != null && state.playing && state.advancing &&
            player.currentMediaItem?.mediaId == state.currentId && ready
    }

    private fun receiveClock(message: OrbitMessage.QueueClock, receivedAtElapsedMs: Long) {
        val sent = message.probeMs
        val hostTime = message.hostTimeMs ?: return
        val roundTrip = receivedAtElapsedMs - sent
        if (sent < clockStartedAtMs || roundTrip !in 0..500) return

        val hostReceived = message.hostReceivedElapsedMs
        val hostSent = message.hostSentElapsedMs
        if (hostReceived != null && hostSent != null) {
            clockCalibration.record(sent, hostReceived, hostSent, receivedAtElapsedMs)
        }
        legacyClockOffsetMs = hostTime - (sent + roundTrip / 2)
    }

    private fun append(items: List<MediaItem>, selection: String? = null, startPositionMs: Long = 0L) {
        if (items.isEmpty()) return
        player.addMediaItems(items)
        if (selection != null) select(selection, startPositionMs)
    }

    private fun select(id: String?, position: Long = 0L, allowRestart: Boolean = true) {
        val index = indexOf(id)
        if (index < 0 || !player.getMediaItemAt(index).canPlayInOrbit()) return
        if (index != player.currentMediaItemIndex || allowRestart) player.seekTo(index, position)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    private fun skip(direction: Int) {
        val count = player.mediaItemCount
        if (count < 2) return
        val from = player.currentMediaItemIndex
        for (offset in 1 until count) {
            val index = (from + offset * direction + count) % count
            if (player.getMediaItemAt(index).canPlayInOrbit()) {
                player.seekTo(index, 0)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                return
            }
        }
    }

    private fun toggleShuffle() {
        val ids = player.items().map { it.mediaId }
        val previous = unshuffledIds
        val order = if (previous == null) ids.shuffled() else previous.filter { it in ids } + (ids - previous.toSet())
        unshuffledIds = if (previous == null) ids else null
        order.forEachIndexed { target, id ->
            val from = indexOf(id)
            if (from != target) player.moveMediaItem(from, target)
        }
        onShuffleChanged(unshuffledIds != null)
        sendState()
    }

    private fun isKnownOwner(id: String?): Boolean {
        val active = session ?: return false
        return id != null && (id == active.localDeviceId || id == active.hostDeviceId ||
            OrbitService.peekInstance()?.orbitPeers?.value?.any { it.deviceId == id } == true)
    }

    private fun indexOf(id: String?) = if (id == null) -1 else
        (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == id } ?: -1

    private fun MediaItem.withQueueId() = buildUpon().setMediaId(ENTRY_PREFIX + UUID.randomUUID()).build()

    private fun MediaItem.toEntry(localId: String): OrbitQueueEntry {
        val uri = localConfiguration?.uri
        val title = mediaMetadata.title?.toString().orEmpty()
        val artist = mediaMetadata.artist?.toString().orEmpty()
        if (uri?.scheme == OrbitAudioProtocol.SCHEME) {
            return OrbitQueueEntry(mediaId, title, artist, uri.authority, uri.lastPathSegment?.toLongOrNull(),
                hasArtwork = mediaMetadata.artworkUri != null)
        }
        val audio = uri?.toString()
        if (itemSource() == QueueItemSource.PODCAST || audio.isWebUrl()) {
            val shareableUrl = mediaMetadata.extras?.getString("podcastUrl") ?: when (uri?.scheme) {
                "file" -> uri.path?.let { PodcastDownloader.originalAudioUrl(context, it) }
                else -> audio
            }
            return OrbitQueueEntry(mediaId, title, artist, audioUrl = shareableUrl?.takeIf { it.isWebUrl() },
                artworkUrl = mediaMetadata.artworkUri?.toString()?.takeIf { it.isWebUrl() })
        }
        return OrbitQueueEntry(mediaId, title, artist, localId,
            uri?.lastPathSegment?.toLongOrNull(), hasArtwork = true)
    }

    private fun OrbitQueueEntry.toMediaItem(localId: String): MediaItem {
        if (ownerId != null && songId != null && ownerId != localId) {
            return OrbitSong(id, ownerId, songId, title, artist, "", 0L, hasArtwork).toMediaItem()
        }
        val localUri = songId?.takeIf { ownerId == localId }?.let {
            songRepo.resolveSong(it)?.uri
                ?: ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it)
        }
        val podcast = audioUrl?.takeIf { it.isWebUrl() }
        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(localUri ?: podcast?.toUri() ?: Uri.EMPTY)
            .setMediaMetadata(MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(localUri ?: artworkUrl?.takeIf { it.isWebUrl() }?.toUri())
                .setExtras(Bundle().apply {
                    if (podcast != null) putString("source", QueueItemSource.PODCAST.name)
                })
                .build())
            .build()
    }

    private fun singleQueueMove(from: List<String>, to: List<String>): Pair<Int, Int>? {
        val first = from.indices.firstOrNull { from[it] != to[it] } ?: return null
        val last = from.indices.last { from[it] != to[it] }
        return when {
            from[first] == to[last] && from.subList(first + 1, last + 1) == to.subList(first, last) ->
                first to last
            from[last] == to[first] && from.subList(first, last) == to.subList(first + 1, last + 1) ->
                last to first
            else -> null
        }
    }

    private fun ExoPlayer.items() = (0 until mediaItemCount).map { getMediaItemAt(it) }

    private companion object {
        const val ENTRY_PREFIX = "orbit-queue:"
    }
}

internal fun MediaItem.canPlayInOrbit(): Boolean = localConfiguration?.uri?.let { it != Uri.EMPTY } == true

private fun String?.isWebUrl(): Boolean = this?.toUri()?.scheme in listOf("https", "http")
