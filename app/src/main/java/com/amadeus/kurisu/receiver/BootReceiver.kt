package com.amadeus.kurisu.receiver

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.tools.AmadeusCallScheduler
import com.amadeus.kurisu.service.AmadeusServiceActions
import com.amadeus.kurisu.service.WakeWordService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var audioSettingsRepository: AudioSettingsRepository

    @Inject
    lateinit var myNotesRepository: MyNotesRepository

    @Inject
    lateinit var callScheduler: AmadeusCallScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            Log.i("BootReceiver", "Amadeus System device boot completed")
            val pendingResult = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
                        com.amadeus.kurisu.core.tools.InternalClock(context).reboot()
                    }
                    val settings = audioSettingsRepository.getSnapshot()
                    val hasMic = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED

                    if (settings.aiEngineMode == AiEngineMode.LOCAL_GGUF &&
                        (settings.wakeWordEnabled || settings.openEarsEnabled) &&
                        hasMic
                    ) {
                        val svcIntent = Intent(context, WakeWordService::class.java).apply {
                            action = AmadeusServiceActions.ACTION_SYNC_STANDBY
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            runCatching { context.startForegroundService(svcIntent) }
                        } else {
                            runCatching { context.startService(svcIntent) }
                        }
                    }

                    // Re-arm upcoming Amadeus Calling reminders cleanly via AlarmManager after reboot
                    val now = System.currentTimeMillis()
                    runCatching {
                        myNotesRepository.getPendingCallReminders()
                            .filter { (it.scheduledCallEpochMillis ?: 0L) > now }
                            .forEach { ev ->
                                if (callScheduler.scheduleEventCall(ev) == null) {
                                    myNotesRepository.updateScheduledCall(ev.id, null)
                                }
                            }
                    }
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
