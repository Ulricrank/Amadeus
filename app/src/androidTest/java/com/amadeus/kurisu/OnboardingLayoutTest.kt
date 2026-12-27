package com.amadeus.kurisu

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.amadeus.kurisu.ui.MainActivity
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.screens.onboarding.OnboardingSetupScreen
import com.amadeus.kurisu.ui.theme.AmadeusTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnboardingLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun item(label: String) = ui.onNodeWithText(label, substring = true, useUnmergedTree = true)

    private fun ordered(vararg labels: String) {
        val bounds = labels.map { item(it).getUnclippedBoundsInRoot() }
        bounds.zipWithNext().forEachIndexed { index, (above, below) ->
            assertTrue("Overlap at ${labels[index]}: $above / $below", above.bottom <= below.top)
        }
        item(labels.last()).performScrollTo().assertIsDisplayed()
    }

    @Test fun narrowScreenWithLargerText() {
        ui.waitUntil(30000) {
            ui.onAllNodesWithContentDescription("CONNECT", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        ui.activityRule.scenario.onActivity { activity ->
            val model = ViewModelProvider(activity)[MainViewModel::class.java]
            activity.setContent {
                val density = Density(LocalDensity.current.density, fontScale = 1.3f)
                CompositionLocalProvider(LocalDensity provides density) {
                    AmadeusTheme {
                        Box(Modifier.widthIn(max = 340.dp)) {
                            OnboardingSetupScreen(model) {}
                        }
                    }
                }
            }
        }
        ordered("1. CHIAVE", "Amadeus Online usa", "Incolla chiave", "Modello primario",
            "Modello personalizzato", "Testa Connessione")
        ui.onNodeWithText("Avanti →").performClick()
        item("2. CHI SEI").assertIsDisplayed()
        ordered("2. CHI SEI", "Racconta liberamente", "Nome o nickname", "Su di te", "caratteri (opzionale)")
        ui.onNodeWithText("Avanti →").performClick()
        item("3. VOCE").assertIsDisplayed()
        ordered("3. VOCE", "Android TTS", "Testa Voce", "Solo Chat", "Macro Fast-Path")
        ui.onNodeWithText("Indietro").performClick()
        item("2. CHI SEI").assertIsDisplayed()
    }
}
