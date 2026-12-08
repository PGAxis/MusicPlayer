package dev.pgaxis.musicaxs.orbit

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

data class OrbitPeerIdentity(
    val deviceId: String,
    val deviceName: String,
    val protocolVersion: Int = OrbitProtocol.VERSION,
    val sharedQueue: Boolean = false
)

internal data class IncomingMessage(
    val from: OrbitPeerIdentity,
    val message: OrbitMessage,
    val receivedAtElapsedMs: Long
)

private fun Socket.closeQuietly() {
    try { close() } catch (_: IOException) { }
}

internal class OrbitSocketManager(private val scope: CoroutineScope) {

    companion object {
        private const val PORT = 8988
        private const val CONNECT_RETRY_ATTEMPTS = 10
        private const val CONNECT_RETRY_DELAY_MS = 1000L
        private const val CONNECT_TIMEOUT_MS = 3000
        private const val HELLO_TIMEOUT_MS = 10_000
        private const val APPROVAL_TIMEOUT_MS = 30_000L
    }

    private class PeerConnection(val socket: Socket) {
        init {
            socket.tcpNoDelay = true
        }

        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())

        val outbox = Channel<OrbitMessage>(Channel.UNLIMITED)

        @Volatile
        var identity: OrbitPeerIdentity? = null
        var candidate: OrbitPeerIdentity? = null
        var requestId: String? = null
        var approvalTimeout: Job? = null
        var audioToken: String? = null

