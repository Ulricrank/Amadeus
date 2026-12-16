package com.amadeus.kurisu.quicktiles

import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.amadeus.kurisu.R
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.TtsEngine
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class SilentModeTile : TileService() {

    @Inject
    lateinit var audioSettingsRepository: AudioSettingsRepository

    @Inject
    lateinit var ttsEngine: TtsEngine

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    companion object {
        val KEY_SILENT_MODE = AudioSettingsRepository.KEY_SILENT_MODE
        const val ACTION_TOGGLE_SILENT_MODE = "com.amadeus.kurisu.TOGGLE_SILENT_MODE"
    }

    override fun onStartListening() {
        super.onStartListening()
        tileScope.launch {
            val silent = audioSettingsRepository.getSnapshot().silentModeEnabled
            updateTile(silent)
        }
    }

    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val current = audioSettingsRepository.getSnapshot().silentModeEnabled
            val newState = !current
            audioSettingsRepository.setSilentModeEnabled(newState)
            if (newState) {
                ttsEngine.stopImmediately()
            }
            updateTile(newState)

            val intent = Intent(ACTION_TOGGLE_SILENT_MODE).apply {
                putExtra("silent", newState)
                setPackage(packageName)
            }
            sendBroadcast(intent)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tileScope.cancel()
    }

    private fun updateTile(silent: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (silent) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (silent) "Sil" else "Pub"
        tile.contentDescription =
            if (silent) "Modalità silenziosa: solo testo/notifiche"
            else "Modalità pubblica: voce attiva"
        tile.icon = try {
            Icon.createWithResource(this, R.drawable.ic_silent_tile)
        } catch (e: Exception) {
            Icon.createWithResource(
                this,
                if (silent) android.R.drawable.ic_lock_silent_mode
                else android.R.drawable.ic_lock_silent_mode_off
            )
        }
        tile.updateTile()
    }
}
