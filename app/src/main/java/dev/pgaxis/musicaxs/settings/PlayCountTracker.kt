package dev.pgaxis.musicaxs.settings

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.Keep
import com.google.gson.JsonParser
import dev.pgaxis.axs.AxsBoundObject
import dev.pgaxis.axs.AxsFile
import dev.pgaxis.musicaxs.funcs.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

class PlayCountTracker private constructor(context: Context) {

    companion object {
        private const val TAG = "PlayTracker"

        @Volatile
        private var instance: PlayCountTracker? = null

        fun getInstance(context: Context): PlayCountTracker =
            instance ?: synchronized(this) {
                instance ?: PlayCountTracker(context.applicationContext).also { instance = it }
            }
    }

    data class PlayEntry(
        val count: Int = 0,
        val lastPlayedMs: Long = 0L
    )

    @Keep
    data class PlayData(
        var records: List<PlayRecord> = emptyList()
    )

    @Keep
    data class PlayRecord(
        val uri: String = "",
        val count: Int = 0,
        val lastPlayedMs: Long = 0L
    )

    private val axsPath = context.filesDir.resolve("play_counts.axs").path
    private val legacyFile = context.filesDir.resolve("play_counts.json")

    private val axsFile = AxsFile(axsPath)
    private lateinit var boundData: AxsBoundObject<PlayData>

    private val _entriesFlow = MutableStateFlow<Map<String, PlayEntry>>(emptyMap())
    val entriesFlow: StateFlow<Map<String, PlayEntry>> = _entriesFlow

    private var isInitializing = true

    private var entries: Map<String, PlayEntry> = emptyMap()
        set(value) {
            field = value
            _entriesFlow.value = value
            if (!isInitializing) {
                val records = value.map { [uri, e] -> PlayRecord(uri, e.count, e.lastPlayedMs) }
                boundData.setValue(PlayData::records, records)
            }
        }

    init {
        load()
        isInitializing = false
        migrateLegacy()
    }

    @Synchronized
    fun recordPlay(uri: Uri) {
        val key = uri.toString()
        val existing = entries[key] ?: PlayEntry()

        entries = entries + (key to existing.copy(
            count = existing.count + 1,
            lastPlayedMs = System.currentTimeMillis()
        ))
    }

    @Synchronized
    fun getCount(uri: Uri): Int = entries[uri.toString()]?.count ?: 0

    // Returns URIs sorted by play count descending
    @Synchronized
    fun topPlayed(limit: Int = 50): List<String> =
        entries.entries
            .sortedByDescending { it.value.count }
            .take(limit)
            .map { it.key }

    // Returns URIs sorted by last played descending
    @Synchronized
    fun recentlyPlayed(limit: Int = 50): List<String> =
        entries.entries
            .sortedByDescending { it.value.lastPlayedMs }
            .take(limit)
            .map { it.key }

    @Synchronized
    internal fun snapshot() = boundData.get().copy()

    @Synchronized
    internal fun restore(data: PlayData) {
        entries = data.records.associate { it.uri to PlayEntry(it.count, it.lastPlayedMs) }
        boundData.flush()
    }

    private fun load() {
        try {
            open()
        } catch (e: Exception) {
            Log.e(TAG, "Cannot read $axsPath, deleting it", e)
            axsFile.close()
            File(axsPath).delete()
            open()
        }
    }

    private fun open() {
        axsFile.open()
        boundData = axsFile.bind(PlayData())
        entries = boundData.get().records.associate {
            it.uri to PlayEntry(it.count, it.lastPlayedMs)
        }
    }

    private fun migrateLegacy() {
        File("${legacyFile.path}.bak").delete()

        if (!legacyFile.exists()) return

        if (entries.isNotEmpty()) {
            legacyFile.delete()
            return
        }

        try {
            val root = JsonParser.parseString(legacyFile.readText()).asJsonObject

            val imported = mutableMapOf<String, PlayEntry>()
            root.entrySet().forEach { [uri, value] ->
                val obj = value.asJsonObject
                val count = (obj.first("count", "a")?.asLong ?: 0L).toInt()
                val lastPlayed = obj.first("lastPlayedMs", "b")?.asLong ?: 0L
                if (count == 0 && lastPlayed == 0L) return@forEach

                imported[uri] = PlayEntry(count, lastPlayed)
            }
            entries = imported

            legacyFile.delete()
        } catch (e: Exception) {
            Log.e(TAG, "Legacy play count migration failed", e)
        }
    }
}