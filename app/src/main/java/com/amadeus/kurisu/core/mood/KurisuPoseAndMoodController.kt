package com.amadeus.kurisu.core.mood

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose

/**
 * 5-state visual machine driving Kurisu's avatar presentation + post-speech hold.
 */
enum class KurisuVisualState {
    IDLE,
    LISTENING,
    THINKING,
    REACTING,
    SPEAKING,
    POST_SPEAK_HOLD
}

sealed class KurisuVisualTarget {
    abstract val pose: KurisuPose
    abstract val mood: KurisuMood

    data class Static(
        val drawableName: String,
        override val pose: KurisuPose,
        override val mood: KurisuMood
    ) : KurisuVisualTarget()

    data class Talking(
        val frameNames: List<String>,
        val fallbackStaticName: String,
        override val pose: KurisuPose,
        override val mood: KurisuMood,
        val fps: Int = 10
    ) : KurisuVisualTarget()
}

/**
 * Plug-and-play controller decoupling Kurisu's [KurisuPose] (FRONT | CROSSED),
 * [KurisuMood] (12 expressions), and [KurisuVisualState] (5 visual states + hold).
 *
 * Automatically picks up any mood-specific crossed static sprites (`kurisu_crossed_<mood>`)
 * or mood-specific talking sequences (`kurisu_talk_<pose>_<mood>_*`) present in
 * [availableDrawables], cleanly falling back to canonical base assets when absent.
 */
