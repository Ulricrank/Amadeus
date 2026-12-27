package com.amadeus.kurisu.core.audio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.amadeus.kurisu.core.llm.AiEngineMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class TtsVoiceProfile {
    PAOLA_DEFAULT,
    KURISU_CUSTOM,
    USER_CLONED,
    CUSTOM_PATH
}

enum class VoiceEngineChoice {
    ANDROID_TTS,
    ONNX_LOCAL
}

data class AudioSettingsState(
    val aiEngineMode: AiEngineMode = AiEngineMode.CLOUD_API,
    val wakeWordEnabled: Boolean = false,
    val openEarsEnabled: Boolean = false,
    val silentModeEnabled: Boolean = false,
    val openEarsSilenceTimeoutMinutes: Int = 20,
    val voiceProfile: TtsVoiceProfile = TtsVoiceProfile.PAOLA_DEFAULT,
    val customVoiceDir: String = "",
    val reactionDelayMs: Long = AudioSettingsRepository.DEFAULT_REACTION_DELAY_MS,
    val geminiPrimaryModel: String = AudioSettingsRepository.DEFAULT_GEMINI_PRIMARY_MODEL,
    val geminiFallbackModel: String = AudioSettingsRepository.DEFAULT_GEMINI_FALLBACK_MODEL,
    val geminiCustomModel: String = "",
    val voiceEngineChoice: VoiceEngineChoice = VoiceEngineChoice.ANDROID_TTS,
    val activeOnnxVoiceId: String = "",
    val androidTtsVoiceName: String = "",
    val ttsPitch: Float = AudioSettingsRepository.DEFAULT_TTS_PITCH,
    val ttsSpeechRate: Float = AudioSettingsRepository.DEFAULT_TTS_SPEECH_RATE,
    val zeroActionSandboxEnabled: Boolean = false,
    val macroFastPathEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val customRingtonePath: String = "",
    val customRingtoneName: String = "",
    val weatherCity: String = "",
    val weatherLatitude: Double? = null,
    val weatherLongitude: Double? = null,
    val reviewSpeech: Boolean = true,
    val assistantActionsEnabled: Boolean = true,
    val dndAutoDisableOnMorning: Boolean = false,
    val dndAutoEnableOnNight: Boolean = false
) {
    fun effectiveGeminiPrimaryModel(): String =
        geminiCustomModel.trim().ifBlank { geminiPrimaryModel.trim().ifBlank { AudioSettingsRepository.DEFAULT_GEMINI_PRIMARY_MODEL } }

    fun effectiveGeminiFallbackModel(): String =
        geminiFallbackModel.trim().ifBlank { AudioSettingsRepository.DEFAULT_GEMINI_FALLBACK_MODEL }
}

/**
 * Single DataStore-backed source of truth synchronized across MainViewModel,
 * GeminiApiLlmBackend, VoiceRouterTtsEngine, Foreground Services, ToolRouter, and Settings UI.
 */
@Singleton
class AudioSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {

