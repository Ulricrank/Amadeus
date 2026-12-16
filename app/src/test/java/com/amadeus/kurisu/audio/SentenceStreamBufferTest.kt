package com.amadeus.kurisu.audio

import com.amadeus.kurisu.core.audio.SentenceStreamBuffer
import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.tools.ToolCall
import org.junit.Assert.*
import org.junit.Test

class SentenceStreamBufferTest {

    @Test
    fun testStreamingSentenceSplittingAndDualPoseTags() {
        val detectedPairs = mutableListOf<Pair<KurisuPose, KurisuMood>>()
        val emittedSentences = mutableListOf<String>()

        val splitter = SentenceStreamBuffer(
            onPoseAndMood = { pose, mood -> detectedPairs.add(pose to mood) },
            onSentence = { emittedSentences.add(it) }
        )

        val chunks = listOf(
            "[POSE:", "CROSSED][MO", "OD:WINK] ",
            "Ovv", "io che avevo ", "ragione io", ".", " ",
            "Che cosa ", "ti aspettavi", "?", " ",
            "Non dubitare ", "mai più della scienza", "!"
        )

        chunks.forEach { splitter.appendToken(it) }
        val result = splitter.finish()

        assertEquals(KurisuPose.CROSSED, result.pose)
        assertEquals(KurisuMood.WINK, result.mood)
        assertEquals(listOf(KurisuPose.CROSSED to KurisuMood.WINK), detectedPairs)
        assertEquals(
            listOf(
                "Ovvio che avevo ragione io.",
                "Che cosa ti aspettavi?",
                "Non dubitare mai più della scienza!"
            ),
            emittedSentences
        )
        assertEquals(emittedSentences.joinToString(" "), result.spokenText)
    }

    @Test
    fun testCaseInsensitiveLegacyMoodTagAndNoTagFallback() {
        val pairs = mutableListOf<Pair<KurisuPose, KurisuMood>>()
        val splitter = SentenceStreamBuffer(onPoseAndMood = { p, m -> pairs.add(p to m) })
        listOf("[mood:", "smug] ", "Come volevasi dimostrare.").forEach { splitter.appendToken(it) }
        val res = splitter.finish()

        assertEquals(KurisuPose.CROSSED, res.pose)
        assertEquals(KurisuMood.WINK, res.mood)
        assertEquals(listOf(KurisuPose.CROSSED to KurisuMood.WINK), pairs)
        assertEquals("Come volevasi dimostrare.", res.spokenText)

        val fallbackPairs = mutableListOf<Pair<KurisuPose, KurisuMood>>()
        val noTagSplitter = SentenceStreamBuffer(onPoseAndMood = { p, m -> fallbackPairs.add(p to m) })
        noTagSplitter.appendToken("Risposta diretta senza tag.")
        val noTagRes = noTagSplitter.finish()
        assertEquals(KurisuPose.FRONT, noTagRes.pose)
        assertEquals(KurisuMood.NEUTRAL, noTagRes.mood)
        assertEquals(listOf(KurisuPose.FRONT to KurisuMood.NEUTRAL), fallbackPairs)
    }

    @Test
    fun testPreservesDecimalsEllipsisAndMultiPunctuation() {
        val sentences = mutableListOf<String>()
        val splitter = SentenceStreamBuffer(onSentence = { sentences.add(it) })

        val full = "[POSE:CROSSED][MOOD:THINKING] La carica è al 42.5% circa... Davvero?! Allora sbrighiamoci."
        full.forEach { ch -> splitter.appendToken(ch.toString()) }
        splitter.finish()

        assertEquals(
            listOf(
                "La carica è al 42.5% circa...",
                "Davvero?!",
                "Allora sbrighiamoci."
            ),
            sentences
        )
    }

    @Test
    fun testExtractsInlineJsonToolWithoutLeakingToTts() {
        var detectedTool: ToolCall? = null
        val sentences = mutableListOf<String>()

        val splitter = SentenceStreamBuffer(
            onToolCall = { detectedTool = it },
            onSentence = { sentences.add(it) }
        )

        val chunks = listOf(
            "[POSE:FRONT][MOOD:NEUTRAL] ",
            "{\"tool\": \"set_timer\", ",
            "\"seconds\": 180, ",
            "\"label\": \"Ramen\"} ",
            "Timer impostato subito. ",
            "Buon appetito."
        )
        chunks.forEach { splitter.appendToken(it) }
        val res = splitter.finish()

        assertNotNull(detectedTool)
        assertTrue(detectedTool is ToolCall.SetTimer)
        assertEquals(180, (detectedTool as ToolCall.SetTimer).seconds)
        assertEquals(2, sentences.size)
        assertFalse(sentences.any { it.contains("{") || it.contains("set_timer") })
        assertEquals("Timer impostato subito. Buon appetito.", res.spokenText)
    }

