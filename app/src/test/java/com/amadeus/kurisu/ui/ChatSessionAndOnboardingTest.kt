package com.amadeus.kurisu.ui

import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.audio.VoiceEngineChoice
import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.UserProfile
import com.amadeus.kurisu.core.llm.UserProfileRepository
import com.amadeus.kurisu.core.tools.LocalMacroFastPath
import com.amadeus.kurisu.core.tools.ToolCall
import org.junit.Assert.*
import org.junit.Test

class ChatSessionAndOnboardingTest {

    @Test
    fun testLocalMacroFastPathHandlesTimeDateMathAndFlashlightWithSandboxRespect() {
        val timeMatch = LocalMacroFastPath.tryMatch("Che ore sono adesso?", nowMillis = 1_700_000_000_000L)
        assertNotNull(timeMatch)
        assertTrue(timeMatch!!.toolCall is ToolCall.GetDeviceStatus)

        val dateMatch = LocalMacroFastPath.tryMatch("Che giorno è oggi?", nowMillis = 1_700_000_000_000L)
        assertNotNull(dateMatch)

        val mathMatch = LocalMacroFastPath.tryMatch("Calcola (12 + 8) * 3")
        assertNotNull(mathMatch)
        assertEquals(KurisuMood.THINKING, mathMatch!!.mood)
        assertTrue(mathMatch.spokenText.contains("60"))

        val torchNormal = LocalMacroFastPath.tryMatch("Accendi la torcia", zeroActionSandbox = false)
        assertNotNull(torchNormal)
        assertTrue(torchNormal!!.toolCall is ToolCall.ToggleFlashlight)

        // Zero-Action Sandbox disables device actions in fast-path
        val torchSandbox = LocalMacroFastPath.tryMatch("Accendi la torcia", zeroActionSandbox = true)
        assertNull("Flashlight command must be disabled in Zero-Action Sandbox", torchSandbox)

        val generalChat = LocalMacroFastPath.tryMatch("Raccontami una barzelletta di fisica")
        assertNull(generalChat)
    }

    @Test
    fun testUserProfileTruncationAndConditionalFormatting() {
        assertNull(UserProfileRepository.formatPromptBlock(UserProfile("", "   ")))

        assertEquals(7000, UserProfileRepository.MAX_USER_BIO_CHARS)
        val hugeBio = "x".repeat(7500)
        val sanitized = UserProfileRepository.sanitizeBio(hugeBio)
        assertEquals(UserProfileRepository.MAX_USER_BIO_CHARS, sanitized.length)

        val formatted = UserProfileRepository.formatPromptBlock(
            UserProfile(userName = "Okabe", userBio = "Ricercatore Future Gadget Lab")
        )
        assertNotNull(formatted)
        assertTrue(formatted!!.contains("Okabe"))
        assertTrue(formatted.contains("Future Gadget Lab"))
    }

    @Test
    fun migrateOnlyOldPresets() {
        val models = com.amadeus.kurisu.core.audio.AudioSettingsRepository
        for (old in listOf(null, "", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro", "gemini-2.0-flash")) {
            assertEquals("gemini-3.5-flash-lite", models.normalizePreset(old))
        }
        assertEquals("gemini-3.8-flash", models.normalizePreset("gemini-3.8-flash"))
        assertEquals("custom-model", models.normalizePreset("custom-model"))
    }

    @Test
    fun testDefaultAudioSettingsAndModelFallbackSelection() {
        val defaults = AudioSettingsState()
        assertEquals("gemini-3.5-flash-lite", defaults.effectiveGeminiPrimaryModel())
        assertEquals("gemini-3.5-flash-lite", defaults.effectiveGeminiFallbackModel())
        assertEquals(VoiceEngineChoice.ANDROID_TTS, defaults.voiceEngineChoice)
        assertTrue(defaults.macroFastPathEnabled)
        assertFalse(defaults.zeroActionSandboxEnabled)
        assertFalse(defaults.onboardingCompleted)

        val withCustom = defaults.copy(geminiCustomModel = "gemini-2.5-pro-exp")
        assertEquals("gemini-2.5-pro-exp", withCustom.effectiveGeminiPrimaryModel())
    }
}
