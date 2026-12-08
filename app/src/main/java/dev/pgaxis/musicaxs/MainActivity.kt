package dev.pgaxis.musicaxs

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.orbit.PendingOrbitJoin
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.services.OrbitService
import dev.pgaxis.musicaxs.services.Theme
import dev.pgaxis.musicaxs.settings.SettingsSave
import dev.pgaxis.musicaxs.ui.theme.MusicAxsAetherScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsBordoScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsChalkScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsCyanScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsEmberScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsGrayscaleScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsPhosphorScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsSoleilScheme
import dev.pgaxis.musicaxs.ui.theme.MusicAxsVoidScheme
import dev.pgaxis.musicaxs.ui.theme.MusicaxsTheme

class MainActivity : AppCompatActivity() {
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        enableEdgeToEdge()

        setContent {
            val settings = remember { SettingsSave.getInstance(this) }
            val colorScheme = when (settings.theme) {
                Theme.CYAN -> MusicAxsCyanScheme
                Theme.GRAYSCALE -> MusicAxsGrayscaleScheme
                Theme.EMBER -> MusicAxsEmberScheme
                Theme.AETHER -> MusicAxsAetherScheme
                Theme.PHOSPHOR -> MusicAxsPhosphorScheme
                Theme.CHALK -> MusicAxsChalkScheme
                Theme.SUNSHINE -> MusicAxsSoleilScheme
                Theme.BORDO -> MusicAxsBordoScheme
                Theme.VOID -> MusicAxsVoidScheme
            }

            val isDarkTheme = !(colorScheme == MusicAxsChalkScheme || colorScheme == MusicAxsSoleilScheme)
            DisposableEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        Color.TRANSPARENT,
                        Color.TRANSPARENT
                    ) { isDarkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        Color.TRANSPARENT,
                        Color.TRANSPARENT
                    ) { isDarkTheme }
                )
                onDispose { }
            }

            MusicaxsTheme(colorScheme = colorScheme) {
                AppNavigation()
                val joinRequests by OrbitService.joinRequests.collectAsStateWithLifecycle()
                joinRequests.firstOrNull()?.let { request ->
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text(stringResource(R.string.orb_join_request_title)) },
                        text = { Text(stringResource(R.string.orb_join_request_message, request.deviceName)) },
                        confirmButton = {
                            TextButton(onClick = { OrbitService.peekInstance()?.respondToJoin(request.id, true) }) {
                                Text(stringResource(R.string.orb_accept_join))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { OrbitService.peekInstance()?.respondToJoin(request.id, false) }) {
                                Text(stringResource(R.string.orb_decline_join))
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "orbit" && data.host == "join") {
            PendingOrbitJoin.set(data.toString())
        }
    }

    @OptIn(UnstableApi::class)
    override fun onResume() {
        super.onResume()

        if (MusicService.playerInstance == null) {
            MusicService.initFromSettings(application)
            MusicService.initializeService(application)
        }
    }
}