    companion object {
        val KEY_AI_ENGINE_MODE = stringPreferencesKey("ai_engine_mode")
        val KEY_WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val KEY_SILENT_MODE = booleanPreferencesKey("silent_mode_enabled")
        val KEY_OPEN_EARS_ENABLED = booleanPreferencesKey("open_ears_enabled")
        val KEY_OPEN_EARS_TIMEOUT_MIN = intPreferencesKey("open_ears_timeout_minutes")
        val KEY_VOICE_PROFILE = stringPreferencesKey("tts_voice_profile")
        val KEY_CUSTOM_VOICE_DIR = stringPreferencesKey("tts_custom_voice_dir")
        val KEY_REACTION_DELAY_MS = longPreferencesKey("kurisu_reaction_delay_ms")

        val KEY_GEMINI_PRIMARY_MODEL = stringPreferencesKey("gemini_primary_model")
        val KEY_GEMINI_FALLBACK_MODEL = stringPreferencesKey("gemini_fallback_model")
        val KEY_GEMINI_CUSTOM_MODEL = stringPreferencesKey("gemini_custom_model")

        val KEY_VOICE_ENGINE_CHOICE = stringPreferencesKey("voice_engine_choice")
        val KEY_ACTIVE_ONNX_VOICE_ID = stringPreferencesKey("active_onnx_voice_id")
        val KEY_ANDROID_TTS_VOICE_NAME = stringPreferencesKey("android_tts_voice_name")
        val KEY_TTS_PITCH = floatPreferencesKey("tts_pitch")
        val KEY_TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")

        val KEY_ZERO_ACTION_SANDBOX = booleanPreferencesKey("zero_action_sandbox_enabled")
        val KEY_MACRO_FAST_PATH = booleanPreferencesKey("macro_fast_path_enabled")
        val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")

        val KEY_CUSTOM_RINGTONE_PATH = stringPreferencesKey("custom_ringtone_path")
        val KEY_CUSTOM_RINGTONE_NAME = stringPreferencesKey("custom_ringtone_name")
        val KEY_WEATHER_CITY = stringPreferencesKey("weather_city")
        val KEY_WEATHER_LATITUDE = doublePreferencesKey("weather_latitude")
        val KEY_WEATHER_LONGITUDE = doublePreferencesKey("weather_longitude")
        val KEY_REVIEW_SPEECH = booleanPreferencesKey("review_speech")
        val KEY_ASSISTANT_ACTIONS_ENABLED = booleanPreferencesKey("assistant_actions_enabled")
        val KEY_DND_AUTO_DISABLE_MORNING = booleanPreferencesKey("dnd_auto_disable_on_morning")
        val KEY_DND_AUTO_ENABLE_NIGHT = booleanPreferencesKey("dnd_auto_enable_on_night")

        const val DEFAULT_OPEN_EARS_TIMEOUT_MIN = 20
        const val MIN_OPEN_EARS_TIMEOUT_MIN = 15
        const val MAX_OPEN_EARS_TIMEOUT_MIN = 30

        const val DEFAULT_REACTION_DELAY_MS = 2_200L
        const val MIN_REACTION_DELAY_MS = 0L
        const val MAX_REACTION_DELAY_MS = 3_000L

        const val DEFAULT_GEMINI_PRIMARY_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_GEMINI_FALLBACK_MODEL = DEFAULT_GEMINI_PRIMARY_MODEL
        val PRESET_GEMINI_MODELS = listOf(DEFAULT_GEMINI_PRIMARY_MODEL, "gemini-3.8-flash")
        private val legacyPresets = setOf("gemini-2.5-flash", "gemini-2.5-flash-lite",
            "gemini-2.5-pro", "gemini-2.0-flash")

        internal fun normalizePreset(value: String?): String =
            value?.trim()?.takeUnless { it.isEmpty() || it in legacyPresets }
                ?: DEFAULT_GEMINI_PRIMARY_MODEL

        const val DEFAULT_TTS_PITCH = 1.0f
        const val MIN_TTS_PITCH = 0.6f
        const val MAX_TTS_PITCH = 1.5f

        const val DEFAULT_TTS_SPEECH_RATE = 1.0f
        const val MIN_TTS_SPEECH_RATE = 0.6f
        const val MAX_TTS_SPEECH_RATE = 1.6f
    }

