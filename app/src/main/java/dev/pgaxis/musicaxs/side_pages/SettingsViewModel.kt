package dev.pgaxis.musicaxs.side_pages

import android.app.Application
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.viewModelScope
import dev.pgaxis.musicaxs.orbit.locksQueueSetting
import dev.pgaxis.musicaxs.repositories.AlbumAssignments
import dev.pgaxis.musicaxs.repositories.PodcastRepository
import dev.pgaxis.musicaxs.settings.AppPreferences
import dev.pgaxis.musicaxs.settings.FavouritesSave
import dev.pgaxis.musicaxs.settings.PlayCountTracker
import dev.pgaxis.musicaxs.settings.SettingsTransfer
import dev.pgaxis.musicaxs.settings.ShuffleSave
import dev.pgaxis.musicaxs.settings.TrackIndex
import dev.pgaxis.musicaxs.settings.TransferFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.services.MusicAxsContract
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.services.OrbitService
import dev.pgaxis.musicaxs.services.Theme
import dev.pgaxis.musicaxs.settings.SettingsSave

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = getApplication<Application>()
    val settings = SettingsSave.getInstance(context)

    val langOptions = mapOf("en" to "English", "cs" to "Čeština")

    fun onHideWhatsAppChanged(value: Boolean) {
        settings.hideWhatsAppAudio = value
    }

    fun onAllowYTCnvChanged(value: Boolean) {
        settings.allowYTCnv = value
    }

    fun onThemeChanged(key: Theme) {
        settings.theme = key
    }

    fun onLanguageChange(key: String) {
        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags(key)
        )
    }

    fun onSmartLimitChanged(raw: String) {
        val clean = sanitizeCount(raw)
        settings.smartLimitInput = clean
        clean.toIntOrNull()?.let { settings.smartLimit = it }
    }

    fun onSmartLimitCleared() {
        settings.smartLimitInput = "50"
        settings.smartLimit = 50
    }

    fun onMaxArtChanged(raw: String) {
        val clean = sanitizeCount(raw)
        settings.maxArtItemsInput = clean
        clean.toIntOrNull()?.let { settings.maxArtItems = it }
    }

    fun onMaxArtCleared() {
        settings.maxArtItemsInput = "10"
        settings.maxArtItems = 10
    }

    @OptIn(UnstableApi::class)
    fun onRealBarsChanged(value: Boolean) {
        MusicService.setRealBarsEnabled(value)
    }

    fun onPlayFullChanged(value: Boolean) {
        settings.playFull = value
    }

    private val orbitService = OrbitService.getInstance(context)

    val orbitHostSharedQueue = orbitService.hostSharedQueue
    val orbitConnectionState = orbitService.connectionState

    fun onOrbitSharedQueueChanged(enabled: Boolean) = orbitService.setHostSharedQueue(enabled)

    var orbitDeviceName by mutableStateOf(orbitService.rawDeviceName)
        private set

    fun onOrbitDeviceNameChanged(value: String) {
        orbitService.deviceName = value
        orbitDeviceName = orbitService.rawDeviceName
    }

    @Suppress("DEPRECATION")
    fun isYTCnvInstalled(context: Context): Boolean {
        return try {
            val info = context.packageManager.getPackageInfo("com.pg_axis.ytcnv", 0)
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                info.longVersionCode else info.versionCode.toLong()
            versionCode >= MusicAxsContract.MIN_YTCNV_VERSION
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    var transferring by mutableStateOf(false)
        private set

    private fun transfer(action: suspend () -> Int?) {
        if (transferring) return
        transferring = true
        viewModelScope.launch {
            try {
                val skipped = action() ?: return@launch
                val message = if (skipped == 0) context.getString(R.string.transfer_done)
                    else context.getString(R.string.transfer_skipped, skipped)
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SettingsTransfer", "Transfer failed", e)
                Toast.makeText(context, R.string.transfer_failed, Toast.LENGTH_LONG).show()
            } finally {
                transferring = false
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun export(uri: Uri, includeSettings: Boolean, favourites: Boolean, plays: Boolean) = transfer {
        val data = TransferFile(
            TrackIndex(),
            settings = if (includeSettings) settings.snapshot().also { saved ->
                MusicService.playerInstance?.takeIf {
                    it.currentMediaItem?.localConfiguration?.uri?.toString() == saved.lastSongUri
                }?.let { saved.lastPositionMs = it.currentPosition.coerceAtLeast(0) }
            } else null,
            shuffle = if (includeSettings) ShuffleSave.getInstance(context).let {
                ShuffleSave.ShuffleData(it.isShuffled, it.getOriginalQueue())
            } else null,
            preferences = if (includeSettings) AppPreferences(
                AppCompatDelegate.getApplicationLocales().toLanguageTags(),
                orbitService.rawDeviceName, orbitHostSharedQueue.value
            ) else null,
            favourites = if (favourites) FavouritesSave.getInstance(context).snapshot() else null,
            plays = if (plays) PlayCountTracker.getInstance(context).snapshot() else null
        )
        withContext(Dispatchers.IO) { SettingsTransfer.export(context, uri, data) }
    }

    @OptIn(UnstableApi::class)
    fun importSettings(uri: Uri, onScan: () -> Unit) = transfer {
        val [data, skipped] = withContext(Dispatchers.IO) { SettingsTransfer.read(context, uri) }
        if (data.settings != null && orbitConnectionState.value.locksQueueSetting) {
            Toast.makeText(context, R.string.transfer_orbit, Toast.LENGTH_LONG).show()
            return@transfer null
        }
        withContext(Dispatchers.IO) {
            data.albums?.let { AlbumAssignments.getInstance(context).restore(it) }
            data.plays?.let { PlayCountTracker.getInstance(context).restore(it) }
        }
        data.favourites?.let { FavouritesSave.getInstance(context).restore(it) }
        data.settings?.let { saved ->
            MusicService.playerInstance?.pause()
            MusicService.flushPendingMove()
            saved.realBars = saved.realBars && context.checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            settings.restore(saved)
            ShuffleSave.getInstance(context).restore(requireNotNull(data.shuffle))
            PodcastRepository.getInstance().update(saved.podcastFeeds)
            val preferences = requireNotNull(data.preferences)
            onOrbitDeviceNameChanged(preferences.orbitName)
            onOrbitSharedQueueChanged(preferences.sharedQueue)
            onScan()
            onLanguageChange(preferences.language)
        }
        if (data.settings != null || data.favourites != null) MusicService.refreshAfterImport(data.settings != null)
        skipped
    }

    private fun sanitizeCount(raw: String, max: Int = Int.MAX_VALUE): String {
        if (raw.startsWith("-")) return "0"
        val digits = raw.filter { it in '0'..'9' }
        if (digits.isEmpty()) return if (raw.isEmpty()) "" else "0"
        val value = digits.toLongOrNull() ?: Long.MAX_VALUE
        return value.coerceAtMost(max.toLong()).toString()
    }
}