    @Test
    fun testStripsFencedMarkdownToolAndAsterisks() {
        var tool: ToolCall? = null
        val sentences = mutableListOf<String>()

        val splitter = SentenceStreamBuffer(
            onToolCall = { tool = it },
            onSentence = { sentences.add(it) }
        )

        val tokens = listOf(
            "[pose:front][mood:blush]\n",
            "```json\n",
            "{\"tool\": \"search_youtube\", \"query\": \"Steins Gate OST\"}\n",
            "```\n",
            "*arrossisce leggermente* ",
            "Apro subito YouTube! *guarda altrove* Tieni gli occhi sulla strada."
        )
        tokens.forEach { splitter.appendToken(it) }
        val res = splitter.finish()

        assertTrue(tool is ToolCall.SearchYouTube)
        assertEquals("Steins Gate OST", (tool as ToolCall.SearchYouTube).query)
        assertEquals(listOf("Apro subito YouTube!", "Tieni gli occhi sulla strada."), sentences)
        assertFalse(res.spokenText.contains("*"))
        assertFalse(res.spokenText.contains("arrossisce"))
    }

    @Test
    fun testTwentyFourCharFallbackEmitsFrontNeutralAndStreamsSubtitlesImmediately() {
        val pairs = mutableListOf<Pair<KurisuPose, KurisuMood>>()
        val partials = mutableListOf<String>()
        val sentences = mutableListOf<String>()

        val splitter = SentenceStreamBuffer(
            onPoseAndMood = { pose, mood -> pairs.add(pose to mood) },
            onStreamingText = { partials.add(it) },
            onSentence = { sentences.add(it) }
        )

        // Case 1: Plain text without tags and without terminating punctuation yet
        splitter.appendToken("Risposta diretta senza ")
        splitter.appendToken("alcun tag ancora")

        assertEquals(listOf(KurisuPose.FRONT to KurisuMood.NEUTRAL), pairs)
        assertTrue("Partial streaming text must appear immediately without waiting for punctuation", partials.isNotEmpty())
        assertEquals("Risposta diretta senza alcun tag ancora", partials.last())
        assertTrue(sentences.isEmpty())

        splitter.finish()

        // Case 2: Unclosed '[' exceeding 24 characters triggers immediate FRONT + NEUTRAL fallback & streaming
        val unclosedPairs = mutableListOf<Pair<KurisuPose, KurisuMood>>()
        val unclosedPartials = mutableListOf<String>()
        val unclosedSplitter = SentenceStreamBuffer(
            onPoseAndMood = { pose, mood -> unclosedPairs.add(pose to mood) },
            onStreamingText = { unclosedPartials.add(it) }
        )

        unclosedSplitter.appendToken("[Nota lunga senza tag di chiusura valida ")
        assertEquals(listOf(KurisuPose.FRONT to KurisuMood.NEUTRAL), unclosedPairs)
        assertTrue("Fallback after 24 chars must stream buffered text immediately", unclosedPartials.isNotEmpty())
    }

    @Test
    fun testSingleBacktickToolCallStreamsZeroJsonCharacters() {
        val tools = mutableListOf<ToolCall>()
        val partials = mutableListOf<String>()
        val sentences = mutableListOf<String>()

        val splitter = SentenceStreamBuffer(
            onToolCall = { tools.add(it) },
            onStreamingText = { partials.add(it) },
            onSentence = { sentences.add(it) }
        )

        val rawStream = """[POSE:FRONT][MOOD:NEUTRAL] Controllo: `{"tool": "get_device_status", "info": "battery"}` Fatto!"""
        rawStream.chunked(2).forEach { splitter.appendToken(it) }
        val res = splitter.finish()

        assertEquals(1, tools.size)
        assertTrue(tools.first() is ToolCall.GetDeviceStatus)
        assertEquals("battery", (tools.first() as ToolCall.GetDeviceStatus).info)
        for (p in partials) {
            assertFalse("Streaming partial leaked JSON brace: $p", p.contains("{") || p.contains("}"))
            assertFalse("Streaming partial leaked backtick: $p", p.contains("`"))
            assertFalse("Streaming partial leaked tool name: $p", p.contains("get_device_status"))
        }
        for (s in sentences) {
            assertFalse("Sentence leaked JSON/backtick: $s", s.contains("{") || s.contains("}") || s.contains("`"))
        }
        assertEquals("Controllo: Fatto!", res.spokenText)
    }

    @Test
    fun testMidSentenceBareToolCallHoldsBufferWithoutLeaking() {
        val tools = mutableListOf<ToolCall>()
        val partials = mutableListOf<String>()
        val sentences = mutableListOf<String>()

        val splitter = SentenceStreamBuffer(
            onToolCall = { tools.add(it) },
            onStreamingText = { partials.add(it) },
            onSentence = { sentences.add(it) }
        )

        val chunks = listOf(
            "[POSE:CROSSED][MOOD:SMUG] Ok ",
            "{",
            "\"tool\": \"toggle_flashlight\", ",
            "\"params\": {\"state\": true}",
            "}",
            " accesa."
        )
        chunks.forEach { splitter.appendToken(it) }
        val res = splitter.finish()

        assertEquals(1, tools.size)
        assertTrue(tools.first() is ToolCall.ToggleFlashlight)
        assertTrue((tools.first() as ToolCall.ToggleFlashlight).state)
        assertTrue(partials.none { it.contains("{") || it.contains("}") || it.contains("toggle_flashlight") })
        assertTrue(sentences.none { it.contains("{") || it.contains("}") || it.contains("toggle_flashlight") })
        assertEquals("Ok accesa.", res.spokenText)
    }