class KurisuPoseAndMoodController(
    private val availableDrawables: Set<String> = DEFAULT_BUNDLED_DRAWABLES
) {
    companion object {
        const val LISTENING_DRAWABLE = "kurisu_listening"
        const val FRONT_NEUTRAL_DRAWABLE = "kurisu_front_neutral"
        const val CROSSED_NEUTRAL_DRAWABLE = "kurisu_crossed_neutral"
        const val THINKING_DRAWABLE = "kurisu_eyes_closed_serious"
        const val DEFAULT_TALK_FPS = 10

        val FRONT_MOOD_DRAWABLES: Map<KurisuMood, String> = mapOf(
            KurisuMood.NEUTRAL  to "kurisu_front_neutral",
            KurisuMood.CURIOUS  to "kurisu_curious",
            KurisuMood.THINKING to "kurisu_eyes_closed_serious",
            KurisuMood.HAPPY    to "kurisu_eyes_closed_smile",
            KurisuMood.WINK     to "kurisu_wink",
            KurisuMood.BLUSH    to "kurisu_blush",
            KurisuMood.ANGRY    to "kurisu_angry",
            KurisuMood.ANNOYED  to "kurisu_annoyed",
            KurisuMood.DEADPAN  to "kurisu_deadpan",
            KurisuMood.SERIOUS  to "kurisu_serious",
            KurisuMood.TIRED    to "kurisu_tired",
            KurisuMood.SAD      to "kurisu_sad"
        )

        val DEFAULT_TALK_FRONT_FRAMES: List<String> =
            (1..30).map { "kurisu_talk_front_%02d".format(it) }

        val DEFAULT_TALK_CROSSED_FRAMES: List<String> =
            (1..30).map { "kurisu_talk_crossed_%02d".format(it) }

        val DEFAULT_BUNDLED_DRAWABLES: Set<String> = buildSet {
            add(LISTENING_DRAWABLE)
            add(CROSSED_NEUTRAL_DRAWABLE)
            addAll(FRONT_MOOD_DRAWABLES.values)
            addAll(DEFAULT_TALK_FRONT_FRAMES)
            addAll(DEFAULT_TALK_CROSSED_FRAMES)
        }

        private val FRAME_SUFFIX_REGEX = Regex("""_(\d+)$""")
    }

    fun resolve(
        visualState: KurisuVisualState,
        pose: KurisuPose,
        mood: KurisuMood
    ): KurisuVisualTarget {
        return when (visualState) {
            KurisuVisualState.IDLE -> KurisuVisualTarget.Static(
                drawableName = FRONT_NEUTRAL_DRAWABLE,
                pose = KurisuPose.FRONT,
                mood = KurisuMood.NEUTRAL
            )

            KurisuVisualState.LISTENING -> KurisuVisualTarget.Static(
                drawableName = LISTENING_DRAWABLE,
                pose = KurisuPose.FRONT,
                mood = KurisuMood.CURIOUS
            )

            KurisuVisualState.THINKING -> KurisuVisualTarget.Static(
                drawableName = THINKING_DRAWABLE,
                pose = KurisuPose.FRONT,
                mood = KurisuMood.THINKING
            )

            KurisuVisualState.REACTING,
            KurisuVisualState.POST_SPEAK_HOLD -> KurisuVisualTarget.Static(
                drawableName = resolveStaticDrawableName(pose, mood),
                pose = pose,
                mood = mood
            )

            KurisuVisualState.SPEAKING -> {
                val staticFallback = resolveStaticDrawableName(pose, mood)
                val frames = resolveTalkingFrames(pose, mood)
                if (frames.isNotEmpty()) {
                    KurisuVisualTarget.Talking(
                        frameNames = frames,
                        fallbackStaticName = staticFallback,
                        pose = pose,
                        mood = mood,
                        fps = DEFAULT_TALK_FPS
                    )
                } else {
                    KurisuVisualTarget.Static(
                        drawableName = staticFallback,
                        pose = pose,
                        mood = mood
                    )
                }
            }
        }
    }

    fun resolveStaticDrawableName(pose: KurisuPose, mood: KurisuMood): String {
        if (pose == KurisuPose.CROSSED) {
            val moodCrossed = "kurisu_crossed_${mood.name.lowercase()}"
            if (moodCrossed in availableDrawables) {
                return moodCrossed
            }
            if (CROSSED_NEUTRAL_DRAWABLE in availableDrawables) {
                return CROSSED_NEUTRAL_DRAWABLE
            }
        }
        return FRONT_MOOD_DRAWABLES[mood] ?: FRONT_NEUTRAL_DRAWABLE
    }

    fun resolveTalkingFrames(pose: KurisuPose, mood: KurisuMood): List<String> {
        val basePrefix = if (pose == KurisuPose.CROSSED) {
            "kurisu_talk_crossed"
        } else {
            "kurisu_talk_front"
        }

        // 1. Optional mood-specific talking frames: e.g. kurisu_talk_front_blush_01
        val moodPrefix = "${basePrefix}_${mood.name.lowercase()}_"
        val moodFrames = availableDrawables
            .filter { it.startsWith(moodPrefix) && hasNumericFrameSuffix(it, moodPrefix) }
            .sortedWith(naturalFrameOrder)
        if (moodFrames.isNotEmpty()) {
            return moodFrames
        }

        // 2. Pose-level talking frames: e.g. kurisu_talk_front_01..30 or kurisu_talk_crossed_01..30
        val genericPrefix = "${basePrefix}_"
        val poseFrames = availableDrawables
            .filter { it.startsWith(genericPrefix) && hasNumericFrameSuffix(it, genericPrefix) }
            .sortedWith(naturalFrameOrder)
        if (poseFrames.isNotEmpty()) {
            return poseFrames
        }

        return emptyList()
    }

    private fun hasNumericFrameSuffix(name: String, prefix: String): Boolean {
        val rest = name.removePrefix(prefix)
        return rest.isNotEmpty() && rest.all { it.isDigit() }
    }

    private val naturalFrameOrder = Comparator<String> { a, b ->
        val numA = FRAME_SUFFIX_REGEX.find(a)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val numB = FRAME_SUFFIX_REGEX.find(b)?.groupValues?.getOrNull(1)?.toIntOrNull()
        when {
            numA != null && numB != null && numA != numB -> numA.compareTo(numB)
            else -> a.compareTo(b)
        }
    }
}
