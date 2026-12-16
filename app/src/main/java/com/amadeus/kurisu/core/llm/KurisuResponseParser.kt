package com.amadeus.kurisu.core.llm

import com.amadeus.kurisu.core.tools.ToolCall
import org.json.JSONObject

enum class KurisuPose {
    FRONT,
    CROSSED;

    companion object {
        fun fromTag(tag: String?): KurisuPose {
            if (tag.isNullOrBlank()) return FRONT
            return when (tag.trim().uppercase()) {
                "CROSSED", "ARMS_CROSSED", "BRACCIA_CONSERTE" -> CROSSED
                else -> FRONT
            }
        }
    }
}

enum class KurisuMood {
    NEUTRAL,
    CURIOUS,
    THINKING,
    HAPPY,
    WINK,
    BLUSH,
    ANGRY,
    ANNOYED,
    DEADPAN,
    SERIOUS,
    TIRED,
    SAD;

    companion object {
        fun fromTag(tag: String?): KurisuMood {
            if (tag.isNullOrBlank()) return NEUTRAL
            val upper = tag.trim().uppercase()
            return when {
                upper == "NEUTRAL" -> NEUTRAL
                upper == "CURIOUS" || upper.contains("SURPRISED") -> CURIOUS
                upper == "THINKING" -> THINKING
                upper == "HAPPY" -> HAPPY
                upper == "WINK" || upper.contains("SMUG") -> WINK
                upper == "BLUSH" -> BLUSH
                upper == "ANGRY" -> ANGRY
                upper == "ANNOYED" -> ANNOYED
                upper == "DEADPAN" -> DEADPAN
                upper == "SERIOUS" -> SERIOUS
                upper == "TIRED" -> TIRED
                upper == "SAD" -> SAD
                else -> NEUTRAL
            }
        }

        /**
         * For backward compatibility with Beta 0.1 prompts/logs:
         * `SMUG` without an explicit [POSE:...] tag implies `CROSSED` pose.
         */
        fun defaultPoseForLegacyTag(tag: String?): KurisuPose? {
            if (tag.isNullOrBlank()) return null
            val upper = tag.trim().uppercase()
            return if (upper.contains("SMUG")) KurisuPose.CROSSED else null
        }
    }
}

data class ParsedKurisuResponse(
    val mood: KurisuMood,
    val toolCall: ToolCall?,
    val spokenText: String,
    val rawText: String,
    val pose: KurisuPose = KurisuPose.FRONT,
    val allToolCalls: List<ToolCall> = listOfNotNull(toolCall)
)

/**
 * Robust parser for Makise Kurisu LLM responses:
 * 1. Extracts optional `[POSE:FRONT|CROSSED]` and `[MOOD:...]` tags (case-insensitive, with Beta 0.1 legacy fallback).
 * 2. Scans balanced JSON tool blocks (`{"tool": ...}`) in ANY position (start, middle, end), supporting:
 *    - bare inline/multi-line JSON with nested braces
 *    - inline single-backtick wrapped JSON (`` `{"tool": ...}` ``)
 *    - triple-backtick fenced blocks (```` ```json ... ``` ````)
 * 3. Strips ALL `[POSE:...]`, `[MOOD:...]`, tool JSON blocks, backticks around tool JSON, and `*asterisks*`
 *    so subtitles, TTS, and SQLCipher chat history never leak protocol or tool markup.
 */
object KurisuResponseParser {

    val POSE_REGEX = Regex("""\[POSE\s*:\s*([A-Z0-9_\-]+)\]""", RegexOption.IGNORE_CASE)
    val MOOD_REGEX = Regex("""\[MOOD\s*:\s*([A-Z0-9_\-]+)\]""", RegexOption.IGNORE_CASE)
    private val ANY_CONTROL_TAG_REGEX = Regex("""\[(?:POSE|MOOD)\s*:[^\]]*\]""", RegexOption.IGNORE_CASE)
    private val TOOL_KEY_REGEX = Regex(""""tool"\s*:""")
    private val MARKDOWN_BOLD_REGEX = Regex("""\*\*([^*\n]+)\*\*""")
    private val ASTERISK_ACTION_REGEX = Regex("""\*[^*\n]+\*|\*""")

    fun containsControlOrToolMarkup(raw: String): Boolean {
        if (raw.isBlank()) return false
        return ANY_CONTROL_TAG_REGEX.containsMatchIn(raw) || TOOL_KEY_REGEX.containsMatchIn(raw)
    }

    internal fun hasToolField(jsonCandidate: String): Boolean {
        if (!TOOL_KEY_REGEX.containsMatchIn(jsonCandidate)) return false
        return runCatching { JSONObject(jsonCandidate.trim()).has("tool") }.getOrDefault(true)
    }

