package com.amadeus.kurisu.core.mood

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import com.amadeus.kurisu.core.llm.KurisuMood
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PatienceCounter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>
) {

    companion object {
        const val MAX_PATIENCE = 100
        const val MIN_PATIENCE = 0
        const val DEFAULT_PATIENCE = 75
        const val THRESHOLD_ANNOYED = 35
        const val THRESHOLD_SMUG = 70

        private val KEY_PATIENCE = intPreferencesKey("kurisu_patience_level")
        private val KEY_LAST_UPDATE = longPreferencesKey("kurisu_patience_last_update")

        val IRRITATING_TRIGGERS = listOf(
            "christina",
            "assistente",
            "zombie",
            "celeb 17",
            "pervertita",
            "tsundere",
            "hentai",
            "nullpo"
        )

        val PLEASANT_TRIGGERS = listOf(
            "dr pepper",
            "dottoressa",
            "makise",
            "grazie",
            "buongiorno",
            "buonanotte",
            "ricerca",
            "scienza",
            "genio",
            "brava"
        )
    }

    val patienceFlow: Flow<Int> = dataStore.data.map { prefs ->
        prefs[KEY_PATIENCE] ?: DEFAULT_PATIENCE
    }

    suspend fun getPatience(): Int {
        val prefs = dataStore.data.first()
        return prefs[KEY_PATIENCE] ?: DEFAULT_PATIENCE
    }

    suspend fun setPatience(value: Int) {
        val clamped = value.coerceIn(MIN_PATIENCE, MAX_PATIENCE)
        dataStore.edit { prefs ->
            prefs[KEY_PATIENCE] = clamped
            prefs[KEY_LAST_UPDATE] = System.currentTimeMillis()
        }
    }

    /**
     * Inspects user input for triggers and adjusts patience accordingly.
     * Returns the delta applied.
     */
    suspend fun processUserMessage(message: String): Int {
        val lower = message.lowercase()
        var delta = 0

        for (trigger in IRRITATING_TRIGGERS) {
            if (lower.contains(trigger)) {
                delta -= 15
            }
        }

        for (trigger in PLEASANT_TRIGGERS) {
            if (lower.contains(trigger)) {
                delta += 8
            }
        }

        if (delta != 0) {
            val current = getPatience()
            setPatience(current + delta)
        }
        return delta
    }

    /**
     * Recommends a default mood given the current patience level.
     */
    suspend fun getRecommendedMood(): KurisuMood {
        val patience = getPatience()
        return when {
            patience < THRESHOLD_ANNOYED -> KurisuMood.ANNOYED
            patience > THRESHOLD_SMUG -> KurisuMood.WINK
            else -> KurisuMood.NEUTRAL
        }
    }

    /**
     * Formats the patience state for injection into {{CURRENT_MOOD_STATE}}.
     */
    suspend fun getMoodStatePromptDescription(): String {
        val patience = getPatience()
        return when {
            patience < 20 -> "Livello di pazienza CRITICO ($patience/100). Sei estremamente irritata, sarcastica al massimo e incline a sbuffare o rifiutare richieste superficiali."
            patience < THRESHOLD_ANNOYED -> "Livello di pazienza basso ($patience/100). Sei pungente, sulla difensiva e pronta a riprendere l'utente per qualsiasi battuta."
            patience < THRESHOLD_SMUG -> "Livello di pazienza normale ($patience/100). Sei equilibrata, scientificamente curiosa e collaborativa."
            else -> "Livello di pazienza ottimo ($patience/100). Sei in buon umore, complice, soddisfatta delle tue ricerche e più incline a mostrarti gentile (pur negando di esserlo)."
        }
    }

    /**
     * Resets patience to fresh morning state (used in buongiorno routine).
     */
    suspend fun resetDaily() {
        setPatience(DEFAULT_PATIENCE)
    }
}
