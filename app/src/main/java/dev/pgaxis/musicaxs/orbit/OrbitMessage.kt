package dev.pgaxis.musicaxs.orbit

import dev.pgaxis.musicaxs.models.OrbitSong
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.roundToLong

object OrbitProtocol {
    const val ARTWORK_VERSION = 2
    const val SHARED_QUEUE_VERSION = 3
    const val JOIN_APPROVAL_VERSION = 4
    const val VERSION = JOIN_APPROVAL_VERSION
}

internal sealed interface OrbitMessage {
    data class Hello(
        val deviceId: String,
        val deviceName: String,
        val protocolVersion: Int = OrbitProtocol.VERSION,
        val sharedQueue: Boolean = false
    ) : OrbitMessage

    data class JoinResult(
        val status: OrbitJoinStatus,
        val retryAfterMs: Long = 0,
        val audioToken: String? = null
    ) : OrbitMessage

    data class LibraryChunk(
        val ownerDeviceId: String,
        val index: Int,
        val total: Int,
        val songs: List<OrbitSong>
    ) : OrbitMessage

    data class Roster(val peers: List<OrbitPeerIdentity>) : OrbitMessage

    data class StreamRequest(val requestId: String, val localSongId: Long, val position: Long) : OrbitMessage

    data class ArtworkRequest(val requestId: String, val localSongId: Long) : OrbitMessage

    data class QueueChunk(
        val revision: Long, val index: Int, val total: Int, val entries: List<OrbitQueueEntry>
    ) : OrbitMessage

    data class QueuePlayback(
        val revision: Long, val currentId: String?, val positionMs: Long,
        val playing: Boolean, val advancing: Boolean, val repeatMode: Int, val shuffled: Boolean,
        val seekSerial: Long, val sampledAtMs: Long,
        val sampledAtElapsedMs: Long? = null, val speed: Float = 1f
    ) : OrbitMessage {
        fun positionAt(hostTimeMs: Long, timestampMs: Long = sampledAtMs): Long {
            val elapsed = if (playing && advancing) {
                (hostTimeMs - timestampMs).takeIf { it in 0..ORBIT_MAX_PLAYBACK_SAMPLE_AGE_MS } ?: 0L
            } else 0L
            return positionMs.coerceAtLeast(0) + (elapsed.toDouble() * speed).roundToLong()
        }
    }

    data class QueueClock(
        val probeMs: Long,
        val hostTimeMs: Long? = null,
        val hostReceivedElapsedMs: Long? = null,
        val hostSentElapsedMs: Long? = null
    ) : OrbitMessage

    data class QueueEdit(
        val action: OrbitQueueAction,
        val id: String? = null,
        val beforeId: String? = null,
        val afterId: String? = null,
        val value: Int = 0,
        val entries: List<OrbitQueueEntry> = emptyList()
    ) : OrbitMessage

    data object Unknown : OrbitMessage

    companion object {
        fun fromJson(json: JSONObject): OrbitMessage? = when (json.optString("type")) {
            "hello" -> {
                val id = json.optString("deviceId")
                if (id.isEmpty()) null
                else Hello(id, json.optString("deviceName"), json.optInt("proto", 1), json.optBoolean("sharedQueue"))
            }
            "join_result" -> parseQueueMessage {
                JoinResult(OrbitJoinStatus.valueOf(json.getString("status")),
                    json.optLong("retryAfterMs"), json.stringOrNull("audioToken"))
            }
            "library_chunk" -> parseLibraryChunk(json)
            "roster" -> parseRoster(json)
            "stream_request" -> parseStreamRequest(json)
            "artwork_request" -> try {
                ArtworkRequest(json.getString("requestId"), json.getLong("songId"))
            } catch (_: JSONException) {
                Unknown
            }
            "queue_chunk" -> parseQueueMessage {
                QueueChunk(json.getLong("revision"), json.getInt("index"), json.getInt("total"),
                    json.getJSONArray("entries").queueEntries())
            }
            "queue_playback" -> parseQueueMessage {
                QueuePlayback(json.getLong("revision"), json.stringOrNull("id"),
                    json.getLong("position"), json.getBoolean("playing"), json.getBoolean("advancing"),
                    json.getInt("repeat"), json.getBoolean("shuffled"), json.getLong("seekSerial"),
                    json.getLong("sampledAt"), json.longOrNull("sampledAtElapsed"),
                    json.optDouble("speed", 1.0).toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f)
            }
            "queue_clock" -> parseQueueMessage {
                QueueClock(json.getLong("probe"), json.longOrNull("hostTime"),
                    json.longOrNull("hostReceivedElapsed"), json.longOrNull("hostSentElapsed"))
            }
            "queue_edit" -> parseQueueMessage {
                QueueEdit(OrbitQueueAction.valueOf(json.getString("action")), json.stringOrNull("id"),
                    json.stringOrNull("before"), json.stringOrNull("after"), json.getInt("value"),
                    json.getJSONArray("entries").queueEntries())
            }
            else -> Unknown
        }

        private inline fun parseQueueMessage(parse: () -> OrbitMessage): OrbitMessage = try {
            parse()
        } catch (_: JSONException) {
            Unknown
        } catch (_: IllegalArgumentException) {
            Unknown
        }

        private fun parseLibraryChunk(json: JSONObject): OrbitMessage = try {
            val owner = json.getString("ownerDeviceId")
            val index = json.getInt("index")
            val total = json.getInt("total")
            if (owner.isEmpty() || total < 1 || index !in 0 until total) {
                Unknown
            } else {
                val array = json.getJSONArray("songs")
                LibraryChunk(
                    ownerDeviceId = owner,
                    index = index,
                    total = total,
                    songs = List(array.length()) { array.getJSONObject(it).toOrbitSong() }
                )
            }
        } catch (_: JSONException) {
            Unknown
        }

        private fun parseRoster(json: JSONObject): OrbitMessage = try {
            val array = json.getJSONArray("peers")
            val peers = (0 until array.length()).mapNotNull { i ->
                val p = array.getJSONObject(i)
                val id = p.optString("deviceId")
                if (id.isEmpty()) null
                else OrbitPeerIdentity(id, p.optString("deviceName"), p.optInt("proto", 1))
            }
            Roster(peers)
        } catch (_: JSONException) {
            Unknown
        }

        private fun parseStreamRequest(json: JSONObject): OrbitMessage = try {
            StreamRequest(json.getString("requestId"), json.getLong("songId"), json.getLong("position"))
        } catch (_: JSONException) {
            Unknown
        }
    }
}

