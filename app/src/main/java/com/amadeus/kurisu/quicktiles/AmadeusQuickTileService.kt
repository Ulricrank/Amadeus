package com.amadeus.kurisu.quicktiles

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.amadeus.kurisu.R
import com.amadeus.kurisu.ui.MainActivity

/**
 * Privacy-first Quick Settings tile ("Amadeus") that opens Kurisu in one tap
 * without requiring any persistent always-on microphone service.
 */
class AmadeusQuickTileService : TileService() {

    companion object {
        const val ACTION_QUICK_TALK = "com.amadeus.kurisu.ACTION_QUICK_TALK"
    }

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.label = "Amadeus"
        tile.contentDescription = "Apri e parla con Kurisu"
        tile.state = Tile.STATE_INACTIVE
        tile.icon = runCatching {
            Icon.createWithResource(this, R.drawable.ic_mic_tile)
        }.getOrElse {
            Icon.createWithResource(this, android.R.drawable.ic_btn_speak_now)
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_QUICK_TALK
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                1004,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(launchIntent)
        }
    }
}
