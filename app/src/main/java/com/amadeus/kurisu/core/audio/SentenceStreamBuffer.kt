package com.amadeus.kurisu.core.audio

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.llm.KurisuResponseParser
import com.amadeus.kurisu.core.llm.ParsedKurisuResponse
import com.amadeus.kurisu.core.tools.ToolCall
import org.json.JSONObject

/**
 * Incremental streaming splitter connected to LLM token streams.
 *
 * Responsibilities:
 * 1. Detects `[POSE:FRONT|CROSSED][MOOD:...]` (or standalone `[MOOD:...]`) in real time
 *    case-insensitively and notifies [onPoseAndMood] / [onMood].
 * 2. Holds ANY potential tool JSON block (`{...}`, `` `{"tool":...}` ``, or ```` ```json ... ``` ````)
 *    at ANY position (start, middle, or end of output) until balanced brace/backtick closure,
 *    emitting [onToolCall] without EVER leaking even a single JSON character to subtitles, TTS, or DB.
 * 3. Strips roleplay asterisks (`*sospira*`) and control tags from spoken text & subtitles.
 * 4. Emits each completed sentence as soon as `.`, `?`, or `!` ends a clause (~1s perceived latency)
 *    while avoiding false splits on numbers (`42.5`) or multi-punctuation (`?!`, `...`).
 */
