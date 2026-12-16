package com.amadeus.kurisu.core.llm

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class UserProfile(
    val userName: String = "",
    val userBio: String = ""
) {
    fun isEmpty(): Boolean = userName.isBlank() && userBio.isBlank()
}

/**
 * Local DataStore persistence for the user's profile (`userName` and free-form `userBio`)
 * injected into `[PROFILO UTENTE]` inside the Gemini system instruction only when populated.
 */
@Singleton
class UserProfileRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {

    companion object {
        val KEY_USER_NAME = stringPreferencesKey("user_profile_name")
        val KEY_USER_BIO = stringPreferencesKey("user_profile_bio")

        const val MAX_USER_NAME_CHARS = 80
        const val MAX_USER_BIO_CHARS = 1_500

        fun sanitizeName(raw: String): String =
            raw.trim().take(MAX_USER_NAME_CHARS)

        fun sanitizeBio(raw: String): String =
            raw.trim().take(MAX_USER_BIO_CHARS)

        fun formatPromptBlock(profile: UserProfile): String? {
            val safeName = sanitizeName(profile.userName)
            val safeBio = sanitizeBio(profile.userBio)
            if (safeName.isEmpty() && safeBio.isEmpty()) return null

            val sb = StringBuilder()
            if (safeName.isNotEmpty()) {
                sb.append("- Nome o nickname dell'utente: ").append(safeName)
            }
            if (safeBio.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append("- Chi è, passioni, contesto e preferenze: ").append(safeBio)
            }
            return sb.toString()
        }
    }

    val profileFlow: Flow<UserProfile> = dataStore.data.map { prefs ->
        UserProfile(
            userName = prefs[KEY_USER_NAME].orEmpty(),
            userBio = prefs[KEY_USER_BIO].orEmpty()
        )
    }

    suspend fun getSnapshot(): UserProfile = profileFlow.first()

    suspend fun saveProfile(userName: String, userBio: String) {
        val safeName = sanitizeName(userName)
        val safeBio = sanitizeBio(userBio)
        dataStore.edit { prefs ->
            prefs[KEY_USER_NAME] = safeName
            prefs[KEY_USER_BIO] = safeBio
        }
    }
}