    internal fun findBalancedJsonEnd(source: String, openBraceIndex: Int): Int {
        if (openBraceIndex !in source.indices || source[openBraceIndex] != '{') return -1
        var depth = 0
        var inString = false
        var escaped = false
        for (idx in openBraceIndex until source.length) {
            val ch = source[idx]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') {
                    depth++
                } else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return idx
                    }
                }
            }
        }
        return -1
    }

    private fun extractAndStripToolBlocks(input: String): Pair<List<ToolCall>, String> {
        val extracted = mutableListOf<ToolCall>()
        val out = StringBuilder(input.length)
        var i = 0

        while (i < input.length) {
            // 1. Triple-backtick fenced code block ```...```
            if (input.startsWith("```", i)) {
                val closeFence = input.indexOf("```", startIndex = i + 3)
                if (closeFence >= 0) {
                    val inner = input.substring(i + 3, closeFence)
                    val toolsInFence = extractToolsInsideText(inner)
                    if (toolsInFence.isNotEmpty() || TOOL_KEY_REGEX.containsMatchIn(inner)) {
                        extracted.addAll(toolsInFence)
                        i = closeFence + 3
                        continue
                    }
                } else {
                    val rest = input.substring(i + 3)
                    if (TOOL_KEY_REGEX.containsMatchIn(rest)) {
                        extracted.addAll(extractToolsInsideText(rest))
                        break
                    }
                }
            }

            // 2. Single-backtick inline tool block `{"tool": ...}` (with optional whitespace inside backticks)
            if (input[i] == '`') {
                var probe = i + 1
                while (probe < input.length && input[probe].isWhitespace()) probe++
                if (probe < input.length && input[probe] == '{') {
                    val closeBrace = findBalancedJsonEnd(input, probe)
                    if (closeBrace > probe) {
                        val jsonCandidate = input.substring(probe, closeBrace + 1)
                        if (hasToolField(jsonCandidate)) {
                            parseToolSafe(jsonCandidate)?.let { extracted.add(it) }
                            var afterBrace = closeBrace + 1
                            while (afterBrace < input.length &&
                                (input[afterBrace] == ' ' || input[afterBrace] == '\t')
                            ) {
                                afterBrace++
                            }
                            if (afterBrace < input.length && input[afterBrace] == '`') {
                                i = afterBrace + 1
                            } else {
                                i = closeBrace + 1
                            }
                            continue
                        }
                    } else {
                        val rest = input.substring(probe)
                        if (TOOL_KEY_REGEX.containsMatchIn(rest)) {
                            break
                        }
                    }
                }
            }

            // 3. Bare JSON object {"tool": ...} anywhere in text (including nested braces & multi-line)
            if (input[i] == '{') {
                val closeBrace = findBalancedJsonEnd(input, i)
                if (closeBrace > i) {
                    val jsonCandidate = input.substring(i, closeBrace + 1)
                    if (hasToolField(jsonCandidate)) {
                        parseToolSafe(jsonCandidate)?.let { extracted.add(it) }
                        // Also strip surrounding single backticks if any remained adjacent
                        if (out.isNotEmpty() && out.last() == '`') {
                            out.deleteCharAt(out.length - 1)
                        }
                        var after = closeBrace + 1
                        if (after < input.length && input[after] == '`') {
                            after++
                        }
                        i = after
                        continue
                    }
                } else {
                    val rest = input.substring(i)
                    if (TOOL_KEY_REGEX.containsMatchIn(rest)) {
                        break
                    }
                }
            }

            out.append(input[i])
            i++
        }

        return extracted to out.toString()
    }

    private fun extractToolsInsideText(text: String): List<ToolCall> {
        val list = mutableListOf<ToolCall>()
        var idx = 0
        while (idx < text.length) {
            if (text[idx] == '{') {
                val end = findBalancedJsonEnd(text, idx)
                if (end > idx) {
                    val candidate = text.substring(idx, end + 1)
                    if (hasToolField(candidate)) {
                        parseToolSafe(candidate)?.let { list.add(it) }
                    }
                    idx = end + 1
                    continue
                }
            }
            idx++
        }
        return list
    }

    private fun parseToolSafe(jsonStr: String): ToolCall? {
        return runCatching {
            ToolCall.fromJsonObject(JSONObject(jsonStr.trim()))
        }.getOrNull()
    }

    fun parse(rawOutput: String): ParsedKurisuResponse {
        val trimmed = rawOutput.trim()

        // 1. Extract Pose & Mood (case-insensitive)
        val poseMatch = POSE_REGEX.find(trimmed)
        val moodMatch = MOOD_REGEX.find(trimmed)

        val rawMoodTag = moodMatch?.groupValues?.getOrNull(1)
        val mood = KurisuMood.fromTag(rawMoodTag)
        val pose = if (poseMatch != null) {
            KurisuPose.fromTag(poseMatch.groupValues[1])
        } else {
            KurisuMood.defaultPoseForLegacyTag(rawMoodTag) ?: KurisuPose.FRONT
        }

        // 2. Strip control tags first, then extract & remove ALL tool JSON blocks
        val withoutTags = ANY_CONTROL_TAG_REGEX.replace(trimmed, "")
        val (toolCalls, withoutJson) = extractAndStripToolBlocks(withoutTags)

        // 3. Unwrap bold **text** safely first, then remove stage-direction *actions* and stray *
        var spoken = MARKDOWN_BOLD_REGEX.replace(withoutJson, "$1")
        spoken = ASTERISK_ACTION_REGEX.replace(spoken, "")
        spoken = spoken
            .replace(Regex("""\n+"""), " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        return ParsedKurisuResponse(
            mood = mood,
            toolCall = toolCalls.firstOrNull(),
            spokenText = spoken,
            rawText = trimmed,
            pose = pose,
            allToolCalls = toolCalls
        )
    }
}
