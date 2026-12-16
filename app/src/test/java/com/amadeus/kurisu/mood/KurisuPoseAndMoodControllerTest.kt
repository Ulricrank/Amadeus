package com.amadeus.kurisu.mood

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.mood.KurisuPoseAndMoodController
import com.amadeus.kurisu.core.mood.KurisuVisualState
import com.amadeus.kurisu.core.mood.KurisuVisualTarget
import org.junit.Assert.*
import org.junit.Test

class KurisuPoseAndMoodControllerTest {

    @Test
    fun testAllTwelveFrontMoodsAndSpecialStates() {
        val controller = KurisuPoseAndMoodController()

        val idle = controller.resolve(KurisuVisualState.IDLE, KurisuPose.CROSSED, KurisuMood.ANGRY)
        assertEquals("kurisu_front_neutral", (idle as KurisuVisualTarget.Static).drawableName)

        val listening = controller.resolve(KurisuVisualState.LISTENING, KurisuPose.CROSSED, KurisuMood.NEUTRAL)
        assertEquals("kurisu_listening", (listening as KurisuVisualTarget.Static).drawableName)

        val thinking = controller.resolve(KurisuVisualState.THINKING, KurisuPose.FRONT, KurisuMood.NEUTRAL)
        assertEquals("kurisu_eyes_closed_serious", (thinking as KurisuVisualTarget.Static).drawableName)

        val expectedFrontSprites = mapOf(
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

        for ((mood, expectedDrawable) in expectedFrontSprites) {
            val target = controller.resolve(KurisuVisualState.REACTING, KurisuPose.FRONT, mood)
            assertTrue(target is KurisuVisualTarget.Static)
            assertEquals("Failed static FRONT resolution for $mood", expectedDrawable, (target as KurisuVisualTarget.Static).drawableName)
        }
    }

    @Test
    fun testCrossedPoseFallsBackToCrossedNeutralAndSupportsPlugAndPlayOverride() {
        val baseController = KurisuPoseAndMoodController()
        val crossedAngry = baseController.resolve(KurisuVisualState.REACTING, KurisuPose.CROSSED, KurisuMood.ANGRY)
        assertEquals("kurisu_crossed_neutral", (crossedAngry as KurisuVisualTarget.Static).drawableName)

        // Plug-and-play: adding kurisu_crossed_angry automatically activates it without code edits
        val extendedRegistry = KurisuPoseAndMoodController.DEFAULT_BUNDLED_DRAWABLES + "kurisu_crossed_angry"
        val plugController = KurisuPoseAndMoodController(extendedRegistry)

        val overridden = plugController.resolve(KurisuVisualState.REACTING, KurisuPose.CROSSED, KurisuMood.ANGRY)
        assertEquals("kurisu_crossed_angry", (overridden as KurisuVisualTarget.Static).drawableName)

        // Unadded crossed mood still falls back cleanly
        val fallback = plugController.resolve(KurisuVisualState.POST_SPEAK_HOLD, KurisuPose.CROSSED, KurisuMood.DEADPAN)
        assertEquals("kurisu_crossed_neutral", (fallback as KurisuVisualTarget.Static).drawableName)
    }

    @Test
    fun testSpeakingSequenceResolutionFrontAndCrossedWithPlugAndPlayMoodOverride() {
        val baseController = KurisuPoseAndMoodController()

        val frontSpeak = baseController.resolve(KurisuVisualState.SPEAKING, KurisuPose.FRONT, KurisuMood.BLUSH)
        assertTrue(frontSpeak is KurisuVisualTarget.Talking)
        frontSpeak as KurisuVisualTarget.Talking
        assertEquals(30, frontSpeak.frameNames.size)
        assertEquals("kurisu_talk_front_01", frontSpeak.frameNames.first())
        assertEquals("kurisu_talk_front_30", frontSpeak.frameNames.last())
        assertEquals("kurisu_blush", frontSpeak.fallbackStaticName)

        val crossedSpeak = baseController.resolve(KurisuVisualState.SPEAKING, KurisuPose.CROSSED, KurisuMood.WINK)
        assertTrue(crossedSpeak is KurisuVisualTarget.Talking)
        crossedSpeak as KurisuVisualTarget.Talking
        assertEquals(30, crossedSpeak.frameNames.size)
        assertEquals("kurisu_talk_crossed_01", crossedSpeak.frameNames.first())
        assertEquals("kurisu_talk_crossed_30", crossedSpeak.frameNames.last())

        // Plug-and-play mood-specific talking frames take priority when present
        val customRegistry = KurisuPoseAndMoodController.DEFAULT_BUNDLED_DRAWABLES + listOf(
            "kurisu_talk_front_blush_02",
            "kurisu_talk_front_blush_01",
            "kurisu_talk_crossed_wink_01"
        )
        val plugController = KurisuPoseAndMoodController(customRegistry)

        val blushTalk = plugController.resolve(KurisuVisualState.SPEAKING, KurisuPose.FRONT, KurisuMood.BLUSH) as KurisuVisualTarget.Talking
        assertEquals(listOf("kurisu_talk_front_blush_01", "kurisu_talk_front_blush_02"), blushTalk.frameNames)

        val winkCrossedTalk = plugController.resolve(KurisuVisualState.SPEAKING, KurisuPose.CROSSED, KurisuMood.WINK) as KurisuVisualTarget.Talking
        assertEquals(listOf("kurisu_talk_crossed_wink_01"), winkCrossedTalk.frameNames)
    }
}