    val settingsFlow: Flow<AudioSettingsState> = dataStore.data.map { prefs ->
        val modeStr = prefs[KEY_AI_ENGINE_MODE] ?: AiEngineMode.CLOUD_API.name
        val aiEngineMode = runCatching { AiEngineMode.valueOf(modeStr) }
            .getOrDefault(AiEngineMode.CLOUD_API)

        val profileStr = prefs[KEY_VOICE_PROFILE] ?: TtsVoiceProfile.PAOLA_DEFAULT.name
        val profile = runCatching { TtsVoiceProfile.valueOf(profileStr) }
            .getOrDefault(TtsVoiceProfile.PAOLA_DEFAULT)

        val voiceChoiceStr = prefs[KEY_VOICE_ENGINE_CHOICE] ?: VoiceEngineChoice.ANDROID_TTS.name
        val voiceChoice = runCatching { VoiceEngineChoice.valueOf(voiceChoiceStr) }
            .getOrDefault(VoiceEngineChoice.ANDROID_TTS)

        val timeoutMin = (prefs[KEY_OPEN_EARS_TIMEOUT_MIN] ?: DEFAULT_OPEN_EARS_TIMEOUT_MIN)
            .coerceIn(MIN_OPEN_EARS_TIMEOUT_MIN, MAX_OPEN_EARS_TIMEOUT_MIN)

        val reactionDelay = (prefs[KEY_REACTION_DELAY_MS] ?: DEFAULT_REACTION_DELAY_MS)
            .coerceIn(MIN_REACTION_DELAY_MS, MAX_REACTION_DELAY_MS)

        val pitch = (prefs[KEY_TTS_PITCH] ?: DEFAULT_TTS_PITCH)
            .coerceIn(MIN_TTS_PITCH, MAX_TTS_PITCH)

        val rate = (prefs[KEY_TTS_SPEECH_RATE] ?: DEFAULT_TTS_SPEECH_RATE)
            .coerceIn(MIN_TTS_SPEECH_RATE, MAX_TTS_SPEECH_RATE)

        AudioSettingsState(
            aiEngineMode = aiEngineMode,
            wakeWordEnabled = prefs[KEY_WAKE_WORD_ENABLED] ?: false,
            openEarsEnabled = prefs[KEY_OPEN_EARS_ENABLED] ?: false,
            silentModeEnabled = prefs[KEY_SILENT_MODE] ?: false,
            openEarsSilenceTimeoutMinutes = timeoutMin,
            voiceProfile = profile,
            customVoiceDir = prefs[KEY_CUSTOM_VOICE_DIR].orEmpty(),
            reactionDelayMs = reactionDelay,
            geminiPrimaryModel = normalizePreset(prefs[KEY_GEMINI_PRIMARY_MODEL]),
            geminiFallbackModel = normalizePreset(prefs[KEY_GEMINI_FALLBACK_MODEL]),
            geminiCustomModel = prefs[KEY_GEMINI_CUSTOM_MODEL].orEmpty(),
            voiceEngineChoice = voiceChoice,
            activeOnnxVoiceId = prefs[KEY_ACTIVE_ONNX_VOICE_ID].orEmpty(),
            androidTtsVoiceName = prefs[KEY_ANDROID_TTS_VOICE_NAME].orEmpty(),
            ttsPitch = pitch,
            ttsSpeechRate = rate,
            zeroActionSandboxEnabled = prefs[KEY_ZERO_ACTION_SANDBOX] ?: false,
            macroFastPathEnabled = prefs[KEY_MACRO_FAST_PATH] ?: true,
            onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
            customRingtonePath = prefs[KEY_CUSTOM_RINGTONE_PATH].orEmpty(),
            customRingtoneName = prefs[KEY_CUSTOM_RINGTONE_NAME].orEmpty(),
            weatherCity = prefs[KEY_WEATHER_CITY].orEmpty(),
            weatherLatitude = prefs[KEY_WEATHER_LATITUDE],
            weatherLongitude = prefs[KEY_WEATHER_LONGITUDE],
            reviewSpeech = prefs[KEY_REVIEW_SPEECH] ?: true,
            assistantActionsEnabled = prefs[KEY_ASSISTANT_ACTIONS_ENABLED] ?: true,
            dndAutoDisableOnMorning = prefs[KEY_DND_AUTO_DISABLE_MORNING] ?: false,
            dndAutoEnableOnNight = prefs[KEY_DND_AUTO_ENABLE_NIGHT] ?: false
        )
    }

    suspend fun getSnapshot(): AudioSettingsState = settingsFlow.first()

