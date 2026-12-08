package dev.pgaxis.musicaxs.services

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.models.OrbitSong
import dev.pgaxis.musicaxs.orbit.DiscoveredHost
import dev.pgaxis.musicaxs.orbit.IncomingMessage
import dev.pgaxis.musicaxs.orbit.OrbitAudioAccess
import dev.pgaxis.musicaxs.orbit.OrbitAudioChannel
import dev.pgaxis.musicaxs.orbit.OrbitAudioProtocol
import dev.pgaxis.musicaxs.orbit.OrbitConnectionManager
import dev.pgaxis.musicaxs.orbit.OrbitConnectionState
import dev.pgaxis.musicaxs.orbit.OrbitJoinRequest
import dev.pgaxis.musicaxs.orbit.OrbitMessage
import dev.pgaxis.musicaxs.orbit.OrbitPeerIdentity
import dev.pgaxis.musicaxs.orbit.OrbitProtocol
import dev.pgaxis.musicaxs.orbit.OrbitQrCode
import dev.pgaxis.musicaxs.orbit.OrbitSession
import dev.pgaxis.musicaxs.orbit.OrbitSocketManager
import dev.pgaxis.musicaxs.orbit.locksQueueSetting
import dev.pgaxis.musicaxs.repositories.OrbitRepository
import dev.pgaxis.musicaxs.repositories.SongRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

