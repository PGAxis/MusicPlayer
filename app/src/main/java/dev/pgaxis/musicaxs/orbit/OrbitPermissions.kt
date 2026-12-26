package dev.pgaxis.musicaxs.orbit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

internal fun orbitPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 37 -> arrayOf(
        Manifest.permission.NEARBY_WIFI_DEVICES,
        Manifest.permission.ACCESS_LOCAL_NETWORK
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
}

internal fun Context.hasOrbitPermissions(): Boolean = orbitPermissions().all {
    ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
}
