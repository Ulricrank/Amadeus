package com.amadeus.kurisu.llm

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.llm.KurisuResponseParser
import com.amadeus.kurisu.core.tools.ToolCall
import org.junit.Assert.*
import org.junit.Test

class KurisuResponseParserTest {

    @Test
    fun testAllTwelveMoodsAndDualPoseCaseInsensitive() {
        val cases = listOf(
            "[POSE:FRONT][MOOD:NEUTRAL] Ciao." to (KurisuPose.FRONT to KurisuMood.NEUTRAL),
            "[pose:front][mood:curious] Davvero?" to (KurisuPose.FRONT to KurisuMood.CURIOUS),
            "[POSE:CROSSED][MOOD:THINKING] Esaminando i dati..." to (KurisuPose.CROSSED to KurisuMood.THINKING),
            "[Pose:Front] [Mood:Happy] Benissimo!" to (KurisuPose.FRONT to KurisuMood.HAPPY),
            "[POSE:CROSSED][MOOD:WINK] Ovvio che avevo ragione io." to (KurisuPose.CROSSED to KurisuMood.WINK),
            "[POSE:FRONT][MOOD:BLUSH] Ma cosa dici..." to (KurisuPose.FRONT to KurisuMood.BLUSH),
            "[POSE:CROSSED][MOOD:ANGRY] Non chiamarmi Christina!" to (KurisuPose.CROSSED to KurisuMood.ANGRY),
            "[POSE:CROSSED][MOOD:ANNOYED] Che noia." to (KurisuPose.CROSSED to KurisuMood.ANNOYED),
            "[POSE:CROSSED][MOOD:DEADPAN] Stai scherzando, vero?" to (KurisuPose.CROSSED to KurisuMood.DEADPAN),
            "[POSE:FRONT][MOOD:SERIOUS] Ascoltami bene." to (KurisuPose.FRONT to KurisuMood.SERIOUS),
            "[POSE:FRONT][MOOD:TIRED] Non ho più energie..." to (KurisuPose.FRONT to KurisuMood.TIRED),
            "[POSE:FRONT][MOOD:SAD] Mi dispiace tanto." to (KurisuPose.FRONT to KurisuMood.SAD),
            "Nessun tag esplicito qui." to (KurisuPose.FRONT to KurisuMood.NEUTRAL)
        )

        for ((input, expected) in cases) {
            val parsed = KurisuResponseParser.parse(input)
            assertEquals("Pose mismatch for $input", expected.first, parsed.pose)
            assertEquals("Mood mismatch for $input", expected.second, parsed.mood)
            assertFalse("Spoken text leaked control tags: ${parsed.spokenText}", parsed.spokenText.contains("[POSE", true))
            assertFalse("Spoken text leaked mood tag: ${parsed.spokenText}", parsed.spokenText.contains("[MOOD", true))
        }
    }

    @Test
    fun testLegacyMoodTagsBackwardCompatibility() {
        val surprised = KurisuResponseParser.parse("[MOOD:SURPRISED] Davvero?!")
        assertEquals(KurisuPose.FRONT, surprised.pose)
        assertEquals(KurisuMood.CURIOUS, surprised.mood)

        val smugWithoutPose = KurisuResponseParser.parse("[MOOD:SMUG] Ovvio.")
        assertEquals(KurisuPose.CROSSED, smugWithoutPose.pose)
        assertEquals(KurisuMood.WINK, smugWithoutPose.mood)

        val smugWithExplicitFront = KurisuResponseParser.parse("[POSE:FRONT][MOOD:SMUG] Ovvio.")
        assertEquals(KurisuPose.FRONT, smugWithExplicitFront.pose)
        assertEquals(KurisuMood.WINK, smugWithExplicitFront.mood)
    }

    @Test
    fun testToolCallExtractionInlineJson() {
        val raw = """[POSE:CROSSED][MOOD:WINK] {"tool": "set_timer", "seconds": 180, "label": "Ramen"} Timer impostato su tre minuti esatti."""
        val parsed = KurisuResponseParser.parse(raw)

        assertEquals(KurisuPose.CROSSED, parsed.pose)
        assertEquals(KurisuMood.WINK, parsed.mood)
        assertNotNull("ToolCall must be parsed", parsed.toolCall)
        assertTrue(parsed.toolCall is ToolCall.SetTimer)
        val timer = parsed.toolCall as ToolCall.SetTimer
        assertEquals(180, timer.seconds)
        assertEquals("Ramen", timer.label)

        assertEquals("Timer impostato su tre minuti esatti.", parsed.spokenText)
        assertFalse(parsed.spokenText.contains("{"))
        assertFalse(parsed.spokenText.contains("}"))
        assertFalse(parsed.spokenText.contains("[POSE:"))
        assertFalse(parsed.spokenText.contains("[MOOD:"))
    }

