package com.amadeus.kurisu.quicktiles

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.amadeus.kurisu.R
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.service.AmadeusServiceActions
import com.amadeus.kurisu.service.WakeWordService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class WakeWordTile : TileService() {

    @Inject
    lateinit var audioSettingsRepository: AudioSettingsRepository

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    companion object {
        val KEY_WAKE_WORD_ENABLED = AudioSettingsRepository.KEY_WAKE_WORD_ENABLED
        const val ACTION_WAKE_WORD_TOGGLE = "com.amadeus.kurisu.WAKE_WORD_TOGGLE"
    }

    override fun onStartListening() {
        super.onStartListening()
        tileScope.launch {
            val state = audioSettingsRepository.getSnapshot()
            updateTile(state.wakeWordEnabled)
        }
    }

    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val snapshot = audioSettingsRepository.getSnapshot()
            if (snapshot.aiEngineMode == AiEngineMode.CLOUD_API) {
                audioSettingsRepository.setWakeWordEnabled(false)
                updateTile(false)
                return@launch
            }
            val current = snapshot.wakeWordEnabled
            val newState = !current
            audioSettingsRepository.setWakeWordEnabled(newState)
            updateTile(newState)

            // Sync WakeWord foreground standby service if RECORD_AUDIO is granted
            val serviceIntent = Intent(this@WakeWordTile, WakeWordService::class.java).apply {
                action = if (newState) {
                    AmadeusServiceActions.ACTION_SYNC_STANDBY
                } else {
                    AmadeusServiceActions.ACTION_STOP_SERVICE
                }
            }
            val hasMic = ContextCompat.checkSelfPermission(
                this@WakeWordTile,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (newState && hasMic) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching { startForegroundService(serviceIntent) }
                } else {
                    runCatching { startService(serviceIntent) }
                }
            } else {
                runCatching { startService(serviceIntent) }
            }

            val broadcast = Intent(ACTION_WAKE_WORD_TOGGLE).apply {
                putExtra("enabled", newState)
                setPackage(packageName)
            }
            sendBroadcast(broadcast)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tileScope.cancel()
    }

    private fun updateTile(enabled: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (enabled) "Wake Word" else "Kurisu OFF"
        tile.contentDescription = if (enabled) "Wake word attivo" else "Wake word disattivo"

        tile.icon = try {
            Icon.createWithResource(this, R.drawable.ic_mic_tile)
        } catch (e: Exception) {
            Icon.createWithResource(this, android.R.drawable.ic_btn_speak_now)
        }

        tile.updateTile()
    }
}
