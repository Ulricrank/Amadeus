package com.amadeus.kurisu.quicktiles

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.amadeus.kurisu.R
import com.amadeus.kurisu.core.audio.EchoBufferCoordinator
import com.amadeus.kurisu.service.AmadeusServiceActions
import com.amadeus.kurisu.service.AudioCaptureService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class EchoBufferTile : TileService() {

    @Inject
    lateinit var echoBufferCoordinator: EchoBufferCoordinator

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val ACTION_SAVE_ECHO_BUFFER = "com.amadeus.kurisu.SAVE_ECHO_BUFFER"
    }

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.state = Tile.STATE_INACTIVE
            val sec = echoBufferCoordinator.getBufferedDurationSeconds().toInt()
            tile.label = if (sec > 0) "Eco ${sec}s" else "Salva Eco 90s"
            tile.contentDescription = "Salva gli ultimi 90 secondi audio nel buffer eco"
            tile.icon = try {
                Icon.createWithResource(this, R.drawable.ic_record_tile)
            } catch (e: Exception) {
                Icon.createWithResource(this, android.R.drawable.ic_media_play)
            }
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()

        qsTile?.let { tile ->
            tile.state = Tile.STATE_ACTIVE
            tile.label = "Salvataggio..."
            tile.updateTile()
        }

        // Trigger freeze + transcription through shared EchoBufferCoordinator immediately
        tileScope.launch {
            echoBufferCoordinator.freezeAndTranscribe(
                instruction = "salva ultimi 90 secondi",
                triggeredByTile = true
            )
        }

        // Also ping AudioCaptureService and broadcast UI update
        val serviceIntent = Intent(this, AudioCaptureService::class.java).apply {
            action = AmadeusServiceActions.ACTION_SAVE_ECHO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { startForegroundService(serviceIntent) }
        } else {
            runCatching { startService(serviceIntent) }
        }

        val broadcast = Intent(ACTION_SAVE_ECHO_BUFFER).apply {
            setPackage(packageName)
        }
        sendBroadcast(broadcast)

        Handler(Looper.getMainLooper()).postDelayed({
            qsTile?.let { tile ->
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Salva Eco 90s"
                tile.updateTile()
            }
        }, 900L)
    }

    override fun onDestroy() {
        super.onDestroy()
        tileScope.cancel()
    }
}