    suspend fun setAiEngineMode(mode: AiEngineMode) {
        dataStore.edit { it[KEY_AI_ENGINE_MODE] = mode.name }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WAKE_WORD_ENABLED] = enabled }
    }

    suspend fun setOpenEarsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_OPEN_EARS_ENABLED] = enabled }
    }

    suspend fun setSilentModeEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SILENT_MODE] = enabled }
    }

    suspend fun setOpenEarsTimeoutMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(MIN_OPEN_EARS_TIMEOUT_MIN, MAX_OPEN_EARS_TIMEOUT_MIN)
        dataStore.edit { it[KEY_OPEN_EARS_TIMEOUT_MIN] = clamped }
    }

    suspend fun setVoiceProfile(profile: TtsVoiceProfile, customDir: String? = null) {
        dataStore.edit { prefs ->
            prefs[KEY_VOICE_PROFILE] = profile.name
            if (customDir != null) {
                prefs[KEY_CUSTOM_VOICE_DIR] = customDir
            }
        }
    }

    suspend fun setReactionDelayMs(delayMs: Long) {
        val clamped = delayMs.coerceIn(MIN_REACTION_DELAY_MS, MAX_REACTION_DELAY_MS)
        dataStore.edit { it[KEY_REACTION_DELAY_MS] = clamped }
    }

    suspend fun setGeminiModels(
        primary: String,
        fallback: String,
        customModel: String = ""
    ) {
        dataStore.edit { prefs ->
            prefs[KEY_GEMINI_PRIMARY_MODEL] = normalizePreset(primary)
            prefs[KEY_GEMINI_FALLBACK_MODEL] = normalizePreset(fallback)
            prefs[KEY_GEMINI_CUSTOM_MODEL] = customModel.trim()
        }
    }

    suspend fun setVoiceEngineChoice(choice: VoiceEngineChoice, activeOnnxId: String? = null) {
        dataStore.edit { prefs ->
            prefs[KEY_VOICE_ENGINE_CHOICE] = choice.name
            if (activeOnnxId != null) {
                prefs[KEY_ACTIVE_ONNX_VOICE_ID] = activeOnnxId
            }
        }
    }

    suspend fun setAndroidTtsVoiceName(voiceName: String) {
        dataStore.edit { it[KEY_ANDROID_TTS_VOICE_NAME] = voiceName }
    }

    suspend fun setTtsPitchAndRate(pitch: Float, speechRate: Float) {
        dataStore.edit { prefs ->
            prefs[KEY_TTS_PITCH] = pitch.coerceIn(MIN_TTS_PITCH, MAX_TTS_PITCH)
            prefs[KEY_TTS_SPEECH_RATE] = speechRate.coerceIn(MIN_TTS_SPEECH_RATE, MAX_TTS_SPEECH_RATE)
        }
    }

    suspend fun setZeroActionSandboxEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_ZERO_ACTION_SANDBOX] = enabled }
    }

    suspend fun setMacroFastPathEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_MACRO_FAST_PATH] = enabled }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { it[KEY_ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setCustomRingtone(path: String, displayName: String) {
        dataStore.edit { prefs ->
            prefs[KEY_CUSTOM_RINGTONE_PATH] = path.trim()
            prefs[KEY_CUSTOM_RINGTONE_NAME] = displayName.trim()
        }
    }

    suspend fun setWeatherLocation(city: String, latitude: Double?, longitude: Double?) {
        dataStore.edit { prefs ->
            prefs[KEY_WEATHER_CITY] = city.trim()
            if (latitude != null && longitude != null) {
                prefs[KEY_WEATHER_LATITUDE] = latitude
                prefs[KEY_WEATHER_LONGITUDE] = longitude
            } else {
                prefs.remove(KEY_WEATHER_LATITUDE)
                prefs.remove(KEY_WEATHER_LONGITUDE)
            }
        }
    }

    suspend fun setReviewSpeech(enabled: Boolean) {
        dataStore.edit { it[KEY_REVIEW_SPEECH] = enabled }
    }

    suspend fun setAssistantActionsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_ASSISTANT_ACTIONS_ENABLED] = enabled }
    }

    suspend fun setDndAutomation(disableOnMorning: Boolean, enableOnNight: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DND_AUTO_DISABLE_MORNING] = disableOnMorning
            prefs[KEY_DND_AUTO_ENABLE_NIGHT] = enableOnNight
        }
    }
}
