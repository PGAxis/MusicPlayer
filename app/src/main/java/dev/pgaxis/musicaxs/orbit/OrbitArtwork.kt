package dev.pgaxis.musicaxs.orbit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.services.AlbumArtPreloader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.roundToInt

internal object OrbitArtwork {
    private const val MAX_EDGE = 512
    private const val MAX_BYTES = 512 * 1024

    fun read(input: DataInputStream): ByteArray? {
        val size = input.readInt()
        if (size == 0) return null
        if (size !in 1..MAX_BYTES) throw IOException("Invalid Orbit artwork length: $size")
        return ByteArray(size).also { input.readFully(it) }
    }

    fun write(output: DataOutputStream, artwork: ByteArray?) {
        output.writeInt(artwork?.size ?: 0)
        if (artwork != null) output.write(artwork)
        output.flush()
    }

    fun decode(artwork: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(artwork, 0, artwork.size, options)
        if (options.outWidth !in 1..MAX_EDGE || options.outHeight !in 1..MAX_EDGE) return null
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(artwork, 0, artwork.size, options)
    }

    fun encode(context: Context, song: Song): ByteArray? {
        val cacheFile = AlbumArtPreloader.cacheFile(context, song)
        val bitmap = decodeCover { options -> BitmapFactory.decodeFile(cacheFile.path, options) }
            ?: run {
                if (AlbumArtPreloader.sentinelFile(context, song).exists()) return null
                val bytes = AlbumArtPreloader.extractArtwork(context, song) ?: return null
                decodeCover { options -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }
            }
            ?: return null

        val scale = MAX_EDGE.toFloat() / maxOf(bitmap.width, bitmap.height)
        val cover = if (scale < 1f) {
            bitmap.scale(
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            )
        } else {
            bitmap
        }

        return try {
            val output = ByteArrayOutputStream()
            if (!cover.compress(Bitmap.CompressFormat.JPEG, 88, output)) return null
            output.toByteArray().takeIf { it.size in 1..MAX_BYTES }
        } finally {
            if (cover !== bitmap) cover.recycle()
            bitmap.recycle()
        }
    }

    private fun decodeCover(decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val edge = maxOf(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        options.inSampleSize = Integer.highestOneBit((edge / MAX_EDGE).coerceAtLeast(1))
        return decode(options)
    }
}
