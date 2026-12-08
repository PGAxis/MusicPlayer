package dev.pgaxis.musicaxs.orbit

import org.json.JSONArray
import org.json.JSONObject

internal data class OrbitQueueEntry(
    val id: String,
    val title: String,
    val artist: String,
    val ownerId: String? = null,
    val songId: Long? = null,
    val audioUrl: String? = null,
    val artworkUrl: String? = null,
    val hasArtwork: Boolean = false
) {
    fun toJson() = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("owner", ownerId)
        put("song", songId)
        put("audio", audioUrl)
        put("artwork", artworkUrl)
        put("hasArtwork", hasArtwork)
    }

    companion object {
        fun fromJson(json: JSONObject) = OrbitQueueEntry(
            id = json.getString("id"),
            title = json.getString("title"),
            artist = json.getString("artist"),
            ownerId = json.stringOrNull("owner"),
            songId = if (json.has("song")) json.getLong("song") else null,
            audioUrl = json.stringOrNull("audio"),
            artworkUrl = json.stringOrNull("artwork"),
            hasArtwork = json.optBoolean("hasArtwork")
        )
    }
}

internal data class OrbitQueueMove(
    val id: String,
    val beforeId: String?,
    val afterId: String?,
    val preferAfter: Boolean
) {
    fun destination(ids: List<String>): Int? {
        if (id !in ids) return null
        val remaining = ids.filterNot { it == id }
        val before = beforeId?.let { remaining.indexOf(it).takeIf { index -> index >= 0 } }
        val after = afterId?.let { remaining.indexOf(it).takeIf { index -> index >= 0 }?.plus(1) }
        return if (preferAfter) {
            (if (beforeId == null) remaining.size else after ?: before)
        } else {
            (if (afterId == null) 0 else before ?: after)
        }
    }
}

internal fun shouldRestartSharedTrack(positionMs: Long): Boolean = positionMs > 5_000L

internal enum class OrbitQueueAction { ADD, REMOVE, MOVE, SELECT, NEXT, PREVIOUS, PLAYING, REPEAT, CYCLE_REPEAT, SHUFFLE }

internal fun JSONObject.stringOrNull(key: String) = if (isNull(key)) null else getString(key)
internal fun JSONArray.queueEntries() = List(length()) { OrbitQueueEntry.fromJson(getJSONObject(it)) }
internal fun List<OrbitQueueEntry>.queueJson() = JSONArray().also { array -> forEach { array.put(it.toJson()) } }
