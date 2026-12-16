package com.amadeus.kurisu.core.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Privacy-first turn-by-turn Google Maps navigation launcher.
 * Requires ZERO GPS / location permissions and zero network calls inside Amadeus,
 * operating identically in Online and Offline modes.
 */
@Singleton
class NavigationLauncher @Inject constructor(
    @ApplicationContext private val context: Context
) {
    internal var intentFactory: (action: String, uri: Uri) -> Intent = { action, uri ->
        Intent(action, uri)
    }

    internal var activityStarter: (Intent) -> Unit = { intent ->
        context.startActivity(intent)
    }

    data class NavigationResult(
        val success: Boolean,
        val message: String,
        val uriLaunched: String? = null
    )

    fun startNavigation(destination: String, rawMode: String = "d"): NavigationResult {
        val cleanDestination = destination.trim()
        if (cleanDestination.isEmpty()) {
            return NavigationResult(false, "Destinazione non specificata per il navigatore.")
        }

        val mode = normalizeMode(rawMode)
        val encoded = Uri.encode(cleanDestination)
        val navUriString = "google.navigation:q=$encoded&mode=$mode"

        // Attempt 1: Official Google Maps turn-by-turn Intent
        val mapsIntent = intentFactory(Intent.ACTION_VIEW, Uri.parse(navUriString)).apply {
            setPackage(GOOGLE_MAPS_PACKAGE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            activityStarter(mapsIntent)
            return NavigationResult(
                success = true,
                message = "Navigatore Google Maps avviato verso '$cleanDestination' (${modeLabelIt(mode)})",
                uriLaunched = navUriString
            )
        } catch (_: ActivityNotFoundException) {
            // Fall through to generic geo: handler
        } catch (_: SecurityException) {
            // Fall through
        }

        // Attempt 2: Generic geo:0,0?q=... fallback when Google Maps is absent
        val geoUriString = "geo:0,0?q=$encoded"
        val geoIntent = intentFactory(Intent.ACTION_VIEW, Uri.parse(geoUriString)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            activityStarter(geoIntent)
            return NavigationResult(
                success = true,
                message = "App Mappe avviata verso '$cleanDestination'",
                uriLaunched = geoUriString
            )
        } catch (_: ActivityNotFoundException) {
            // Fall through to browser Maps search
        } catch (_: SecurityException) {
            // Fall through
        }

        // Attempt 3: Web Maps fallback
        val webUriString = "https://www.google.com/maps/search/?api=1&query=$encoded"
        val webIntent = intentFactory(Intent.ACTION_VIEW, Uri.parse(webUriString)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            activityStarter(webIntent)
            NavigationResult(
                success = true,
                message = "Google Maps (web) aperto per '$cleanDestination'",
                uriLaunched = webUriString
            )
        } catch (_: ActivityNotFoundException) {
            NavigationResult(false, "Nessuna app Mappe o Browser disponibile per '$cleanDestination'")
        }
    }

    companion object {
        const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

        fun normalizeMode(raw: String): String {
            val lower = raw.trim().lowercase()
            return when {
                lower == "w" || lower.contains("pied") || lower.contains("walk") -> "w"
                lower == "b" || lower.contains("bic") || lower.contains("cycl") -> "b"
                else -> "d"
            }
        }

        private fun modeLabelIt(mode: String): String = when (mode) {
            "w" -> "a piedi"
            "b" -> "in bici"
            else -> "in auto"
        }
    }
}
