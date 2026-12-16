package com.amadeus.kurisu.core.tools

import android.app.NotificationManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.amadeus.kurisu.core.llm.AiEngineMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles privacy-first YouTube / YouTube Music direct play, universal media keys,
 * volume, Do Not Disturb (with graceful policy settings prompt), and app launches.
 * Never requests or toggles Wi-Fi, Bluetooth, Mobile Data, or Airplane mode.
 */
@Singleton
class MediaAndDeviceController @Inject constructor(
    @ApplicationContext private val context: Context
) {
    internal var intentFactory: (action: String, uri: Uri?) -> Intent = { action, uri ->
        if (uri != null) Intent(action, uri) else Intent(action)
    }

    internal var activityStarter: (Intent) -> Unit = { intent ->
        context.startActivity(intent)
    }

    internal var mediaKeyDispatcher: (AudioManager, Int) -> Unit = { am, keyCode ->
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    internal var httpGetHtml: (String) -> String = { urlString ->
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = YOUTUBE_LOOKUP_TIMEOUT_MS
            readTimeout = YOUTUBE_LOOKUP_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
            )
        }
        try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                ""
            }
        } finally {
            conn.disconnect()
        }
    }

    data class ActionOutcome(
        val success: Boolean,
        val message: String,
        val data: Any? = null
    )

    suspend fun playYouTube(
        query: String,
        isMusic: Boolean,
        mode: AiEngineMode
    ): ActionOutcome = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return@withContext ActionOutcome(false, "Nessun brano o video specificato per YouTube.")
        }

        if (isMusic) {
            return@withContext launchYouTubeMusicSearch(cleanQuery)
        }

        // Standard YouTube: direct first-result playback when Online (lightweight 3s HTTP lookup)
        if (mode == AiEngineMode.CLOUD_API) {
            val searchUrl = "https://www.youtube.com/results?search_query=${Uri.encode(cleanQuery)}"
            val videoId = runCatching {
                val html = httpGetHtml(searchUrl)
                extractFirstYouTubeVideoId(html)
            }.getOrNull()

            if (!videoId.isNullOrBlank()) {
                val watchUrl = "https://www.youtube.com/watch?v=$videoId"
                val watchUri = Uri.parse(watchUrl)
                val ytIntent = intentFactory(Intent.ACTION_VIEW, watchUri).apply {
                    setPackage(YOUTUBE_PACKAGE)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                try {
                    activityStarter(ytIntent)
                    return@withContext ActionOutcome(
                        success = true,
                        message = "Riproduco su YouTube: '$cleanQuery'",
                        data = watchUrl
                    )
                } catch (_: ActivityNotFoundException) {
                    val genericWatch = intentFactory(Intent.ACTION_VIEW, watchUri).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    try {
                        activityStarter(genericWatch)
                        return@withContext ActionOutcome(
                            success = true,
                            message = "Riproduco su YouTube (web): '$cleanQuery'",
                            data = watchUrl
                        )
                    } catch (_: ActivityNotFoundException) {
                        // Fall through to search fallback
                    }
                }
            }
        }

        // Offline or network/parse fallback: standard YouTube search intent -> web results
        val searchIntent = intentFactory(Intent.ACTION_SEARCH, null).apply {
            setPackage(YOUTUBE_PACKAGE)
            putExtra("query", cleanQuery)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            activityStarter(searchIntent)
            return@withContext ActionOutcome(true, "YouTube aperto per '$cleanQuery'")
        } catch (_: Exception) {
            val webUrl = "https://www.youtube.com/results?search_query=${Uri.encode(cleanQuery)}"
            val webIntent = intentFactory(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return@withContext try {
                activityStarter(webIntent)
                ActionOutcome(true, "YouTube (web) aperto per '$cleanQuery'", webUrl)
            } catch (_: ActivityNotFoundException) {
                ActionOutcome(false, "YouTube e Browser non disponibili sul dispositivo")
            }
        }
    }

    private fun launchYouTubeMusicSearch(query: String): ActionOutcome {
        val ytMusicIntent = intentFactory(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, null).apply {
            setPackage(YOUTUBE_MUSIC_PACKAGE)
            putExtra(SearchManager.QUERY, query)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            activityStarter(ytMusicIntent)
            return ActionOutcome(true, "YouTube Music avviato per '$query'")
        } catch (_: ActivityNotFoundException) {
            // Fall through to generic media search or web
        }

        val genericSearch = intentFactory(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, null).apply {
            putExtra(SearchManager.QUERY, query)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            activityStarter(genericSearch)
            ActionOutcome(true, "Lettore musicale avviato per '$query'")
        } catch (_: ActivityNotFoundException) {
            val webMusic = intentFactory(
                Intent.ACTION_VIEW,
                Uri.parse("https://music.youtube.com/search?q=${Uri.encode(query)}")
            ).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            try {
                activityStarter(webMusic)
                ActionOutcome(true, "YouTube Music (web) aperto per '$query'")
            } catch (_: ActivityNotFoundException) {
                ActionOutcome(false, "YouTube Music non disponibile sul dispositivo")
            }
        }
    }

    fun dispatchMediaAction(rawAction: String): ActionOutcome {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionOutcome(false, "AudioManager non disponibile")

        val normalized = rawAction.lowercase(Locale.ITALIAN).trim()
        val keyCode = when (normalized) {
            "play", "riprendi" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "pausa" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "successivo", "prossimo" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "precedente" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        mediaKeyDispatcher(audioManager, keyCode)

        val label = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> "Riproduzione ripresa"
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "Riproduzione in pausa"
            KeyEvent.KEYCODE_MEDIA_NEXT -> "Brano successivo"
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "Brano precedente"
            KeyEvent.KEYCODE_MEDIA_STOP -> "Riproduzione fermata"
            else -> "Play/Pausa inviato"
        }
        return ActionOutcome(true, label)
    }

    fun adjustRelativeVolume(stream: Int, raise: Boolean): ActionOutcome {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionOutcome(false, "AudioManager non disponibile")
        val direction = if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        audioManager.adjustStreamVolume(stream, direction, AudioManager.FLAG_SHOW_UI)
        val streamName = if (stream == AudioManager.STREAM_RING) "suoneria" else "multimediale"
        val verb = if (raise) "alzato" else "abbassato"
        return ActionOutcome(true, "Volume $streamName $verb")
    }

    fun setDoNotDisturb(enable: Boolean, openSettingsIfDenied: Boolean = true): ActionOutcome {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return ActionOutcome(false, "NotificationManager non disponibile")
        if (nm.isNotificationPolicyAccessGranted) {
            nm.setInterruptionFilter(
                if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            return ActionOutcome(true, "Non Disturbare: ${if (enable) "ON" else "OFF"}")
        }
        if (openSettingsIfDenied) {
            runCatching {
                val settingsIntent = intentFactory(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, null).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                activityStarter(settingsIntent)
            }
        }
        return ActionOutcome(
            success = false,
            message = "Permesso 'Non Disturbare' non concesso: abilitalo nelle Impostazioni di sistema."
        )
    }

    companion object {
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"
        const val YOUTUBE_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"
        private const val YOUTUBE_LOOKUP_TIMEOUT_MS = 3_000

        private val VIDEO_ID_REGEX = Regex(""""videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")

        fun extractFirstYouTubeVideoId(html: String): String? {
            if (html.isBlank()) return null
            return VIDEO_ID_REGEX.find(html)?.groupValues?.getOrNull(1)
        }
    }
}