internal fun OrbitMessage.toJson(): JSONObject = when (this) {
    is OrbitMessage.Hello -> JSONObject().apply {
        put("type", "hello")
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("proto", protocolVersion)
        put("sharedQueue", sharedQueue)
    }
    is OrbitMessage.JoinResult -> JSONObject().apply {
        put("type", "join_result")
        put("status", status.name)
        put("retryAfterMs", retryAfterMs)
        put("audioToken", audioToken)
    }
    is OrbitMessage.LibraryChunk -> JSONObject().apply {
        put("type", "library_chunk")
        put("ownerDeviceId", ownerDeviceId)
        put("index", index)
        put("total", total)
        put("songs", JSONArray().also { array -> songs.forEach { array.put(it.toWireJson()) } })
    }
    is OrbitMessage.Roster -> JSONObject().apply {
        put("type", "roster")
        put("peers", JSONArray().also { array ->
            peers.forEach { p ->
                array.put(JSONObject().apply {
                    put("deviceId", p.deviceId)
                    put("deviceName", p.deviceName)
                    put("proto", p.protocolVersion)
                })
            }
        })
    }
    is OrbitMessage.StreamRequest -> JSONObject().apply {
        put("type", "stream_request")
        put("requestId", requestId)
        put("songId", localSongId)
        put("position", position)
    }
    is OrbitMessage.ArtworkRequest -> JSONObject().apply {
        put("type", "artwork_request")
        put("requestId", requestId)
        put("songId", localSongId)
    }
    is OrbitMessage.QueueChunk -> JSONObject().apply {
        put("type", "queue_chunk")
        put("revision", revision)
        put("index", index)
        put("total", total)
        put("entries", entries.queueJson())
    }
    is OrbitMessage.QueuePlayback -> JSONObject().apply {
        put("type", "queue_playback")
        put("revision", revision)
        put("id", currentId)
        put("position", positionMs)
        put("playing", playing)
        put("advancing", advancing)
        put("repeat", repeatMode)
        put("shuffled", shuffled)
        put("seekSerial", seekSerial)
        put("sampledAt", sampledAtMs)
        put("sampledAtElapsed", sampledAtElapsedMs)
        put("speed", speed.toDouble())
    }
    is OrbitMessage.QueueClock -> JSONObject().apply {
        put("type", "queue_clock")
        put("probe", probeMs)
        put("hostTime", hostTimeMs)
        put("hostReceivedElapsed", hostReceivedElapsedMs)
        put("hostSentElapsed", hostSentElapsedMs)
    }
    is OrbitMessage.QueueEdit -> JSONObject().apply {
        put("type", "queue_edit")
        put("action", action.name)
        put("id", id)
        put("before", beforeId)
        put("after", afterId)
        put("value", value)
        put("entries", entries.queueJson())
    }
    // Receive-only; never meant to be sent.
    is OrbitMessage.Unknown -> JSONObject().apply { put("type", "unknown") }
}

private fun OrbitSong.toWireJson(): JSONObject = JSONObject().apply {
    put("orbitId", orbitId)
    put("ownerDeviceId", ownerDeviceId)
    put("localSongId", localSongId)
    put("title", title)
    put("artist", artist)
    put("album", album)
    put("durationMs", durationMs)
    put("hasAlbumArt", hasAlbumArt)
}

private fun JSONObject.toOrbitSong(): OrbitSong = OrbitSong(
    orbitId = getString("orbitId"),
    ownerDeviceId = getString("ownerDeviceId"),
    localSongId = getLong("localSongId"),
    title = getString("title"),
    artist = getString("artist"),
    album = getString("album"),
    durationMs = getLong("durationMs"),
    hasAlbumArt = getBoolean("hasAlbumArt")
)

private fun JSONObject.longOrNull(key: String) = if (isNull(key)) null else getLong(key)
