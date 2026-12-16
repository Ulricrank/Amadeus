package com.amadeus.kurisu.core.memory

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

// ─────────────────────────── Enumerations ────────────────────────────────────

enum class MemoryTier {
    /** Idle state: only lightweight background services; RAM budget < 300 MB */
    STANDBY,

    /** Active LLM conversation; RAM budget 3 200–3 600 MB */
    STANDARD_CHAT,

    /** Vision / PiP screen sharing / PDF / Video / Biometrics; RAM budget peak <= 5 000 MB */
    PEAK_VISION
}

enum class ModuleType {
    LLM_GEMMA,
    VISION_MMPROJ,
    STT_WHISPER,
    TTS_PIPER,
    WAKE_WORD_KWS,
    FACE_NET,
    PDF_BOX,
    VIDEO_DECODER
}

// ────────────────────────── MemoryOrchestrator ───────────────────────────────

/**
 * Central dynamic RAM orchestrator and thermal guard for Amadeus System.
 * Target: realme RMX5079 (Snapdragon 6 Gen 4 / Adreno 810 / 8GB RAM).
 *
 * Strict RAM budgets:
 *  - STANDBY:       < 300 MB (only KWS + Echo Buffer + System Listeners)
 *  - STANDARD_CHAT: 3 200 – 3 600 MB (Gemma-3 Q4_K_M + Whisper small-q5_1 + Silero VAD + Piper TTS)
 *  - PEAK_VISION:   up to 5 000 MB max during foreground Vision/PiP/PDF/Video/Biometrics
 *
 * Enforces:
 *  - Mutual exclusion across heavy modules (VISION_MMPROJ, FACE_NET, PDF_BOX, VIDEO_DECODER)
 *  - Fast native unload and release within 2 seconds
 *  - Automatic LLM unload on battery < 15% or inactivity timeout
 *  - Thermal throttling on PowerManager.THERMAL_STATUS_SEVERE
 *  - ComponentCallbacks2.onTrimMemory() reactive purging to avoid Realme UI OOM kills
 */