        fun close() = socket.closeQuietly()
    }

    private var serverSocket: ServerSocket? = null
    private var hostJob: Job? = null
    private var guestJob: Job? = null

    @Volatile
    private var pendingSocket: Socket? = null

    private val connections = mutableListOf<PeerConnection>()
    private val admission = OrbitAdmission()
    private val _joinRequests = MutableStateFlow<List<OrbitJoinRequest>>(emptyList())
    val joinRequests = _joinRequests.asStateFlow()
    private val _guestJoinFailure = MutableStateFlow<OrbitJoinFailure?>(null)
    val guestJoinFailure = _guestJoinFailure.asStateFlow()

    private val _peers = MutableStateFlow<List<OrbitPeerIdentity>>(emptyList())
    val peers: StateFlow<List<OrbitPeerIdentity>> = _peers.asStateFlow()

    private val _incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 256)
    val incoming: SharedFlow<IncomingMessage> = _incoming.asSharedFlow()

    private var localDeviceId = ""
    private var localDeviceName = ""

    @Volatile
    private var sharedQueue = false

    // ---- Sending -------------------------------------------------------------------------

    fun sendTo(deviceId: String, message: OrbitMessage): Boolean {
        val target = synchronized(connections) {
            connections.firstOrNull { it.identity?.deviceId == deviceId }
        } ?: return false
        return !(message is OrbitMessage.ArtworkRequest &&
                (target.identity?.protocolVersion ?: 0) < OrbitProtocol.ARTWORK_VERSION) && target.outbox.trySend(message).isSuccess
    }

    fun broadcast(message: OrbitMessage, exceptDeviceId: String? = null) {
        val targets = synchronized(connections) {
            connections.filter {
                val id = it.identity?.deviceId
                id != null && id != exceptDeviceId
            }
        }
        targets.forEach { it.outbox.trySend(message) }
    }

    fun clearGuestJoinFailure() {
        _guestJoinFailure.value = null
    }

    private fun reportGuestJoinFailure(result: OrbitMessage.JoinResult) {
        _guestJoinFailure.value = OrbitJoinFailure(
            result.status, SystemClock.elapsedRealtime() + result.retryAfterMs.coerceIn(0L, 5_000L)
        )
    }

    fun guestAudioToken(): String? = synchronized(connections) {
        connections.firstOrNull { it.identity != null }?.audioToken
    }

    fun isApprovedAudioToken(token: String): Boolean = synchronized(connections) {
        token.isNotEmpty() && connections.any { it.identity != null && it.audioToken == token }
    }

    fun respondToJoin(requestId: String, accept: Boolean) {
        synchronized(connections) {
            val connection = connections.firstOrNull { it.requestId == requestId } ?: return
            val candidate = connection.candidate ?: return
            if (accept) {
                val token = UUID.randomUUID().toString()
                connection.outbox.trySend(OrbitMessage.Hello(localDeviceId, localDeviceName, sharedQueue = sharedQueue))
                connection.outbox.trySend(OrbitMessage.JoinResult(OrbitJoinStatus.ACCEPTED, audioToken = token))
                connection.audioToken = token
                connection.identity = candidate
            } else {
                connection.outbox.trySend(admission.decline(candidate.deviceId, SystemClock.elapsedRealtime()))
            }
            clearJoinRequest(connection)
            if (accept) {
                publishPeers()
                broadcastRoster()
            }
        }
    }

    private fun clearJoinRequest(connection: PeerConnection) {
        val id = connection.requestId ?: return
        connection.requestId = null
        connection.approvalTimeout?.cancel()
        connection.approvalTimeout = null
        _joinRequests.value = _joinRequests.value.filterNot { it.id == id }
    }

    // ---- Hosting / joining ---------------------------------------------------------------

    fun startAsHost(deviceId: String, deviceName: String, sharedQueue: Boolean) {
        localDeviceId = deviceId
        localDeviceName = deviceName
        this.sharedQueue = sharedQueue

        hostJob?.cancel()
        hostJob = scope.launch(Dispatchers.IO) {
            val server = ServerSocket()
            try {
                server.reuseAddress = true
                server.bind(InetSocketAddress(PORT))
            } catch (e: IOException) {
                Log.e("Orbit", "Failed to open ServerSocket: ${e.message}")
                try { server.close() } catch (_: IOException) { }
                return@launch
            }

            if (!isActive) {
                try { server.close() } catch (_: IOException) { }
                return@launch
            }
            serverSocket = server
            Log.d("Orbit", "Listening for peers on port $PORT")

            while (isActive) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    Log.d("Orbit", "ServerSocket closed: ${e.message}")
                    break
                }
                Log.d("Orbit", "Accepted connection from ${socket.inetAddress}")
                launch(Dispatchers.IO) {
                    val connection = try {
                        PeerConnection(socket)
                    } catch (_: IOException) {
                        socket.closeQuietly()
                        return@launch
                    }
                    handleConnection(connection, asHost = true)
                }
            }
        }
    }

    fun startAsGuest(hostAddress: String, expectedHostId: String, deviceId: String, deviceName: String) {
        localDeviceId = deviceId
        localDeviceName = deviceName
        sharedQueue = false

        guestJob?.cancel()
        guestJob = scope.launch(Dispatchers.IO) {
            var connected: Socket? = null

            for (attempt in 1..CONNECT_RETRY_ATTEMPTS) {
                if (!isActive) return@launch
                val socket = Socket()
                pendingSocket = socket
                try {
                    socket.connect(InetSocketAddress(hostAddress, PORT), CONNECT_TIMEOUT_MS)
                    connected = socket
                    break
                } catch (e: IOException) {
                    socket.closeQuietly()
                    if (!isActive) return@launch
                    Log.d("Orbit", "Connect attempt $attempt to $hostAddress:$PORT failed: ${e.message}")
                } finally {
                    pendingSocket = null
                }
                delay(CONNECT_RETRY_DELAY_MS.milliseconds)
            }

            if (connected == null) {
                Log.e("Orbit", "Gave up connecting to host at $hostAddress:$PORT")
                reportGuestJoinFailure(OrbitMessage.JoinResult(OrbitJoinStatus.CONNECTION_LOST))
                return@launch
            }
            if (!isActive) {
                connected.closeQuietly()
                return@launch
            }

            val connection = try {
                PeerConnection(connected)
            } catch (_: IOException) {
                connected.closeQuietly()
                reportGuestJoinFailure(OrbitMessage.JoinResult(OrbitJoinStatus.CONNECTION_LOST))
                return@launch
            }
            handleConnection(connection, asHost = false, expectedHostId = expectedHostId)
        }
    }

    // ---- Connection handling -------------------------------------------------------------

    private suspend fun handleConnection(
        connection: PeerConnection, asHost: Boolean, expectedHostId: String = ""
    ) {
        coroutineScope {
            synchronized(connections) { connections.add(connection) }

            val writer = launch(Dispatchers.IO) {
                try {
                    for (message in connection.outbox) {
                        val outgoing = if (message is OrbitMessage.QueueClock) {
                            if (message.hostTimeMs == null) message.copy(probeMs = SystemClock.elapsedRealtime())
                            else message.copy(
                                hostTimeMs = System.currentTimeMillis(),
                                hostSentElapsedMs = SystemClock.elapsedRealtime()
                            )
                        } else message
                        OrbitFraming.write(connection.output, outgoing)
                        if (message is OrbitMessage.JoinResult && message.status != OrbitJoinStatus.ACCEPTED) {
                            connection.close()
                            break
                        }
                    }
                } catch (e: IOException) {
                    Log.d("Orbit", "Write failed: ${e.message}")
                    connection.close()
                }
            }

            try {
                connection.socket.soTimeout = if (asHost) HELLO_TIMEOUT_MS
                    else APPROVAL_TIMEOUT_MS.toInt() + HELLO_TIMEOUT_MS
                if (!asHost) {
                    connection.outbox.trySend(OrbitMessage.Hello(localDeviceId, localDeviceName))
                }

                while (isActive) {
                    val message = OrbitFraming.decode(connection.input) ?: break
                    handleMessage(connection, message, SystemClock.elapsedRealtime(), asHost, expectedHostId)
                }
            } catch (_: SocketTimeoutException) {
                if (!asHost && isActive) {
                    reportGuestJoinFailure(OrbitMessage.JoinResult(OrbitJoinStatus.EXPIRED))
                }
            } catch (e: IOException) {
                Log.d("Orbit", "Connection closed: ${e.message}")
            } finally {
                synchronized(connections) {
                    if (connections.remove(connection)) {
                        clearJoinRequest(connection)
                        if (!asHost && isActive && connection.identity == null && _guestJoinFailure.value == null) {
                            reportGuestJoinFailure(OrbitMessage.JoinResult(OrbitJoinStatus.CONNECTION_LOST))
                        }
                        publishPeers()
                        if (asHost && connection.identity != null) broadcastRoster()
                    }
                }
                connection.outbox.close()
                connection.close()
                writer.cancel()
            }
        }
    }

    private suspend fun handleMessage(
        connection: PeerConnection, message: OrbitMessage, receivedAtElapsedMs: Long,
        asHost: Boolean, expectedHostId: String
    ) {
        when (message) {
            is OrbitMessage.Hello -> receiveHello(connection, message, asHost, expectedHostId)
            is OrbitMessage.JoinResult -> {
                if (!asHost && connection.identity == null) {
                    synchronized(connections) {
                        if (connection !in connections) return
                        if (message.status != OrbitJoinStatus.ACCEPTED) {
                            reportGuestJoinFailure(message)
                            connection.close()
                            return
                        }
                        val host = connection.candidate ?: return
                        val token = message.audioToken?.takeIf { it.isNotEmpty() } ?: return
                        connection.socket.soTimeout = 0
                        connection.audioToken = token
                        connection.identity = host
                        publishPeers()
                    }
                }
            }

            is OrbitMessage.LibraryChunk -> {
                val from = connection.identity ?: return
                if (asHost) {
                    if (message.ownerDeviceId != from.deviceId) return
                    broadcast(message, exceptDeviceId = from.deviceId)
                }
                _incoming.emit(IncomingMessage(from, message, receivedAtElapsedMs))
            }

            is OrbitMessage.Roster -> {
                val from = connection.identity ?: return
                _incoming.emit(IncomingMessage(from, message, receivedAtElapsedMs))
            }

            is OrbitMessage.StreamRequest, is OrbitMessage.ArtworkRequest,
            is OrbitMessage.QueueChunk, is OrbitMessage.QueuePlayback,
            is OrbitMessage.QueueEdit, is OrbitMessage.QueueClock -> {
                val from = connection.identity ?: return
                _incoming.emit(IncomingMessage(from, message, receivedAtElapsedMs))
            }

            is OrbitMessage.Unknown -> Log.d("Orbit", "Ignoring unknown message type")
        }
    }

    private fun receiveHello(
        connection: PeerConnection, hello: OrbitMessage.Hello, asHost: Boolean, expectedHostId: String
    ) = synchronized(connections) {
        if (connection !in connections) return@synchronized
        if (connection.candidate != null || hello.deviceId == localDeviceId ||
            (!asHost && expectedHostId.isNotEmpty() && hello.deviceId != expectedHostId)
        ) {
            connection.close()
            return@synchronized
        }
        val peer = OrbitPeerIdentity(
            hello.deviceId, hello.deviceName.trim().take(80).ifBlank { "Device-${hello.deviceId.take(4)}" },
            hello.protocolVersion, hello.sharedQueue
        )
        connection.candidate = peer
        if (hello.protocolVersion < OrbitProtocol.JOIN_APPROVAL_VERSION) {
            val result = OrbitMessage.JoinResult(OrbitJoinStatus.UPDATE_REQUIRED)
            if (asHost) connection.outbox.trySend(result) else {
                reportGuestJoinFailure(result)
                connection.close()
            }
            return@synchronized
        }
        if (!asHost) return@synchronized

        val restriction = admission.check(peer.deviceId, SystemClock.elapsedRealtime())
        val duplicate = connections.any { other ->
            other !== connection && (other.identity?.deviceId == peer.deviceId ||
                (other.requestId != null && other.candidate?.deviceId == peer.deviceId))
        }
        if (restriction != null || duplicate) {
            connection.outbox.trySend(restriction ?: OrbitMessage.JoinResult(OrbitJoinStatus.PENDING))
            return@synchronized
        }
        connection.socket.soTimeout = 0
        val id = UUID.randomUUID().toString()
        connection.requestId = id
        _joinRequests.value += OrbitJoinRequest(id, peer.deviceName)
        connection.approvalTimeout = scope.launch {
            delay(APPROVAL_TIMEOUT_MS.milliseconds)
            synchronized(connections) {
                if (connection.requestId == id) {
                    connection.outbox.trySend(OrbitMessage.JoinResult(OrbitJoinStatus.EXPIRED))
                    clearJoinRequest(connection)
                }
            }
        }
    }

    private fun identifiedPeers(): List<OrbitPeerIdentity> =
        synchronized(connections) { connections.mapNotNull { it.identity } }

    private fun publishPeers() {
        _peers.value = identifiedPeers()
    }

    private fun broadcastRoster() {
        val members = listOf(OrbitPeerIdentity(localDeviceId, localDeviceName)) + identifiedPeers()
        broadcast(OrbitMessage.Roster(members))
    }

    fun stop() {
        hostJob?.cancel()
        hostJob = null
        guestJob?.cancel()
        guestJob = null

        pendingSocket?.closeQuietly()
        pendingSocket = null

        try { serverSocket?.close() } catch (_: IOException) { }
        serverSocket = null

        synchronized(connections) {
            connections.forEach {
                it.approvalTimeout?.cancel()
                it.close()
            }
            connections.clear()
            admission.reset()
            _joinRequests.value = emptyList()
            _peers.value = emptyList()
        }
    }
}
