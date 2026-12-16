package com.amadeus.kurisu.mood

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.mood.PatienceCounter
import org.junit.Assert.*
import org.junit.Test

class PatienceCounterTest {

    @Test
    fun testIrritatingTriggersList() {
        val triggers = PatienceCounter.IRRITATING_TRIGGERS
        assertTrue(triggers.contains("christina"))
        assertTrue(triggers.contains("assistente"))
        assertTrue(triggers.contains("zombie"))
        assertTrue(triggers.contains("celeb 17"))
        assertTrue(triggers.contains("tsundere"))
        assertTrue(triggers.contains("nullpo"))
    }

    @Test
    fun testPleasantTriggersList() {
        val pleasant = PatienceCounter.PLEASANT_TRIGGERS
        assertTrue(pleasant.contains("dr pepper"))
        assertTrue(pleasant.contains("dottoressa"))
        assertTrue(pleasant.contains("makise"))
        assertTrue(pleasant.contains("grazie"))
        assertTrue(pleasant.contains("scienza"))
    }

    @Test
    fun testMoodRecommendationMapping() {
        fun recommend(patience: Int): KurisuMood {
            return when {
                patience < PatienceCounter.THRESHOLD_ANNOYED -> KurisuMood.ANNOYED
                patience > PatienceCounter.THRESHOLD_SMUG -> KurisuMood.WINK
                else -> KurisuMood.NEUTRAL
            }
        }

        assertEquals(KurisuMood.ANNOYED, recommend(10))
        assertEquals(KurisuMood.ANNOYED, recommend(30))
        assertEquals(KurisuMood.NEUTRAL, recommend(50))
        assertEquals(KurisuMood.NEUTRAL, recommend(65))
        assertEquals(KurisuMood.WINK, recommend(80))
        assertEquals(KurisuMood.WINK, recommend(100))
    }

    @Test
    fun testTriggerDeltaCalculation() {
        fun calculateDelta(message: String): Int {
            val lower = message.lowercase()
            var delta = 0
            for (trigger in PatienceCounter.IRRITATING_TRIGGERS) {
                if (lower.contains(trigger)) delta -= 15
            }
            for (trigger in PatienceCounter.PLEASANT_TRIGGERS) {
                if (lower.contains(trigger)) delta += 8
            }
            return delta
        }

        assertEquals(-15, calculateDelta("Ehi Christina, come butta?"))
        assertEquals(-30, calculateDelta("Ehi Christina, assistente!"))
        assertEquals(-45, calculateDelta("Ehi Christina, assistente pervertita!"))
        assertEquals(8, calculateDelta("Grazie mille!"))
        assertEquals(32, calculateDelta("Grazie mille Dottoressa Makise, ti offro una Dr Pepper"))
    }
}