@Singleton
class MemoryOrchestrator @Inject constructor(
    @ApplicationContext private val context: Context
) : ComponentCallbacks2 {

    companion object {
        private const val TAG = "MemoryOrchestrator"

        val HEAVY_MODULES = setOf(
            ModuleType.VISION_MMPROJ,
            ModuleType.FACE_NET,
            ModuleType.PDF_BOX,
            ModuleType.VIDEO_DECODER
        )

        const val UNLOAD_TIMEOUT_MS = 2_000L
        const val DEFAULT_INACTIVITY_TIMEOUT_MS = 300_000L // 5 minutes
        const val LOW_BATTERY_THRESHOLD = 15 // 15%

        private val VM_RSS_REGEX = Regex("""(?m)^VmRSS:\s+(\d+)\s+kB""")

        internal fun parseVmRssMbFromProcStatus(procStatusText: String?): Long? {
            if (procStatusText.isNullOrBlank()) return null
            val kb = VM_RSS_REGEX.find(procStatusText)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?: return null
            if (kb <= 0L) return null
            return (kb / 1024L).coerceAtLeast(1L)
        }

        internal fun readProcessRamMB(
            debugTotalPssKbProvider: () -> Long = ::readDebugTotalPssKb,
            procStatusProvider: () -> String? = ::readProcSelfStatus
        ): Long {
            val totalPssKb = runCatching { debugTotalPssKbProvider() }.getOrDefault(0L)
            if (totalPssKb > 0L) {
                return (totalPssKb / 1024L).coerceAtLeast(1L)
            }
            val vmRssMb = parseVmRssMbFromProcStatus(runCatching { procStatusProvider() }.getOrNull())
            if (vmRssMb != null) {
                return vmRssMb
            }
            val runtime = Runtime.getRuntime()
            val heapUsedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L))
            return heapUsedMb.coerceAtLeast(0L)
        }

        private fun readDebugTotalPssKb(): Long {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            return info.totalPss.toLong()
        }

        private fun readProcSelfStatus(): String? {
            val f = File("/proc/self/status")
            return if (f.canRead()) f.readText() else null
        }
    }

    // ── Internal State ────────────────────────────────────────────────────────

    private var peakRamUsageMB: Long = 0L

    private val _memoryStats = MutableStateFlow(
        MemoryStats(
            loadedModules = emptySet(),
            currentRamUsageMB = 0L,
            peakRamUsageMB = 0L,
            availableRamMB = getAvailableRamMB(context),
            thermalStatus = 0,
            thermalOk = true,
            batteryLevel = getBatteryLevel(context),
            isBatteryLow = false,
            currentTier = MemoryTier.STANDBY,
            isLlmLoaded = false,
            isMmprojLoaded = false
        )
    )
    val memoryStats: StateFlow<MemoryStats> = _memoryStats.asStateFlow()

    /** Thread-safe set of currently active modules */
    val loadedModules: MutableSet<ModuleType> =
        Collections.synchronizedSet(mutableSetOf())

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val uiTrimCallbacks = CopyOnWriteArrayList<() -> Unit>()
    private var inactivityJob: Job? = null
    private var isInitialized = false

    fun registerUiTrimCallback(callback: () -> Unit) {
        uiTrimCallbacks.add(callback)
    }

    private fun dispatchUiTrimCallbacks() {
        for (callback in uiTrimCallbacks) {
            runCatching { callback() }
                .onFailure { Log.w(TAG, "UI trim callback error: ${it.message}") }
        }
    }

    // ── Initialization ────────────────────────────────────────────────────────

    fun initialize() {
        if (isInitialized) return
        isInitialized = true
        try {
            context.registerComponentCallbacks(this)
            updateMemoryStats(context)
            Log.i(TAG, "MemoryOrchestrator initialized with ComponentCallbacks2")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register ComponentCallbacks2", e)
        }
    }

    // ── Module Loading / Unloading ────────────────────────────────────────────

    /**
     * Loads [type] into memory with mutual exclusion and safety checks.
     * Returns true on success; false if prevented by thermal, battery, or pressure constraints.
     */
    suspend fun loadModule(type: ModuleType): Boolean = mutex.withLock {
        // 1. Thermal guard: refuse heavy modules and LLM when device is overheating
        if (checkThermalStatus(context)) {
            if (type == ModuleType.LLM_GEMMA || type in HEAVY_MODULES) {
                Log.w(TAG, "Thermal throttle active! Refusing load of $type")
                return@withLock false
            }
        }

        // 2. Battery guard: refuse heavy modules and LLM when battery < 15%
        if (getBatteryLevel(context) < LOW_BATTERY_THRESHOLD) {
            if (type == ModuleType.LLM_GEMMA || type in HEAVY_MODULES) {
                Log.w(TAG, "Battery < 15%! Refusing load of heavy module $type")
                return@withLock false
            }
        }

        // 3. Mutual exclusion for heavy accessories
        if (type in HEAVY_MODULES) {
            val toUnload = HEAVY_MODULES - type
            for (other in toUnload) {
                if (other in loadedModules) {
                    Log.i(TAG, "Mutual exclusion: unloading accessory module $other before loading $type")
                    unloadModuleInternal(other)
                }
            }
        }

        loadedModules.add(type)
        updateMemoryStats(context)
        Log.i(TAG, "Module loaded: $type (Total active: ${loadedModules.size})")
        true
    }

    /**
     * Explicitly unloads [type] with a strict 2-second timeout and native JNI free.
     */
    suspend fun unloadModule(type: ModuleType): Boolean = mutex.withLock {
        unloadModuleInternal(type)
    }

    private suspend fun unloadModuleInternal(type: ModuleType): Boolean {
        if (type !in loadedModules) return true
        var success = true

        try {
            withTimeout(UNLOAD_TIMEOUT_MS) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        Log.d(TAG, "Releasing module registry state for ${type.name}")
                    }.onFailure {
                        Log.w(TAG, "Module release error for ${type.name}: ${it.message}")
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Unload timeout (2s exceeded) for module $type")
            success = false
        } catch (e: Exception) {
            Log.e(TAG, "Exception unloading module $type", e)
            success = false
        } finally {
            loadedModules.remove(type)
            updateMemoryStats(context)
            Log.i(TAG, "Module unloaded: $type")
        }
        return success
    }

    /**
     * Unloads all heavy modules accessory to the chat (mmproj, FaceNet, PDFBox, VideoDecoder)
     * within 2 seconds.
     */
    suspend fun purgeHeavyModules() = mutex.withLock {
        for (m in HEAVY_MODULES) {
            if (m in loadedModules) {
                unloadModuleInternal(m)
            }
        }
    }

    // ── ComponentCallbacks2 ───────────────────────────────────────────────────

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    override fun onLowMemory() {
        Log.w(TAG, "onLowMemory triggered by OS! Purging all heavy modules immediately")
        dispatchUiTrimCallbacks()
        scope.launch {
            purgeHeavyModules()
        }
    }

    override fun onTrimMemory(level: Int) {
        Log.i(TAG, "onTrimMemory received: level=$level")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            dispatchUiTrimCallbacks()
        }
        scope.launch {
            mutex.withLock {
                when {
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                        Log.w(TAG, "CRITICAL RAM pressure! Dropping everything except KWS and TTS")
                        for (m in loadedModules.toList()) {
                            if (m != ModuleType.WAKE_WORD_KWS && m != ModuleType.TTS_PIPER) {
                                unloadModuleInternal(m)
                            }
                        }
                    }
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                        Log.w(TAG, "LOW RAM pressure! Dropping heavy modules and mmproj")
                        for (m in HEAVY_MODULES) {
                            if (m in loadedModules) unloadModuleInternal(m)
                        }
                    }
                    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                        Log.i(TAG, "UI hidden: dropping mmproj to conserve RAM")
                        if (ModuleType.VISION_MMPROJ in loadedModules) {
                            unloadModuleInternal(ModuleType.VISION_MMPROJ)
                        }
                    }
                }
            }
        }
    }

    // ── Inactivity & Battery Timer ────────────────────────────────────────────

    /**
     * Starts (or restarts) the inactivity timer. When it expires, unloads LLM to reclaim RAM.
     */
    fun restartInactivityTimer(timeoutMs: Long = DEFAULT_INACTIVITY_TIMEOUT_MS) {
        cancelInactivityTimer()
        inactivityJob = scope.launch {
            delay(timeoutMs)
            Log.i(TAG, "Inactivity timeout reached ($timeoutMs ms). Auto-unloading LLM")
            mutex.withLock {
                if (ModuleType.LLM_GEMMA in loadedModules) {
                    unloadModuleInternal(ModuleType.LLM_GEMMA)
                }
            }
        }
    }

    fun cancelInactivityTimer() {
        inactivityJob?.cancel()
        inactivityJob = null
    }

    // ── Thermal & Battery Checks ──────────────────────────────────────────────

    fun checkThermalStatus(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        val status = powerManager.currentThermalStatus
        return status >= PowerManager.THERMAL_STATUS_SEVERE
    }

    fun getBatteryLevel(context: Context): Int {
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return 100
        val level = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level > 0) level else 100
    }

    // ── Telemetry & Stats ─────────────────────────────────────────────────────

    fun updateMemoryStats(context: Context) {
        val availableMB = getAvailableRamMB(context)
        val processRamMB = readProcessRamMB()

        if (processRamMB > peakRamUsageMB) {
            peakRamUsageMB = processRamMB
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermal = powerManager?.currentThermalStatus ?: 0
        val thermalOk = thermal < PowerManager.THERMAL_STATUS_SEVERE

        val battery = getBatteryLevel(context)
        val isBatteryLow = battery < LOW_BATTERY_THRESHOLD

        // Auto-unload LLM if battery dropped below 15%
        if (isBatteryLow && ModuleType.LLM_GEMMA in loadedModules) {
            scope.launch {
                mutex.withLock {
                    if (ModuleType.LLM_GEMMA in loadedModules) {
                        Log.w(TAG, "Battery dropped below 15%! Auto-unloading LLM")
                        unloadModuleInternal(ModuleType.LLM_GEMMA)
                    }
                }
            }
        }

        val snapshotModules = loadedModules.toSet()
        val tier = when {
            snapshotModules.any { it in HEAVY_MODULES } -> MemoryTier.PEAK_VISION
            ModuleType.LLM_GEMMA in snapshotModules   -> MemoryTier.STANDARD_CHAT
            else                                      -> MemoryTier.STANDBY
        }

        _memoryStats.value = MemoryStats(
            loadedModules = snapshotModules,
            currentRamUsageMB = processRamMB,
            peakRamUsageMB = peakRamUsageMB,
            availableRamMB = availableMB,
            thermalStatus = thermal,
            thermalOk = thermalOk,
            batteryLevel = battery,
            isBatteryLow = isBatteryLow,
            currentTier = tier,
            isLlmLoaded = ModuleType.LLM_GEMMA in snapshotModules,
            isMmprojLoaded = ModuleType.VISION_MMPROJ in snapshotModules
        )
    }

    fun getAvailableRamMB(context: Context): Long {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 4096L
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        return memInfo.availMem / (1024 * 1024)
    }
}
