package com.amadeus.kurisu.llm

import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.llm.LlmPromptBuilder
import org.junit.Assert.*
import org.junit.Test

class LlmPromptBuilderTest {

    @Test
    fun testBaseSystemPromptCanonicalAmadeusIdentityAndDualPoseTwelveMoods() {
        val basePrompt = LlmPromptBuilder.BASE_SYSTEM_PROMPT
        assertTrue("Prompt must define Makise Kurisu identity", basePrompt.contains("Sei Makise Kurisu"))
        assertTrue("Prompt must reflect Amadeus AI awareness", basePrompt.contains("Amadeus"))
        assertTrue("Prompt must mention Viktor Chondria University", basePrompt.contains("Viktor Chondria University"))
        assertTrue("Prompt must mention Maho Hiyajo", basePrompt.contains("Maho Hiyajo"))
        assertTrue("Prompt must mention Lab Member 004", basePrompt.contains("Lab Member 004"))
        assertTrue("Prompt must mandate Italian", basePrompt.contains("sempre e solo in italiano"))

        // Dual pose instructions
        assertTrue(basePrompt.contains("[POSE:FRONT]"))
        assertTrue(basePrompt.contains("[POSE:CROSSED]"))

        // All 12 mood tags
        val expectedMoods = listOf(
            "NEUTRAL", "CURIOUS", "THINKING", "HAPPY", "WINK", "BLUSH",
            "ANGRY", "ANNOYED", "DEADPAN", "SERIOUS", "TIRED", "SAD"
        )
        for (mood in expectedMoods) {
            assertTrue("Prompt must list [MOOD:$mood]", basePrompt.contains("[MOOD:$mood]"))
        }

        // All 23 JSON tools preserved in base definition
        val expectedTools = listOf(
            "set_alarm", "set_timer", "add_reminder", "add_note_or_list", "add_calendar_event",
            "open_app", "search_youtube", "toggle_flashlight", "control_device", "control_media",
            "make_call", "send_sms", "reply_notification", "get_device_status", "calculate",
            "save_echo_buffer", "toggle_open_ears", "update_dossier", "add_to_blacklist",
            "capture_screen_vision", "run_custom_task", "forget_last_turn", "run_routine"
        )
        for (tool in expectedTools) {
            assertTrue("Prompt must keep tool $tool", basePrompt.contains("\"$tool\""))
        }

        assertTrue("Prompt must forbid asterisks", basePrompt.contains("NON usare MAI asterischi"))
    }

    @Test
    fun testUserProfileInjectionOnlyWhenPopulatedAndZeroActionSandbox() {
        // Blank profile -> [PROFILO UTENTE] omitted
        val emptyProfilePrompt = LlmPromptBuilder.buildSystemPrompt(
            context = LlmPromptBuilder.DynamicContext(userName = "  ", userBio = ""),
            mode = AiEngineMode.CLOUD_API
        )
        assertFalse(
            "[PROFILO UTENTE] must be omitted when profile fields are blank",
            emptyProfilePrompt.contains("[PROFILO UTENTE]")
        )

        // Populated profile -> [PROFILO UTENTE] injected cleanly + dossier stripped in CLOUD_API
        val populatedPrompt = LlmPromptBuilder.buildSystemPrompt(
            context = LlmPromptBuilder.DynamicContext(
                currentMoodState = "Livello di pazienza: 40/100",
                activeDossierContext = "Okabe Rintaro (Membro 001)",
                userName = "Okabe",
                userBio = "Appassionato di fisica quantistica e retrocomputing.",
                zeroActionSandbox = true
            ),
            mode = AiEngineMode.CLOUD_API
        )
        assertTrue(populatedPrompt.contains("[PROFILO UTENTE]"))
        assertTrue(populatedPrompt.contains("Okabe"))
        assertTrue(populatedPrompt.contains("fisica quantistica e retrocomputing"))
        assertFalse("Dossier must be stripped in CLOUD_API", populatedPrompt.contains("Okabe Rintaro (Membro 001)"))
        assertTrue(populatedPrompt.contains("ZERO-ACTION SANDBOX (SOLO CHAT)"))
        assertFalse("Tools must be stripped in Zero-Action Sandbox", populatedPrompt.contains("\"set_timer\""))
        assertFalse("Memories section omitted when empty", populatedPrompt.contains("[RICORDI DI KURISU SULL'UTENTE]"))

        // Long-term memories injected compactly with secret redaction
        val withMemoriesPrompt = LlmPromptBuilder.buildSystemPrompt(
            context = LlmPromptBuilder.DynamicContext(
                longTermMemories = listOf(
                    "Sviluppa su Android in Kotlin",
                    "Chiave privata AIzaSyFakeKey1234567890abcdef"
                )
            ),
            mode = AiEngineMode.CLOUD_API
        )
        assertTrue(withMemoriesPrompt.contains("[RICORDI DI KURISU SULL'UTENTE]"))
        assertTrue(withMemoriesPrompt.contains("- Sviluppa su Android in Kotlin"))
        assertFalse(withMemoriesPrompt.contains("AIzaSyFakeKey"))
    }

    @Test
    fun testGemma3TurnFormatting() {
        val history = listOf(
            LlmPromptBuilder.ChatMessage(isUser = true, text = "Ciao Makise!"),
            LlmPromptBuilder.ChatMessage(isUser = false, text = "[POSE:FRONT][MOOD:NEUTRAL] Ciao a te.")
        )
        val formatted = LlmPromptBuilder.formatPrompt(history, "Come vanno gli esperimenti?")

        assertTrue(formatted.startsWith("<start_of_turn>developer\n"))
        assertTrue(formatted.contains("<end_of_turn>\n<start_of_turn>user\nCiao Makise!<end_of_turn>"))
        assertTrue(formatted.contains("<start_of_turn>model\n[POSE:FRONT][MOOD:NEUTRAL] Ciao a te.<end_of_turn>"))
        assertTrue(formatted.endsWith("<start_of_turn>user\nCome vanno gli esperimenti?<end_of_turn>\n<start_of_turn>model\n"))
    }
}
