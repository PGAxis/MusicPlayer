package dev.pgaxis.musicaxs.settings

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonParser
import dev.pgaxis.axs.AxsBoundObject
import dev.pgaxis.axs.AxsFile
import dev.pgaxis.musicaxs.funcs.first
import java.io.File
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty

class ShuffleSave private constructor(context: Context) {

    companion object {
        private const val TAG = "ShuffleSave"

        @Volatile
        private var instance: ShuffleSave? = null

        fun getInstance(context: Context): ShuffleSave =
            instance ?: synchronized(this) {
                instance ?: ShuffleSave(context.applicationContext).also { instance = it }
            }
    }

    @Keep
    data class ShuffleData(
        var isShuffled: Boolean = false,
        var originalQueue: List<String> = emptyList()
    )

    private val axsPath = context.filesDir.resolve("shuffle.axs").path
    private val legacyFile = context.filesDir.resolve("shuffle.json")

    private val axsFile = AxsFile(axsPath)
    private lateinit var boundData: AxsBoundObject<ShuffleData>

    private var isInitializing = true

    // --- Setting fun ---
    private fun <V : Any> setting(
        initial: V,
        prop: KMutableProperty1<ShuffleData, V>
    ): ReadWriteProperty<Any?, V> = object : ReadWriteProperty<Any?, V> {
        private var state by mutableStateOf(initial)

        override fun getValue(thisRef: Any?, property: KProperty<*>): V = state

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: V) {
            state = value
            if (!isInitializing) boundData.setValue(prop, value)
        }
    }

    var isShuffled by setting(false, ShuffleData::isShuffled)
        private set

    private var savedQueue by setting(emptyList(), ShuffleData::originalQueue)

    init {
        load()
        isInitializing = false
        migrateLegacy()
    }

    fun getOriginalQueue(): List<String> = savedQueue

    fun setOriginalQueue(uris: List<String>) {
        savedQueue = uris
    }

    fun updateShuffled(on: Boolean) {
        isShuffled = on
    }

    // Called when a song is added to queue while shuffle is on
    fun addToOriginal(uri: String) {
        savedQueue = savedQueue + uri
    }

    // Called when a song is removed from queue while shuffle is on
    fun removeFromOriginal(uri: String) {
        val index = savedQueue.indexOf(uri)
        if (index != -1) savedQueue = savedQueue.toMutableList().also { it.removeAt(index) }
    }

    internal fun restore(data: ShuffleData) {
        savedQueue = data.originalQueue
        isShuffled = data.isShuffled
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
        boundData = axsFile.bind(ShuffleData())
        val data = boundData.get()
        isShuffled = data.isShuffled
        savedQueue = data.originalQueue
    }

    private fun migrateLegacy() {
        if (!legacyFile.exists()) return

        if (isShuffled || savedQueue.isNotEmpty()) {
            legacyFile.delete()
            return
        }

        try {
            val root = JsonParser.parseString(legacyFile.readText()).asJsonObject

            val shuffled = root.first("isShuffled", "a")?.asBoolean ?: false
            val queue = root.first("originalQueue", "b")
                ?.asJsonArray
                ?.map { it.asString }
                ?: emptyList()

            savedQueue = queue
            isShuffled = shuffled

            legacyFile.delete()
        } catch (e: Exception) {
            Log.e(TAG, "Legacy shuffle migration failed", e)
        }
    }
}