package dev.pgaxis.musicaxs.services

import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.map.Mapper
import coil.request.Options
import dev.pgaxis.musicaxs.orbit.OrbitAudioProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer

// Use a distinct model with no Coil keyer so remote artwork is fetched on demand.
internal data class OrbitArtworkModel(val uri: Uri) {
    class SongUriMapper : Mapper<Uri, OrbitArtworkModel> {
        override fun map(data: Uri, options: Options): OrbitArtworkModel? =
            if (data.scheme == OrbitAudioProtocol.SCHEME) OrbitArtworkModel(data) else null
    }
}

internal class OrbitArtworkFetcher(private val model: OrbitArtworkModel, private val options: Options) : Fetcher {
    override suspend fun fetch(): SourceResult? {
        val artwork = withContext(dispatcher) { OrbitService.peekInstance()?.loadArtwork(model.uri) }
            ?: return null
        return SourceResult(
            source = ImageSource(Buffer().write(artwork), options.context),
            mimeType = "image/jpeg",
            dataSource = DataSource.NETWORK
        )
    }

    class Factory : Fetcher.Factory<OrbitArtworkModel> {
        override fun create(data: OrbitArtworkModel, options: Options, imageLoader: ImageLoader): Fetcher =
            OrbitArtworkFetcher(data, options)
    }

    private companion object {
        val dispatcher = Dispatchers.IO.limitedParallelism(4)
    }
}