    @Test
    fun testRegularTextInCurlyBracesNotContainingToolPassesThrough() {
        val tools = mutableListOf<ToolCall>()
        val splitter = SentenceStreamBuffer(
            onToolCall = { tools.add(it) }
        )

        val text = "[POSE:FRONT][MOOD:NEUTRAL] Esempio {Okabe} confermato."
        text.chunked(3).forEach { splitter.appendToken(it) }
        val res = splitter.finish()

        assertTrue(tools.isEmpty())
        assertEquals("Esempio {Okabe} confermato.", res.spokenText)
    }

    @Test
    fun testIrregularSplitTagsAndLeadingWordsAreNeverEaten() {
        // Case 1: Split tag + TSUNDERE mood + "Aspetta...! ..."
        val partials1 = mutableListOf<String>()
        val sentences1 = mutableListOf<String>()
        val sb1 = SentenceStreamBuffer(
            onStreamingText = { partials1.add(it) },
            onSentence = { sentences1.add(it) }
        )
        listOf("[POSE:FR", "ONT][MOOD:TSUNDERE] Aspetta", "...! Non ci provare nemmeno.")
            .forEach { sb1.appendToken(it) }
        val res1 = sb1.finish()

        assertEquals("Aspetta...! Non ci provare nemmeno.", res1.spokenText)
        assertEquals(listOf("Aspetta...!", "Non ci provare nemmeno."), sentences1)
        assertTrue("Streaming must start right at 'A' of 'Aspetta'", partials1.first().startsWith("A"))

        // Case 2: Same chunk [POSE:FRONT][MOOD:ANNOYED] + text
        val sb2 = SentenceStreamBuffer()
        sb2.appendToken("[POSE:FRONT][MOOD:ANNOYED] Aspetta, cosa stai dicendo?")
        val res2 = sb2.finish()
        assertEquals("Aspetta, cosa stai dicendo?", res2.spokenText)

        // Case 3: Split tag + split first word
        val sentences3 = mutableListOf<String>()
        val pairs3 = mutableListOf<Pair<KurisuPose, KurisuMood>>()
        val sb3 = SentenceStreamBuffer(
            onPoseAndMood = { p, m -> pairs3.add(p to m) },
            onSentence = { sentences3.add(it) }
        )
        listOf("[POSE:FR", "ONT][MOOD:HAPPY] Ci", "ao!").forEach { sb3.appendToken(it) }
        val res3 = sb3.finish()

        assertEquals(listOf(KurisuPose.FRONT to KurisuMood.HAPPY), pairs3)
        assertEquals("Ciao!", res3.spokenText)
        assertEquals(listOf("Ciao!"), sentences3)
    }

    @Test
    fun testNeverSplitsEllipsisOrCompoundPunctuationAndSkipsPunctuationOnlyTtsChunks() {
        val sentences = mutableListOf<String>()
        val sb = SentenceStreamBuffer(onSentence = { sentences.add(it) })

        val msg = "[POSE:CROSSED][MOOD:ANNOYED] Aspetta...! Davvero…? Basta?! Sì... ..! ..."
        msg.forEach { ch -> sb.appendToken(ch.toString()) }
        val res = sb.finish()

        assertTrue(res.spokenText.contains("Aspetta...!"))
        assertTrue(res.spokenText.contains("Davvero…?"))
        assertTrue(res.spokenText.contains("Basta?!"))
        assertTrue(sentences.contains("Aspetta...!"))
        assertTrue(sentences.contains("Davvero…?"))
        assertTrue(sentences.contains("Basta?!"))
        assertTrue(
            "No punctuation-only fragment may ever be sent to TTS: $sentences",
            sentences.all { s -> s.any { it.isLetterOrDigit() } }
        )
        assertFalse(sentences.contains("..!"))
        assertFalse(sentences.contains("!"))
        assertFalse(sentences.contains("..."))
    }

    @Test
    fun testMarkdownBoldAndBulletsNeverEatWords() {
        val sb = SentenceStreamBuffer()
        sb.appendToken("[POSE:FRONT][MOOD:SERIOUS] **Aspetta**, ascolta:\n* Primo punto\n* Secondo punto.")
        val res = sb.finish()

        assertTrue(res.spokenText.startsWith("Aspetta,"))
        assertTrue(res.spokenText.contains("Primo punto"))
        assertTrue(res.spokenText.contains("Secondo punto."))
    }
}