    @Test
    fun testToolCallExtractionFencedMarkdown() {
        val raw = """[POSE:FRONT][MOOD:NEUTRAL]
```json
{
  "tool": "search_youtube",
  "query": "Lismar - Cienes"
}
```
Apro subito YouTube e avvio la ricerca per Lismar - Cienes."""

        val parsed = KurisuResponseParser.parse(raw)
        assertEquals(KurisuPose.FRONT, parsed.pose)
        assertEquals(KurisuMood.NEUTRAL, parsed.mood)
        assertNotNull(parsed.toolCall)
        assertTrue(parsed.toolCall is ToolCall.SearchYouTube)
        val search = parsed.toolCall as ToolCall.SearchYouTube
        assertEquals("Lismar - Cienes", search.query)

        assertEquals("Apro subito YouTube e avvio la ricerca per Lismar - Cienes.", parsed.spokenText)
    }

    @Test
    fun testAsterisksStrippedFromSpokenText() {
        val raw = """[POSE:FRONT][MOOD:BLUSH] *arrossisce violentemente e si gira dall'altra parte* Non è assolutamente vero! *sospira*"""
        val parsed = KurisuResponseParser.parse(raw)

        assertEquals(KurisuPose.FRONT, parsed.pose)
        assertEquals(KurisuMood.BLUSH, parsed.mood)
        assertNull(parsed.toolCall)
        assertFalse("Spoken text must not contain asterisks", parsed.spokenText.contains("*"))
        assertEquals("Non è assolutamente vero!", parsed.spokenText)
    }

    @Test
    fun testPureConversationTurn() {
        val raw = """[POSE:CROSSED][MOOD:ANNOYED] Ti ho già detto mille volte che non c'è nessuna "Christina" nel mio nome! Sono Makise Kurisu."""
        val parsed = KurisuResponseParser.parse(raw)

        assertEquals(KurisuPose.CROSSED, parsed.pose)
        assertEquals(KurisuMood.ANNOYED, parsed.mood)
        assertNull(parsed.toolCall)
        assertEquals("""Ti ho già detto mille volte che non c'è nessuna "Christina" nel mio nome! Sono Makise Kurisu.""", parsed.spokenText)
    }

    @Test
    fun testTextWithoutPoseOrMoodTagsDefaultsToFrontNeutral() {
        val raw = "Questo è un testo più lungo di ventiquattro caratteri senza alcun tag iniziale."
        val parsed = KurisuResponseParser.parse(raw)

        assertEquals(KurisuPose.FRONT, parsed.pose)
        assertEquals(KurisuMood.NEUTRAL, parsed.mood)
        assertEquals(raw, parsed.spokenText)
    }

    @Test
    fun testSingleBacktickInlineToolCallCompletelyStripped() {
        val raw = """[POSE:FRONT][MOOD:THINKING] Un attimo, controllo subito. `{"tool": "get_device_status", "info": "battery"}` Ecco fatto."""
        val parsed = KurisuResponseParser.parse(raw)

        assertEquals(KurisuPose.FRONT, parsed.pose)
        assertEquals(KurisuMood.THINKING, parsed.mood)
        assertTrue(parsed.toolCall is ToolCall.GetDeviceStatus)
        assertEquals("battery", (parsed.toolCall as ToolCall.GetDeviceStatus).info)
        assertFalse(parsed.spokenText.contains("{"))
        assertFalse(parsed.spokenText.contains("}"))
        assertFalse(parsed.spokenText.contains("`"))
        assertFalse(parsed.spokenText.contains("get_device_status"))
        assertEquals("Un attimo, controllo subito. Ecco fatto.", parsed.spokenText)
    }

    @Test
    fun testBareNestedMultilineAndMultipleToolCallsCompletelyStripped() {
        val raw = """
            [POSE:CROSSED][MOOD:NEUTRAL]
            {"tool": "create_calendar_event", "params": {"title": "Riunione Lab", "date": "2026-12-06", "time": "19:25"}}
            Perfetto, preparo tutto. `{"tool": "toggle_flashlight", "state": true}`
            Controlla pure il risultato!
        """.trimIndent()
        val parsed = KurisuResponseParser.parse(raw)

        assertEquals(2, parsed.allToolCalls.size)
        assertTrue(parsed.allToolCalls[0] is ToolCall.AddCalendarEvent)
        val cal = parsed.allToolCalls[0] as ToolCall.AddCalendarEvent
        assertEquals("Riunione Lab", cal.title)
        assertEquals("2026-12-06", cal.date)
        assertEquals("19:25", cal.time)
        assertTrue(parsed.allToolCalls[1] is ToolCall.ToggleFlashlight)
        assertFalse(parsed.spokenText.contains("{"))
        assertFalse(parsed.spokenText.contains("}"))
        assertFalse(parsed.spokenText.contains("`"))
        assertFalse(parsed.spokenText.contains("toggle_flashlight"))
        assertEquals("Perfetto, preparo tutto. Controlla pure il risultato!", parsed.spokenText)
    }
}
