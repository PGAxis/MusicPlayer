package dev.pgaxis.musicaxs.orbit

import android.content.Context
import android.util.Log
import dev.pgaxis.musicaxs.repositories.SongRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

internal data class OrbitAudioAccess(val hostAddress: String, val token: String)

object OrbitAudioProtocol {
    const val SCHEME = "orbitsong"
    const val PORT = 8989
    const val MAGIC = 0x4F524254
    const val TYPE_GET = 1
    const val TYPE_SERVE = 2
    const val TYPE_GET_ARTWORK = 3

    fun writeGet(out: DataOutputStream, token: String, ownerDeviceId: String, localSongId: Long, position: Long) {
        out.writeInt(MAGIC)
        out.writeByte(TYPE_GET)
        out.writeUTF(token)
        out.writeUTF(ownerDeviceId)
        out.writeLong(localSongId)
        out.writeLong(position)
        out.flush()
    }
}

internal class OrbitAudioChannel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val localDeviceId: () -> String,
    private val isApprovedToken: (String) -> Boolean,
    private val sendControl: (deviceId: String, message: OrbitMessage) -> Boolean
) {
    private companion object {
        const val TAG = "OrbitAudio"
        const val CONNECT_TIMEOUT_MS = 3000
        const val IO_TIMEOUT_MS = 15_000
        const val SERVE_WAIT_MS = 5000L
        const val BUFFER = 32 * 1024
    }

    private val songRepo = SongRepository.getInstance()
    private val artworkDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val pendingServes = ConcurrentHashMap<String, Channel<Socket>>()
    private val openSockets: MutableSet<Socket> = Collections.newSetFromMap(ConcurrentHashMap())

    private var serverJob: Job? = null
    @Volatile private var serverSocket: ServerSocket? = null

    // ---- Host side -----------------------------------------------------------------------

    fun startServer() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            val server = ServerSocket()
            try {
                server.reuseAddress = true
                server.bind(InetSocketAddress(OrbitAudioProtocol.PORT))
            } catch (e: IOException) {
                Log.e(TAG, "Failed to open audio port: ${e.message}")
                try { server.close() } catch (_: IOException) { }
                return@launch
            }
            serverSocket = server
            Log.d(TAG, "Audio server listening on ${OrbitAudioProtocol.PORT}")

            while (isActive) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                launch { handleConnection(socket) }
            }
        }
    }

    private suspend fun handleConnection(socket: Socket) {
        openSockets.add(socket)
        var handedOver = false
        try {
            socket.soTimeout = IO_TIMEOUT_MS
            withContext(Dispatchers.IO) {
                val input = DataInputStream(socket.getInputStream())
                if (input.readInt() != OrbitAudioProtocol.MAGIC) return@withContext
                val type = input.readUnsignedByte()
                val token = input.readUTF()
                if (!(socket.inetAddress.isLoopbackAddress && token.isEmpty()) && !isApprovedToken(token)) {
                    return@withContext
                }
                when (type) {
                    OrbitAudioProtocol.TYPE_GET -> handleGet(socket, input)
                    OrbitAudioProtocol.TYPE_SERVE -> handedOver = handleServe(socket, input)
                    OrbitAudioProtocol.TYPE_GET_ARTWORK -> handleGetArtwork(socket, input)
                }
            }
        } catch (e: IOException) {
            Log.d(TAG, "Audio connection ended: ${e.message}")
        } finally {
            if (!handedOver) close(socket)
        }
    }

    private suspend fun handleGet(requester: Socket, input: DataInputStream) =
        withContext(Dispatchers.IO) {
            val ownerId = input.readUTF()
            val songId = input.readLong()
            val position = input.readLong()
            val out = DataOutputStream(
                BufferedOutputStream(requester.getOutputStream(), BUFFER)
            )

            if (ownerId == localDeviceId()) {
                streamSong(songId, position, out)
                return@withContext
            }

            val requestId = UUID.randomUUID().toString()
            val ownerSocket = requestOwner(
                ownerId, requestId, OrbitMessage.StreamRequest(requestId, songId, position)
            )
            if (ownerSocket == null) {
                out.writeLong(-1L)
                out.flush()
                return@withContext
            }

            try {
                val src = ownerSocket.getInputStream()
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            } finally {
                close(ownerSocket)
            }
        }

    private suspend fun handleGetArtwork(requester: Socket, input: DataInputStream) =
        withContext(Dispatchers.IO) {
            val ownerId = input.readUTF()
            val songId = input.readLong()
            val artwork = if (ownerId == localDeviceId()) {
                localArtwork(songId)
            } else {
                val requestId = UUID.randomUUID().toString()
                val ownerSocket = requestOwner(ownerId, requestId, OrbitMessage.ArtworkRequest(requestId, songId))
                ownerSocket?.let {
                    try {
                        OrbitArtwork.read(DataInputStream(it.getInputStream()))
                    } catch (e: IOException) {
                        Log.d(TAG, "Artwork relay ended: ${e.message}")
                        null
                    } finally {
                        close(it)
                    }
                }
            }
            OrbitArtwork.write(DataOutputStream(requester.getOutputStream()), artwork)
        }

    private suspend fun requestOwner(ownerId: String, requestId: String, message: OrbitMessage): Socket? {
        val reply = Channel(capacity = 1, onUndeliveredElement = ::close)
        pendingServes[requestId] = reply
        var ownerSocket: Socket? = null
        try {
            if (sendControl(ownerId, message)) {
                withTimeoutOrNull(SERVE_WAIT_MS.milliseconds) { ownerSocket = reply.receive() }
            }
            return ownerSocket
        } catch (e: CancellationException) {
            ownerSocket?.let(::close)
            throw e
        } finally {
            pendingServes.remove(requestId)
            reply.cancel()
        }
    }

    private fun handleServe(socket: Socket, input: DataInputStream): Boolean {
        val requestId = input.readUTF()
        val reply = pendingServes.remove(requestId) ?: return false
        return reply.trySend(socket).isSuccess
    }

    // ---- Owner side ----------------------------------------------------------------------

    fun serveRequest(requestId: String, localSongId: Long, position: Long, access: OrbitAudioAccess) =
        serveRequest(requestId, access) { streamSong(localSongId, position, it) }

    fun serveArtworkRequest(requestId: String, localSongId: Long, access: OrbitAudioAccess) =
        serveRequest(requestId, access) { OrbitArtwork.write(it, localArtwork(localSongId)) }

    private fun serveRequest(
        requestId: String,
        access: OrbitAudioAccess,
        writePayload: suspend (DataOutputStream) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val socket = Socket()
            openSockets.add(socket)
            try {
                socket.connect(InetSocketAddress(access.hostAddress, OrbitAudioProtocol.PORT), CONNECT_TIMEOUT_MS)
                val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), BUFFER))
                out.writeInt(OrbitAudioProtocol.MAGIC)
                out.writeByte(OrbitAudioProtocol.TYPE_SERVE)
                out.writeUTF(access.token)
                out.writeUTF(requestId)
                out.flush()
                writePayload(out)
            } catch (e: IOException) {
                Log.d(TAG, "Serving $requestId ended: ${e.message}")
            } finally {
                close(socket)
            }
        }
    }

    // Called from a background thread by the image loaders.
    fun requestArtwork(access: OrbitAudioAccess, ownerId: String, songId: Long): ByteArray? {
        val socket = Socket()
        openSockets.add(socket)
        return try {
            socket.connect(InetSocketAddress(access.hostAddress, OrbitAudioProtocol.PORT), CONNECT_TIMEOUT_MS)
            socket.soTimeout = IO_TIMEOUT_MS
            val out = DataOutputStream(socket.getOutputStream())
            out.writeInt(OrbitAudioProtocol.MAGIC)
            out.writeByte(OrbitAudioProtocol.TYPE_GET_ARTWORK)
            out.writeUTF(access.token)
            out.writeUTF(ownerId)
            out.writeLong(songId)
            out.flush()
            OrbitArtwork.read(DataInputStream(socket.getInputStream()))
        } catch (e: IOException) {
            Log.d(TAG, "Artwork request for $songId ended: ${e.message}")
            null
        } finally {
            close(socket)
        }
    }

    private suspend fun localArtwork(songId: Long): ByteArray? = withContext(artworkDispatcher) {
        val song = songRepo.resolveSong(songId) ?: return@withContext null
        runCatching { OrbitArtwork.encode(context, song) }
            .onFailure { Log.d(TAG, "Unable to read artwork for $songId", it) }
            .getOrNull()
    }

    // ---- Shared --------------------------------------------------------------------------

    private fun streamSong(localSongId: Long, position: Long, out: DataOutputStream) {
        val afd = songRepo.resolveSong(localSongId)?.let {
            try { context.contentResolver.openAssetFileDescriptor(it.uri, "r") } catch (_: Exception) { null }
        }
        if (afd == null) {
            out.writeLong(-1L)
            out.flush()
            return
        }
        afd.use {
            val total = afd.length.takeIf { it >= 0 } ?: afd.parcelFileDescriptor.statSize
            out.writeLong(total)
            afd.createInputStream().use { input ->
                input.channel.position(afd.startOffset + position.coerceIn(0L, total))
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            out.flush()
        }
    }

    private fun close(socket: Socket) {
        openSockets.remove(socket)
        try { socket.close() } catch (_: IOException) { }
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        try { serverSocket?.close() } catch (_: IOException) { }
        serverSocket = null
        pendingServes.values.forEach { it.cancel() }
        pendingServes.clear()
        openSockets.toList().forEach { close(it) }
    }
}
