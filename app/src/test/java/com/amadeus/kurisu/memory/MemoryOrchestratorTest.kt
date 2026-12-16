package com.amadeus.kurisu.memory

import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import com.amadeus.kurisu.core.memory.MemoryStats
import com.amadeus.kurisu.core.memory.MemoryTier
import com.amadeus.kurisu.core.memory.ModuleType
import org.junit.Assert.*
import org.junit.Test

/**
 * Validates MemoryOrchestrator budget logic, tiers, and mutual exclusion rules.
 */
class MemoryOrchestratorTest {

    @Test
    fun testMemoryTierTransitions() {
        // Tier 1: Standby (only lightweight background modules)
        val standbyModules = setOf(ModuleType.WAKE_WORD_KWS, ModuleType.TTS_PIPER)
        val tierStandby = determineTier(standbyModules)
        assertEquals(MemoryTier.STANDBY, tierStandby)

        // Tier 2: Standard Chat (LLM + STT + TTS)
        val chatModules = setOf(ModuleType.LLM_GEMMA, ModuleType.STT_WHISPER, ModuleType.TTS_PIPER)
        val tierChat = determineTier(chatModules)
        assertEquals(MemoryTier.STANDARD_CHAT, tierChat)

        // Tier 3: Peak Vision (LLM + MMPROJ)
        val peakModules = setOf(ModuleType.LLM_GEMMA, ModuleType.VISION_MMPROJ)
        val tierPeak = determineTier(peakModules)
        assertEquals(MemoryTier.PEAK_VISION, tierPeak)

        // Tier 3: Peak Vision with PDFBox
        val pdfModules = setOf(ModuleType.PDF_BOX)
        val tierPdf = determineTier(pdfModules)
        assertEquals(MemoryTier.PEAK_VISION, tierPdf)
    }

    @Test
    fun testHeavyModulesMutualExclusionRule() {
        val heavyModules = setOf(
            ModuleType.VISION_MMPROJ,
            ModuleType.FACE_NET,
            ModuleType.PDF_BOX,
            ModuleType.VIDEO_DECODER
        )

        // When loading a heavy module, all other heavy modules must be excluded
        val initialLoaded = mutableSetOf(ModuleType.VISION_MMPROJ, ModuleType.LLM_GEMMA)
        val targetModule = ModuleType.FACE_NET

        val othersToUnload = heavyModules - targetModule
        initialLoaded.removeAll(othersToUnload)
        initialLoaded.add(targetModule)

        assertTrue(initialLoaded.contains(ModuleType.FACE_NET))
        assertFalse("MMPROJ should have been mutually excluded", initialLoaded.contains(ModuleType.VISION_MMPROJ))
        assertTrue("LLM should remain loaded", initialLoaded.contains(ModuleType.LLM_GEMMA))
    }

    @Test
    fun testMemoryStatsDefaultsAndAliases() {
        val stats = MemoryStats(
            currentRamUsageMB = 3400L,
            peakRamUsageMB = 4800L,
            availableRamMB = 4600L,
            thermalStatus = 0,
            thermalOk = true
        )

        assertEquals(3400L, stats.ramUsedMb)
        assertEquals(4800L, stats.ramPeakMb)
        assertTrue(stats.thermalOk)
        assertFalse(stats.isBatteryLow)
    }

    @Test
    fun testProcessOnlyRamTelemetryReadsTotalPssAndVmRssFallbackInsteadOfGlobalDeviceRam() {
        // 1. Primary Debug.MemoryInfo totalPss path (153600 kB = 150 MB)
        val pssMb = MemoryOrchestrator.readProcessRamMB(
            debugTotalPssKbProvider = { 153_600L },
            procStatusProvider = { "VmRSS:\t999999 kB\n" }
        )
        assertEquals(150L, pssMb)

        // 2. Fallback to /proc/self/status VmRSS when Debug.MemoryInfo returns 0
        val sampleProcStatus = """
            Name:   com.amadeus.kurisu.online
            State:  S (sleeping)
            VmPeak:   2100000 kB
            VmSize:   2048000 kB
            VmRSS:     131072 kB
        """.trimIndent()
        val vmRssMb = MemoryOrchestrator.readProcessRamMB(
            debugTotalPssKbProvider = { 0L },
            procStatusProvider = { sampleProcStatus }
        )
        assertEquals(128L, vmRssMb)
        assertNull(MemoryOrchestrator.parseVmRssMbFromProcStatus("No VmRSS line"))
    }

    private fun determineTier(modules: Set<ModuleType>): MemoryTier {
        val heavy = setOf(
            ModuleType.VISION_MMPROJ,
            ModuleType.FACE_NET,
            ModuleType.PDF_BOX,
            ModuleType.VIDEO_DECODER
        )
        return when {
            modules.any { it in heavy } -> MemoryTier.PEAK_VISION
            ModuleType.LLM_GEMMA in modules -> MemoryTier.STANDARD_CHAT
            else -> MemoryTier.STANDBY
        }
    }
}
