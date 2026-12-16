package com.amadeus.kurisu.core.tools

import android.content.Context
import android.os.BatteryManager
import android.util.Log
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import com.amadeus.kurisu.core.memory.ModuleType
import com.amadeus.kurisu.core.mood.PatienceCounter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Legacy routine delegate kept without ANY background WorkManager scheduling.
 * Night maintenance runs strictly on explicit user command ("Buonanotte Kurisu" — Piano A).
 */
@Singleton
class RoutineManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val patienceCounter: PatienceCounter,
    private val memoryOrchestrator: MemoryOrchestrator,
    private val mediaAndDeviceController: MediaAndDeviceController? = null,
    private val audioSettingsRepository: AudioSettingsRepository? = null
) {

    companion object {
        private const val TAG = "RoutineManager"
    }

    data class RoutineResult(
        val routine: String,
        val success: Boolean,
        val spokenSummary: String,
        val details: Map<String, Any>
    )

    suspend fun executeRoutine(routineName: String): RoutineResult = withContext(Dispatchers.IO) {
        when (routineName.lowercase().trim()) {
            "buongiorno" -> executeBuongiorno()
            "buonanotte" -> executeBuonanotte()
            else -> RoutineResult(
                routine = routineName,
                success = false,
                spokenSummary = "Routine '$routineName' non riconosciuta.",
                details = emptyMap()
            )
        }
    }

    private suspend fun executeBuongiorno(): RoutineResult {
        Log.i(TAG, "Executing manual routine 'Buongiorno Kurisu'...")
        patienceCounter.resetDaily()

        val settings = runCatching { audioSettingsRepository?.getSnapshot() }.getOrNull()
        val shouldDisableDnd = (settings?.dndAutoDisableOnMorning ?: true) &&
            !(settings?.zeroActionSandboxEnabled ?: false)
        var dndDisabled = false
        if (shouldDisableDnd) {
            dndDisabled = mediaAndDeviceController?.setDoNotDisturb(
                enable = false,
                openSettingsIfDenied = false
            )?.success == true
        }

        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryLevel = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1

        val summary = "Buongiorno! La batteria è al $batteryLevel%."
        return RoutineResult(
            routine = "buongiorno",
            success = true,
            spokenSummary = summary,
            details = mapOf("battery" to batteryLevel, "dnd_disabled" to dndDisabled)
        )
    }

    private suspend fun executeBuonanotte(): RoutineResult {
        Log.i(TAG, "Executing manual Piano-A routine 'Buonanotte Kurisu' (no WorkManager)...")

        val settings = runCatching { audioSettingsRepository?.getSnapshot() }.getOrNull()
        val shouldEnableDnd = (settings?.dndAutoEnableOnNight ?: true) &&
            !(settings?.zeroActionSandboxEnabled ?: false)
        var dndEnabled = false
        if (shouldEnableDnd) {
            dndEnabled = mediaAndDeviceController?.setDoNotDisturb(
                enable = true,
                openSettingsIfDenied = false
            )?.success == true
        }

        memoryOrchestrator.purgeHeavyModules()
        memoryOrchestrator.unloadModule(ModuleType.LLM_GEMMA)

        val cleanedFiles = cleanupCacheOnly()

        val summary = "Ho eseguito la pulizia manuale della cache ($cleanedFiles file rimossi) e messo a riposo i moduli pesanti. Buonanotte!"
        return RoutineResult(
            routine = "buonanotte",
            success = true,
            spokenSummary = summary,
            details = mapOf("dnd_enabled" to dndEnabled, "ram_purged" to true, "cleaned_files" to cleanedFiles)
        )
    }

    fun cleanupCacheOnly(): Int {
        var count = 0
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".tmp") || file.name.endsWith(".pcm") || file.name.endsWith(".wav"))) {
                    if (file.delete()) count++
                }
            }
        }
        return count
    }
}
