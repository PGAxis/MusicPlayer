package dev.pgaxis.musicaxs.templates

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.settings.FavouritesSave
import dev.pgaxis.musicaxs.settings.SettingsSave
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

sealed interface PlayType {
    data object Repeat : PlayType
    data object RepeatOnce : PlayType
    data object Continue : PlayType
}

@UnstableApi
class ExpandablePlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = SettingsSave.getInstance(application)
    private val favourites = FavouritesSave.getInstance(application)

    private val _uiState = MutableStateFlow<PlayType>(PlayType.Repeat)
    val uiState: StateFlow<PlayType> = _uiState.asStateFlow()
    val orbitGuest = MusicService.orbitGuestState

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _isScrubbing = MutableStateFlow(false)

    private var lastScrubPositionMs: Long = 0L

    init {
        _positionMs.value = settings.lastPositionMs
        _durationMs.value = settings.lastDurationMs

        Log.d("SongCVM", "pos: ${_positionMs.value}, dur: ${_durationMs.value}")

        _uiState.value = getPlayTypeByNum(settings.repeatMode)
        viewModelScope.launch {
            MusicService.repeatModeState.collect { _uiState.value = getPlayTypeByNum(it) }
        }

        viewModelScope.launch {
            MusicService.isPlayingState.collectLatest { isPlaying ->
                Log.d("SongCVM", "playing: $isPlaying")
                if (!isPlaying) {
                    while (true) {
                        performCheck()
                        delay(500.milliseconds)
                    }
                } else {
                    while (true) {
                        performCheck()
                        delay(200.milliseconds)
                    }
                }
            }
        }

        viewModelScope.launch {
            MusicService.orbitGuestPausedPositionState.collect { performCheck() }
        }

        viewModelScope.launch {
            MusicService.queueState.collectLatest { queue ->
                if (queue.isEmpty()) {
                    _positionMs.value = 0L
                }
            }
        }
    }

    fun onScrub(positionMs: Long) {
        if (orbitGuest.value) return
        lastScrubPositionMs = positionMs
        _isScrubbing.value = true
        _positionMs.value = positionMs
    }

    fun onScrubStop() {
        _isScrubbing.value = false
        if (orbitGuest.value) return
        val player = MusicService.playerInstance
        if (player != null && player.duration > 0L) {
            MusicService.seekTo(lastScrubPositionMs)
        } else {
            settings.lastPositionMs = lastScrubPositionMs
            _positionMs.value = lastScrubPositionMs
        }
    }

    fun onLike() {
        MusicService.like(favourites)

    }

    fun setTime() {
        val player = MusicService.playerInstance ?: return
        _durationMs.value = player.duration.coerceAtLeast(0L)
        _positionMs.value = player.currentPosition
    }

    fun seekBack10() = MusicService.seekBy(-10_000L)
    fun seekForward10() = MusicService.seekBy(10_000L)

    fun changePlayType() {
        if (MusicService.cycleSharedRepeatMode()) return
        val next = getNextPlayType()
        Log.d("Repeat type", "$next")
        _uiState.value = next

        MusicService.setRepeatMode(when (next) {
            PlayType.Repeat -> Player.REPEAT_MODE_ALL
            PlayType.RepeatOnce -> Player.REPEAT_MODE_ONE
            PlayType.Continue -> Player.REPEAT_MODE_OFF
        })
    }

    private fun getNextPlayType() = when (_uiState.value) {
        PlayType.Repeat -> PlayType.RepeatOnce
        PlayType.RepeatOnce -> PlayType.Continue
        PlayType.Continue -> PlayType.Repeat
    }

    private fun getPlayTypeByNum(mode: Int) = when (mode) {
        0 -> PlayType.Continue
        1 -> PlayType.RepeatOnce
        2 -> PlayType.Repeat
        else -> PlayType.Continue
    }

    private fun performCheck() {
        if (_isScrubbing.value) return

        val player = MusicService.playerInstance
        val duration = player?.duration?.coerceAtLeast(0L) ?: 0L
        val hostPosition = MusicService.orbitGuestPausedPositionState.value
        _positionMs.value = hostPosition ?: if (player != null && duration > 0) player.currentPosition else 0L
        _durationMs.value = duration
    }
}