class OrbitService private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "orbit_identity"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_SHARED_QUEUE = "shared_queue"
        private const val DEFAULT_SESSION_NAME = "Orbit Session"
        private const val LIBRARY_CHUNK_SIZE = 300

        @Volatile
        private var instance: OrbitService? = null

        fun getInstance(context: Context): OrbitService =
            instance ?: synchronized(this) {
                instance ?: OrbitService(context.applicationContext).also { instance = it }
            }

        private val pendingJoinRequests = MutableStateFlow<List<OrbitJoinRequest>>(emptyList())
        val joinRequests = pendingJoinRequests.asStateFlow()

        fun peekInstance(): OrbitService? = instance
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val orbitRepo = OrbitRepository.getInstance()
    private val songRepo = SongRepository.getInstance()

    private val connectionManager = OrbitConnectionManager(appContext)
    val connectionState: StateFlow<OrbitConnectionState> = connectionManager.state

    private val socketManager = OrbitSocketManager(scope)
    private val audioChannel = OrbitAudioChannel(
        context = appContext,
        scope = scope,
        localDeviceId = { deviceId },
        isApprovedToken = socketManager::isApprovedAudioToken,
        sendControl = { id, message -> socketManager.sendTo(id, message) }
    )

    val orbitPeers: StateFlow<List<OrbitPeerIdentity>> = socketManager.peers
    internal val guestJoinFailure = socketManager.guestJoinFailure

    fun respondToJoin(id: String, accept: Boolean) = socketManager.respondToJoin(id, accept)

    private val _currentSession = MutableStateFlow<OrbitSession?>(null)
    val currentSession: StateFlow<OrbitSession?> = _currentSession.asStateFlow()

    val discoveredHosts: StateFlow<List<DiscoveredHost>> = connectionManager.discoveredHosts

    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit { putString(KEY_DEVICE_ID, it) }
        }

    val rawDeviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, null) ?: ""

    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, null) ?: "Device-${deviceId.take(4)}"
        set(value) = prefs.edit {
            if (value.isBlank()) remove(KEY_DEVICE_NAME) else putString(KEY_DEVICE_NAME, value)
        }

    private val _hostSharedQueue = MutableStateFlow(prefs.getBoolean(KEY_SHARED_QUEUE, false))
    val hostSharedQueue = _hostSharedQueue.asStateFlow()

    fun setHostSharedQueue(enabled: Boolean) {
        if (_currentSession.value != null || connectionState.value.locksQueueSetting) return
        prefs.edit { putBoolean(KEY_SHARED_QUEUE, enabled) }
        _hostSharedQueue.value = enabled
    }

    @OptIn(UnstableApi::class)
    private fun updateSession(session: OrbitSession?) {
        _currentSession.value = session
        MusicService.onOrbitSessionChanged(session)
    }

    private var pendingSessionName: String = DEFAULT_SESSION_NAME
    private var pendingHostDeviceName: String = ""
    private var expectedHostId: String = ""
    private var sessionRequested = false

    private val pendingLibraries = mutableMapOf<String, MutableList<OrbitSong>>()
    private var knownPeerIds: Set<String> = emptySet()

    init {
        connectionManager.start()
        scope.launch {
            connectionManager.state.collect { state ->
                when (state) {
                    is OrbitConnectionState.Connected -> {
                        if (sessionRequested && _currentSession.value == null) {
                            updateSession(OrbitSession(
                                sessionName = pendingSessionName,
                                hostDeviceId = if (state.isGroupOwner) deviceId else "",
                                hostDeviceName = if (state.isGroupOwner) deviceName else pendingHostDeviceName,
                                localDeviceId = deviceId,
                                localDeviceName = deviceName,
                                isHost = state.isGroupOwner,
                                sharedQueue = state.isGroupOwner && hostSharedQueue.value
                            ))
                            if (state.isGroupOwner) {
                                socketManager.startAsHost(deviceId, deviceName, hostSharedQueue.value)
                                audioChannel.startServer()
                            } else {
                                socketManager.startAsGuest(state.groupOwnerAddress, expectedHostId, deviceId, deviceName)
                            }
                        }
                    }
                    is OrbitConnectionState.Idle, is OrbitConnectionState.Failed -> stopSessionTransport()
                    else -> Unit
                }
            }
        }

        scope.launch {
            socketManager.joinRequests.collect { pendingJoinRequests.value = it }
        }

        scope.launch {
            socketManager.guestJoinFailure.collect { failure ->
                val session = _currentSession.value
                if (failure != null && session != null && !session.isHost && session.hostDeviceId.isEmpty()) {
                    leaveSession()
                }
            }
        }

        scope.launch {
            socketManager.peers.collect { peers ->
                val session = _currentSession.value
                if (session == null) {
                    knownPeerIds = emptySet()
                    return@collect
                }
                if (session.isHost) onHostPeersChanged(peers) else onGuestPeersChanged(session, peers)
            }
        }

        scope.launch {
            socketManager.incoming.collect { handleIncoming(it) }
        }

        scope.launch {
            songRepo.songs.collect {
                if (_currentSession.value != null && knownPeerIds.isNotEmpty()) {
                    sendLibrary(toDeviceId = null, ownerId = deviceId, songs = ownLibrary())
                }
            }
        }
    }

    // ---- Library sync --------------------------------------------------------------------

    @OptIn(UnstableApi::class)
    private fun onHostPeersChanged(peers: List<OrbitPeerIdentity>) {
        orbitRepo.setMembers(peers.associate { it.deviceId to it.deviceName })

        val ids = peers.map { it.deviceId }.toSet()
        val added = ids - knownPeerIds
        knownPeerIds = ids

        for (newId in added) {
            if (_currentSession.value?.sharedQueue == true) MusicService.sendOrbitQueue(newId)
            sendLibrary(newId, deviceId, ownLibrary())
            for (otherId in peers.map { it.deviceId }) {
                if (otherId != newId && otherId in orbitRepo.loadedOwners.value) {
                    sendLibrary(newId, otherId, orbitRepo.songsForOwner(otherId))
                }
            }
        }
    }

    private fun onGuestPeersChanged(session: OrbitSession, peers: List<OrbitPeerIdentity>) {
        val host = peers.firstOrNull()
        if (host == null) {
            if (session.hostDeviceId.isNotEmpty()) leaveSession()
            return
        }
        updateSession(session.copy(
            hostDeviceId = host.deviceId,
            hostDeviceName = host.deviceName,
            sharedQueue = host.sharedQueue
        ))
        if (knownPeerIds.isEmpty()) {
            knownPeerIds = peers.map { it.deviceId }.toSet()
            sendLibrary(toDeviceId = null, ownerId = deviceId, songs = ownLibrary())
        }
    }

    @OptIn(UnstableApi::class)
    private fun handleIncoming(incoming: IncomingMessage) {
        if (incoming.from !in orbitPeers.value) return
        when (val message = incoming.message) {
            is OrbitMessage.QueueChunk, is OrbitMessage.QueuePlayback -> {
                val session = _currentSession.value ?: return
                val host = orbitPeers.value.firstOrNull() ?: return
                if (session.isHost || !host.sharedQueue || incoming.from != host) return
                if (!session.sharedQueue) onGuestPeersChanged(session, listOf(host))
                MusicService.receiveOrbitQueue(message, incoming.receivedAtElapsedMs)
            }

            is OrbitMessage.QueueClock -> {
                val session = _currentSession.value ?: return
                if (!session.sharedQueue) return
                if (session.isHost && message.hostTimeMs == null) {
                    sendQueueUpdate(
                        message.copy(
                            hostTimeMs = System.currentTimeMillis(),
                            hostReceivedElapsedMs = incoming.receivedAtElapsedMs
                        ),
                        incoming.from.deviceId
                    )
                } else if (!session.isHost && incoming.from.deviceId == session.hostDeviceId) {
                    MusicService.receiveOrbitQueue(message, incoming.receivedAtElapsedMs)
                }
            }

            is OrbitMessage.QueueEdit -> {
                val session = _currentSession.value ?: return
                if (!session.isHost || !session.sharedQueue) return
                MusicService.receiveOrbitEdit(message)
            }

            is OrbitMessage.Roster -> {
                if (_currentSession.value?.isHost == false) {
                    orbitRepo.setMembers(
                        message.peers
                            .filter { it.deviceId != deviceId }
                            .associate { it.deviceId to it.deviceName }
                    )
                }
            }

            is OrbitMessage.LibraryChunk -> {
                if (message.ownerDeviceId == deviceId) return

                val buffer = if (message.index == 0) {
                    mutableListOf<OrbitSong>().also { pendingLibraries[message.ownerDeviceId] = it }
                } else {
                    pendingLibraries[message.ownerDeviceId] ?: return
                }
                buffer += message.songs

                if (message.index == message.total - 1) {
                    pendingLibraries.remove(message.ownerDeviceId)
                    orbitRepo.replaceOwner(message.ownerDeviceId, buffer)
                }
            }

            is OrbitMessage.StreamRequest -> {
                val session = _currentSession.value ?: return
                if (session.isHost || incoming.from.deviceId != session.hostDeviceId) return
                val access = audioAccess() ?: return
                audioChannel.serveRequest(message.requestId, message.localSongId, message.position, access)
            }

            is OrbitMessage.ArtworkRequest -> {
                val session = _currentSession.value ?: return
                if (session.isHost || incoming.from.deviceId != session.hostDeviceId) return
                val access = audioAccess() ?: return
                audioChannel.serveArtworkRequest(message.requestId, message.localSongId, access)
            }

            else -> Unit
        }
    }

    private fun ownLibrary(): List<OrbitSong> {
        val id = deviceId
        return songRepo.songs.value.map { song ->
            OrbitSong(
                orbitId = "$id:${song.id}",
                ownerDeviceId = id,
                localSongId = song.id,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                hasAlbumArt = song.albumArtUri != null
            )
        }
    }

    private fun sendLibrary(toDeviceId: String?, ownerId: String, songs: List<OrbitSong>) {
        val chunks = songs.chunked(LIBRARY_CHUNK_SIZE).ifEmpty { listOf(emptyList()) }
        chunks.forEachIndexed { index, chunk ->
            val message = OrbitMessage.LibraryChunk(ownerId, index, chunks.size, chunk)
            if (toDeviceId == null) socketManager.broadcast(message)
            else socketManager.sendTo(toDeviceId, message)
        }
    }

    private fun resetSyncState() {
        pendingLibraries.clear()
        knownPeerIds = emptySet()
        orbitRepo.clear()
    }

    // ---- Session control -----------------------------------------------------------------

    private fun discoveryPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            Manifest.permission.NEARBY_WIFI_DEVICES
        else
            Manifest.permission.ACCESS_FINE_LOCATION

    private fun hasDiscoveryPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, discoveryPermission()) ==
                PackageManager.PERMISSION_GRANTED

    @OptIn(UnstableApi::class)
    fun startSession(sessionName: String = DEFAULT_SESSION_NAME) {
        if (!hasDiscoveryPermission()) {
            connectionManager.reportMissingPermission()
            return
        }
        pendingSessionName = sessionName
        expectedHostId = ""
        sessionRequested = true
        socketManager.clearGuestJoinFailure()
        MusicService.initializeService(appContext)
        connectionManager.startHosting(deviceId, deviceName, sessionName)
    }

    fun discoverSessions() {
        if (!hasDiscoveryPermission()) {
            connectionManager.reportMissingPermission()
            return
        }
        socketManager.clearGuestJoinFailure()
        connectionManager.startDiscovering()
    }

    @OptIn(UnstableApi::class)
    fun joinSession(host: DiscoveredHost, sessionName: String = DEFAULT_SESSION_NAME) {
        if (!hasDiscoveryPermission()) {
            connectionManager.reportMissingPermission()
            return
        }
        pendingSessionName = host.sessionName.ifEmpty { sessionName }
        pendingHostDeviceName = host.deviceName
        expectedHostId = host.orbitId
        sessionRequested = true
        socketManager.clearGuestJoinFailure()
        MusicService.initializeService(appContext)
        connectionManager.joinSession(host.orbitId)
    }

    fun buildJoinQrPayload(): String =
        OrbitQrCode.buildJoinPayload(deviceId, deviceName, pendingSessionName)

    @OptIn(UnstableApi::class)
    fun joinFromQr(payload: String) {
        val info = OrbitQrCode.parseJoinPayload(payload)
        if (info == null) {
            Log.w("Orbit", "Ignoring unrecognised QR payload: $payload")
            return
        }
        if (!hasDiscoveryPermission()) {
            Log.w("Orbit", "QR join blocked: discovery permission missing")
            connectionManager.reportMissingPermission()
            return
        }
        Log.d("Orbit", "QR join: ${info.deviceName} (${info.orbitId})")
        pendingSessionName = info.sessionName
        pendingHostDeviceName = info.deviceName
        expectedHostId = info.orbitId
        sessionRequested = true
        socketManager.clearGuestJoinFailure()
        MusicService.initializeService(appContext)
        connectionManager.joinSession(info.orbitId, rediscover = true)
    }

    internal fun sendToQueueHost(message: OrbitMessage) {
        val session = _currentSession.value ?: return
        if (!session.sharedQueue || session.isHost) return
        socketManager.sendTo(session.hostDeviceId, message)
    }

    internal fun sendQueueUpdate(message: OrbitMessage, to: String? = null) {
        val session = _currentSession.value ?: return
        if (!session.isHost || !session.sharedQueue) return
        if (to == null) socketManager.broadcast(message) else socketManager.sendTo(to, message)
    }

    internal fun audioAccess(): OrbitAudioAccess? {
        val session = _currentSession.value ?: return null
        val connection = connectionState.value as? OrbitConnectionState.Connected ?: return null
        return if (session.isHost) OrbitAudioAccess("127.0.0.1", "")
        else socketManager.guestAudioToken()?.let { OrbitAudioAccess(connection.groupOwnerAddress, it) }
    }

    // The Coil fetcher and the media session bitmap loader call this off the main thread.
    fun loadArtwork(uri: Uri): ByteArray? {
        if (uri.scheme != OrbitAudioProtocol.SCHEME) return null
        val ownerId = uri.authority ?: return null
        val songId = uri.lastPathSegment?.toLongOrNull() ?: return null
        val session = _currentSession.value ?: return null
        if (!session.isHost && orbitPeers.value.none {
                it.deviceId == session.hostDeviceId && it.protocolVersion >= OrbitProtocol.ARTWORK_VERSION
            }
        ) return null
        val access = audioAccess() ?: return null
        return audioChannel.requestArtwork(access, ownerId, songId)
    }

    fun leaveSession() {
        stopSessionTransport()
        connectionManager.leaveSession()
    }

    fun shutdown() = leaveSession()

    private fun stopSessionTransport() {
        sessionRequested = false
        updateSession(null)
        socketManager.stop()
        audioChannel.stop()
        resetSyncState()
    }
}
