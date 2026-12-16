package com.amadeus.kurisu.core.memory

data class MemoryStats(
    val loadedModules: Set<ModuleType> = emptySet(),
    val currentRamUsageMB: Long = 0L,
    val peakRamUsageMB: Long = 0L,
    val availableRamMB: Long = 0L,
    val thermalStatus: Int = 0,
    val thermalOk: Boolean = true,
    val batteryLevel: Int = 100,
    val isBatteryLow: Boolean = false,
    val currentTier: MemoryTier = MemoryTier.STANDBY,
    val isLlmLoaded: Boolean = false,
    val isMmprojLoaded: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
) {
    // Aliases to seamlessly support UI bindings and legacy accessors
    val ramUsedMb: Long get() = currentRamUsageMB
    val ramPeakMb: Long get() = peakRamUsageMB
}
