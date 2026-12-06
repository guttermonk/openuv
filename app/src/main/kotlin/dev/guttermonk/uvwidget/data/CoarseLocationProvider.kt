package dev.guttermonk.uvwidget.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat

/**
 * Last-known coarse location, via the platform [LocationManager].
 *
 * Deliberately not `FusedLocationProviderClient`: that lives in `play-services-location`,
 * which would pull Google Play Services into an app that otherwise has no Google dependency
 * at all and would stop working on a de-Googled ROM. Since nothing here ever *requests* a
 * fix — only reads the cached one — fused buys nothing in exchange.
 *
 * Accuracy is a non-issue regardless: every one of these forecast models has grid cells
 * kilometres wide.
 */
class CoarseLocationProvider(private val context: Context) {

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    /** The freshest cached fix across providers, or `null` if there is none to read. */
    fun lastKnown(): Location? {
        if (!hasPermission()) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null

        return manager.allProviders
            .mapNotNull { provider ->
                // Revoked mid-flight, or a provider the caller may not query: either way a
                // missing fix is a normal outcome, not an error worth propagating.
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            .maxByOrNull { it.time }
    }
}
