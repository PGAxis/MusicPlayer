package dev.pgaxis.musicaxs.settings

import android.util.Log
import androidx.annotation.Keep
import com.google.gson.JsonParser
import dev.pgaxis.axs.AxsFile
import dev.pgaxis.musicaxs.models.Order
import java.io.File

@Keep
data class FavouriteData(var ids: List<Long> = emptyList(), var order: Order = Order.CUSTOM)

internal fun legacyFavourites(json: String): FavouriteData {
    val root = JsonParser.parseString(json).asJsonObject
    val values = root.getAsJsonObject("favourites") ?: root
    val ids = values.entrySet().sortedBy { it.value.asLong }.map { it.key.toLong() }
    val order = runCatching { Order.valueOf(root.get("order").asString) }.getOrDefault(Order.CUSTOM)
    return FavouriteData(ids, order)
}

internal class FavouriteStore(dir: File, name: String) {
    private val path = dir.resolve("$name.axs")
    private val legacy = dir.resolve("$name.json")
    private val file = AxsFile(path.path)

    init {
        if (!path.exists() && legacy.exists()) {
            val temp = dir.resolve("$name.migrating")
            try {
                val data = legacyFavourites(legacy.readText())
                temp.delete()
                val migration = AxsFile(temp.path)
                migration.open()
                try {
                    migration.bind(data)
                    check(migration.bind(FavouriteData()).get() == data)
                } finally {
                    migration.close()
                }
                check(temp.renameTo(path))
                legacy.delete()
            } catch (e: Exception) {
                Log.e("FavouriteStore", "Failed to migrate $name", e)
            }
        }
        try {
            file.open()
        } catch (e: Exception) {
            Log.e("FavouriteStore", "Cannot read $name, preserving the damaged file", e)
            check(path.renameTo(dir.resolve("$name.corrupt")))
            file.open()
        }
    }

    private val bound = file.bind(FavouriteData())
    val data get() = bound.get()

    fun save(ids: List<Long>, order: Order = Order.CUSTOM) {
        bound.setValue(FavouriteData::ids, ids)
        bound.setValue(FavouriteData::order, order)
    }

    fun flush() = bound.flush()
}