class SentenceStreamBuffer(
    private val onPoseAndMood: (KurisuPose, KurisuMood) -> Unit = { _, _ -> },
    private val onMood: (KurisuMood) -> Unit = {},
    private val onToolCall: (ToolCall) -> Unit = {},
    private val onSentence: (String) -> Unit = {},
    private val onStreamingText: (String) -> Unit = {}
) {
    private enum class Phase {
        WAIT_CONTROL_TAGS,
        STREAMING_SPOKEN,
        CANDIDATE_BACKTICK,
        IN_TRIPLE_FENCE,
        IN_BARE_JSON,
        IN_BACKTICK_JSON,
        WAIT_BACKTICK_CLOSE
    }

    private var phase = Phase.WAIT_CONTROL_TAGS
    private val prefixBuf = StringBuilder()
    private val toolCandidateBuf = StringBuilder()
    private val spokenBuf = StringBuilder()
    private val fullRawBuf = StringBuilder()

    // Control tag tracking
    private var hasSeenPoseTag = false
    private var hasSeenMoodTag = false
    private var hasEmittedControlTags = false
    private var waitTagCharCount = 0
    private var detectedPose: KurisuPose = KurisuPose.FRONT
    private var detectedMood: KurisuMood = KurisuMood.NEUTRAL
    private var lastStreamingPreview = ""

    // JSON brace tracking
    private var jsonBraceDepth = 0
    private var jsonInString = false
    private var jsonEscaped = false

    // Asterisk action suppression
    private var insideAsterisk = false
    private val asteriskBuf = StringBuilder()

    private var detectedToolCall: ToolCall? = null
    private val detectedToolCalls = mutableListOf<ToolCall>()
    private val emittedSentences = mutableListOf<String>()

    companion object {
        private val POSE_TAG_REGEX = KurisuResponseParser.POSE_REGEX
        private val MOOD_TAG_REGEX = KurisuResponseParser.MOOD_REGEX
        private val STRAY_TAG_REGEX = Regex("""\[(?:POSE|MOOD)\s*:[^\]]*\]""", RegexOption.IGNORE_CASE)
        private const val MAX_ASTERISK_SPAN = 120
        private const val MAX_TOOL_BUFFER_CHARS = 4096
        const val FALLBACK_CONTROL_TAG_CHAR_LIMIT = 24
    }

    fun appendToken(chunk: String) {
        if (chunk.isEmpty()) return
        fullRawBuf.append(chunk)

        for (ch in chunk) {
            processChar(ch)
        }
    }

    private fun emitControlTagsOnce() {
        if (!hasEmittedControlTags) {
            hasEmittedControlTags = true
            onPoseAndMood(detectedPose, detectedMood)
            onMood(detectedMood)
        }
    }

    private fun processChar(ch: Char) {
        when (phase) {
            Phase.WAIT_CONTROL_TAGS -> handleWaitControlTags(ch)
            Phase.STREAMING_SPOKEN -> handleStreamingSpoken(ch)
            Phase.CANDIDATE_BACKTICK -> handleCandidateBacktick(ch)
            Phase.IN_TRIPLE_FENCE -> handleTripleFence(ch)
            Phase.IN_BARE_JSON -> handleBareJson(ch)
            Phase.IN_BACKTICK_JSON -> handleBacktickJson(ch)
            Phase.WAIT_BACKTICK_CLOSE -> handleWaitBacktickClose(ch)
        }
    }

    private fun handleWaitControlTags(ch: Char) {
        waitTagCharCount++
        if (prefixBuf.isEmpty() && ch.isWhitespace()) {
            if (waitTagCharCount >= FALLBACK_CONTROL_TAG_CHAR_LIMIT) {
                fallbackControlTagsAndAdvance()
            }
            return
        }
        prefixBuf.append(ch)
        val str = prefixBuf.toString()

        if (!str.startsWith("[")) {
            fallbackControlTagsAndAdvance()
            return
        }

        if (ch == ']') {
            val poseMatch = POSE_TAG_REGEX.matchEntire(str)
            val moodMatch = MOOD_TAG_REGEX.matchEntire(str)
            when {
                poseMatch != null -> {
                    hasSeenPoseTag = true
                    detectedPose = KurisuPose.fromTag(poseMatch.groupValues[1])
                    prefixBuf.clear()
                    waitTagCharCount = 0
                    if (hasSeenMoodTag) {
                        emitControlTagsOnce()
                        phase = Phase.STREAMING_SPOKEN
                    }
                }
                moodMatch != null -> {
                    hasSeenMoodTag = true
                    val rawTag = moodMatch.groupValues[1]
                    detectedMood = KurisuMood.fromTag(rawTag)
                    if (!hasSeenPoseTag) {
                        KurisuMood.defaultPoseForLegacyTag(rawTag)?.let {
                            detectedPose = it
                        }
                    }
                    prefixBuf.clear()
                    waitTagCharCount = 0
                    if (hasSeenPoseTag) {
                        emitControlTagsOnce()
                        phase = Phase.STREAMING_SPOKEN
                    }
                }
                else -> fallbackControlTagsAndAdvance()
            }
            return
        }

        val isKnownHeaderStart = str.startsWith("[POSE:", ignoreCase = true) ||
            str.startsWith("[MOOD:", ignoreCase = true)
        val effectiveLimit = if (isKnownHeaderStart) 48 else FALLBACK_CONTROL_TAG_CHAR_LIMIT
        if (prefixBuf.length >= effectiveLimit ||
            waitTagCharCount >= effectiveLimit
        ) {
            if (!hasSeenPoseTag && !hasSeenMoodTag) {
                detectedPose = KurisuPose.FRONT
                detectedMood = KurisuMood.NEUTRAL
            }
            fallbackControlTagsAndAdvance()
        }
    }

    private fun handleStreamingSpoken(ch: Char) {
        when (ch) {
            '`' -> {
                toolCandidateBuf.clear()
                toolCandidateBuf.append(ch)
                phase = Phase.CANDIDATE_BACKTICK
            }
            '{' -> {
                toolCandidateBuf.clear()
                toolCandidateBuf.append(ch)
                jsonBraceDepth = 1
                jsonInString = false
                jsonEscaped = false
                phase = Phase.IN_BARE_JSON
            }
            else -> appendSpokenChar(ch)
        }
    }

    private fun handleCandidateBacktick(ch: Char) {
        val current = toolCandidateBuf.toString()
        if (ch == '`' && current.all { it == '`' } && current.length < 3) {
            toolCandidateBuf.append(ch)
            if (toolCandidateBuf.length == 3) {
                phase = Phase.IN_TRIPLE_FENCE
            }
            return
        }

        if (ch == '{' && current.trim() in setOf("`", "``")) {
            toolCandidateBuf.append(ch)
            jsonBraceDepth = 1
            jsonInString = false
            jsonEscaped = false
            phase = Phase.IN_BACKTICK_JSON
            return
        }

        if (ch.isWhitespace() && current.startsWith("`") && toolCandidateBuf.length < 8) {
            toolCandidateBuf.append(ch)
            return
        }

        // Not a JSON tool fence or `{` wrapper: flush buffered text cleanly
        flushCandidateBufferAsSpoken()
        phase = Phase.STREAMING_SPOKEN
        processChar(ch)
    }

    private fun handleTripleFence(ch: Char) {
        toolCandidateBuf.append(ch)
        val str = toolCandidateBuf.toString()
        if (str.endsWith("```") && str.length >= 6) {
            val inner = str.removePrefix("```")
                .removeSuffix("```")
                .trim()
            val strippedHeader = if (inner.startsWith("json", ignoreCase = true) &&
                inner.length > 4 && inner[4].isWhitespace()
            ) {
                inner.substring(4).trim()
            } else {
                inner
            }
            val parsedAny = extractToolsFromChunk(strippedHeader)
            if (parsedAny || KurisuResponseParser.hasToolField(strippedHeader)) {
                // Entire fenced tool block is suppressed cleanly
                toolCandidateBuf.clear()
            } else {
                // Non-tool markdown block: emit inner text cleanly without fences
                toolCandidateBuf.clear()
                strippedHeader.forEach { appendSpokenChar(it) }
            }
            phase = Phase.STREAMING_SPOKEN
            return
        }

        if (toolCandidateBuf.length > MAX_TOOL_BUFFER_CHARS &&
            !toolCandidateBuf.contains("\"tool\"")
        ) {
            flushCandidateBufferAsSpoken()
            phase = Phase.STREAMING_SPOKEN
        }
    }

    private fun handleBareJson(ch: Char) {
        toolCandidateBuf.append(ch)
        updateJsonState(ch)
        if (!jsonInString && jsonBraceDepth == 0) {
            val candidate = toolCandidateBuf.toString()
            if (KurisuResponseParser.hasToolField(candidate)) {
                tryParseToolJson(candidate)
                toolCandidateBuf.clear()
            } else {
                flushCandidateBufferAsSpoken()
            }
            phase = Phase.STREAMING_SPOKEN
            return
        }
        if (toolCandidateBuf.length > MAX_TOOL_BUFFER_CHARS &&
            !toolCandidateBuf.contains("\"tool\"")
        ) {
            flushCandidateBufferAsSpoken()
            phase = Phase.STREAMING_SPOKEN
        }
    }

    private fun handleBacktickJson(ch: Char) {
        toolCandidateBuf.append(ch)
        updateJsonState(ch)
        if (!jsonInString && jsonBraceDepth == 0) {
            phase = Phase.WAIT_BACKTICK_CLOSE
            return
        }
        if (toolCandidateBuf.length > MAX_TOOL_BUFFER_CHARS &&
            !toolCandidateBuf.contains("\"tool\"")
        ) {
            flushCandidateBufferAsSpoken()
            phase = Phase.STREAMING_SPOKEN
        }
    }

    private fun handleWaitBacktickClose(ch: Char) {
        if (ch == '`') {
            val full = toolCandidateBuf.toString()
            val jsonStart = full.indexOf('{')
            val jsonEnd = full.lastIndexOf('}')
            val jsonPart = if (jsonStart in 0 until jsonEnd) full.substring(jsonStart, jsonEnd + 1) else full
            if (KurisuResponseParser.hasToolField(jsonPart)) {
                tryParseToolJson(jsonPart)
                toolCandidateBuf.clear()
            } else {
                toolCandidateBuf.append(ch)
                flushCandidateBufferAsSpoken()
            }
            phase = Phase.STREAMING_SPOKEN
            return
        }

        if ((ch == ' ' || ch == '\t') && toolCandidateBuf.length < MAX_TOOL_BUFFER_CHARS) {
            toolCandidateBuf.append(ch)
            return
        }

        // Non-backtick char after `}`: resolve buffered candidate and re-process `ch`
        val full = toolCandidateBuf.toString()
        val jsonStart = full.indexOf('{')
        val jsonEnd = full.lastIndexOf('}')
        val jsonPart = if (jsonStart in 0 until jsonEnd) full.substring(jsonStart, jsonEnd + 1) else full
        if (KurisuResponseParser.hasToolField(jsonPart)) {
            tryParseToolJson(jsonPart)
            toolCandidateBuf.clear()
        } else {
            flushCandidateBufferAsSpoken()
        }
        phase = Phase.STREAMING_SPOKEN
        processChar(ch)
    }

    private fun updateJsonState(ch: Char) {
        if (jsonEscaped) {
            jsonEscaped = false
            return
        }
        if (ch == '\\' && jsonInString) {
            jsonEscaped = true
            return
        }
        if (ch == '"') {
            jsonInString = !jsonInString
            return
        }
        if (!jsonInString) {
            if (ch == '{') jsonBraceDepth++
            else if (ch == '}') jsonBraceDepth--
        }
    }

    private fun extractToolsFromChunk(text: String): Boolean {
        var found = false
        var idx = 0
        while (idx < text.length) {
            if (text[idx] == '{') {
                val end = KurisuResponseParser.findBalancedJsonEnd(text, idx)
                if (end > idx) {
                    val candidate = text.substring(idx, end + 1)
                    if (KurisuResponseParser.hasToolField(candidate)) {
                        found = true
                        tryParseToolJson(candidate)
                    }
                    idx = end + 1
                    continue
                }
            }
            idx++
        }
        return found
    }

    private fun flushCandidateBufferAsSpoken() {
        val text = toolCandidateBuf.toString()
        toolCandidateBuf.clear()
        text.forEach { appendSpokenChar(it) }
    }

    private fun tryParseToolJson(jsonStr: String) {
        try {
            val obj = JSONObject(jsonStr.trim())
            val tool = ToolCall.fromJsonObject(obj)
            if (tool != null) {
                if (detectedToolCall == null) {
                    detectedToolCall = tool
                }
                detectedToolCalls.add(tool)
                onToolCall(tool)
            }
        } catch (_: Exception) {
            // Malformed tool block suppressed safely
        }
    }

    private fun appendSpokenChar(ch: Char) {
        if (ch == '*') {
            if (!insideAsterisk) {
                insideAsterisk = true
                asteriskBuf.clear()
            } else {
                insideAsterisk = false
                asteriskBuf.clear()
            }
            return
        }

        if (insideAsterisk) {
            // Do not swallow Markdown bullet items (`* testo...`) or multiline unclosed `*`
            if ((asteriskBuf.isEmpty() && (ch == ' ' || ch == '\t')) || ch == '\n' || ch == '\r') {
                insideAsterisk = false
                val recovered = asteriskBuf.toString()
                asteriskBuf.clear()
                recovered.forEach { appendFilteredChar(it) }
                appendFilteredChar(ch)
                return
            }
            asteriskBuf.append(ch)
            if (asteriskBuf.length > MAX_ASTERISK_SPAN) {
                insideAsterisk = false
                val recovered = asteriskBuf.toString()
                asteriskBuf.clear()
                recovered.forEach { appendFilteredChar(it) }
            }
            return
        }

        appendFilteredChar(ch)
    }

    private fun fallbackControlTagsAndAdvance() {
        emitControlTagsOnce()
        phase = Phase.STREAMING_SPOKEN
        val carry = prefixBuf.toString()
        prefixBuf.clear()
        carry.forEach { processChar(it) }
    }

    private fun appendFilteredChar(ch: Char) {
        if (shouldSplitBeforeChar(ch)) {
            flushCurrentSpokenSentence()
        }

        var appended = false
        if (ch == '\n' || ch == '\r') {
            if (spokenBuf.isNotEmpty() && !spokenBuf.last().isWhitespace()) {
                spokenBuf.append(' ')
                appended = true
            }
        } else {
            if (ch == ' ' && (spokenBuf.isEmpty() || spokenBuf.last() == ' ')) {
                return
            }
            spokenBuf.append(ch)
            appended = true
        }

        if (appended) {
            emitStreamingPreview()
        }
    }

    private fun emitStreamingPreview() {
        val current = STRAY_TAG_REGEX.replace(spokenBuf.toString(), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        val combined = when {
            emittedSentences.isEmpty() -> current
            current.isEmpty() -> emittedSentences.joinToString(" ")
            else -> emittedSentences.joinToString(" ") + " " + current
        }
        if (combined.isNotEmpty() && combined != lastStreamingPreview) {
            lastStreamingPreview = combined
            onStreamingText(combined)
        }
    }

    private fun shouldSplitBeforeChar(nextChar: Char): Boolean {
        if (spokenBuf.isEmpty()) return false
        val last = spokenBuf.last()

        val terminatorIndex = when {
            last == '.' || last == '?' || last == '!' || last == '…' -> spokenBuf.length - 1
            (last == '"' || last == '»' || last == ')' || last == '”' || last == '’') && spokenBuf.length >= 2 &&
                spokenBuf[spokenBuf.length - 2].let { it == '.' || it == '?' || it == '!' || it == '…' } ->
                spokenBuf.length - 2
            else -> -1
        }
        if (terminatorIndex < 0) return false

        // Never split mid-ellipsis (`...`, `…`) or compound punctuation (`...!`, `...?`, `?!`, `!?`)
        if (nextChar == '.' || nextChar == '?' || nextChar == '!' || nextChar == '…') return false
        if (nextChar == '"' || nextChar == '»' || nextChar == ')' || nextChar == '”' || nextChar == '’') return false
        if (spokenBuf[terminatorIndex] == '.' && nextChar.isDigit()) return false

        // Never split off punctuation-only fragments without any alphanumeric word
        if (!spokenBuf.any { it.isLetterOrDigit() }) return false

        return nextChar.isWhitespace() || nextChar.isLetter()
    }

    private fun flushCurrentSpokenSentence() {
        val raw = spokenBuf.toString()
        spokenBuf.clear()
        val sentence = STRAY_TAG_REGEX.replace(raw, "").replace(Regex("""\s{2,}"""), " ").trim()
        if (sentence.isNotBlank()) {
            if (sentence.any { it.isLetterOrDigit() }) {
                emittedSentences.add(sentence)
                onSentence(sentence)
            } else if (emittedSentences.isNotEmpty()) {
                val lastIdx = emittedSentences.lastIndex
                emittedSentences[lastIdx] = emittedSentences[lastIdx] + sentence
            }
        }
    }

    /**
     * Flushes any trailing un-terminated speech tokens and returns the consolidated parse result.
     */
    fun finish(): ParsedKurisuResponse {
        if (insideAsterisk && asteriskBuf.isNotEmpty()) {
            insideAsterisk = false
            val rem = asteriskBuf.toString()
            asteriskBuf.clear()
            rem.forEach { appendFilteredChar(it) }
        }
        if (phase == Phase.WAIT_CONTROL_TAGS) {
            emitControlTagsOnce()
            val rem = prefixBuf.toString()
            prefixBuf.clear()
            phase = Phase.STREAMING_SPOKEN
            rem.forEach { processChar(it) }
        }

        if (toolCandidateBuf.isNotEmpty()) {
            val rem = toolCandidateBuf.toString()
            toolCandidateBuf.clear()
            val jsonStart = rem.indexOf('{')
            val jsonEnd = rem.lastIndexOf('}')
            val innerJson = if (jsonStart in 0 until jsonEnd) rem.substring(jsonStart, jsonEnd + 1) else rem
            if (KurisuResponseParser.hasToolField(innerJson) || rem.contains("\"tool\"")) {
                if (jsonStart in 0 until jsonEnd) {
                    tryParseToolJson(innerJson)
                }
            } else {
                rem.forEach { appendSpokenChar(it) }
            }
            phase = Phase.STREAMING_SPOKEN
        }

        flushCurrentSpokenSentence()

        val fullParsed = KurisuResponseParser.parse(fullRawBuf.toString())
        val spokenConsolidated = if (emittedSentences.isNotEmpty()) {
            emittedSentences.joinToString(" ")
        } else {
            fullParsed.spokenText
        }

        val finalMood = if (hasSeenMoodTag) detectedMood else fullParsed.mood
        val finalPose = if (hasSeenPoseTag || hasSeenMoodTag) detectedPose else fullParsed.pose

        return ParsedKurisuResponse(
            mood = finalMood,
            toolCall = detectedToolCall ?: fullParsed.toolCall,
            spokenText = spokenConsolidated,
            rawText = fullRawBuf.toString().trim(),
            pose = finalPose,
            allToolCalls = if (detectedToolCalls.isNotEmpty()) detectedToolCalls.toList() else fullParsed.allToolCalls
        )
    }

    fun getEmittedSentences(): List<String> = emittedSentences.toList()
}
