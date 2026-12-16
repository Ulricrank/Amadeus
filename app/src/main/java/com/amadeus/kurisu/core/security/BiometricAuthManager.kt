package com.amadeus.kurisu.core.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class BiometricAuthManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val biometricManager = BiometricManager.from(context)

    /**
     * Returns true if the device supports biometric or device-credential authentication.
     */
    fun canAuthenticate(): Boolean {
        val result = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Shows a biometric prompt and suspends until the user authenticates or cancels.
     * Falls back to device credential (PIN/pattern/password) if biometrics unavailable.
     */
    suspend fun authenticate(activity: FragmentActivity): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val executor = ContextCompat.getMainExecutor(activity)

            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult
                ) {
                    if (continuation.isActive) continuation.resume(Result.success(Unit))
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (continuation.isActive) {
                        continuation.resume(
                            Result.failure(
                                SecurityException("Biometric error [$errorCode]: $errString")
                            )
                        )
                    }
                }

                override fun onAuthenticationFailed() {
                    // Single attempt failed — do not resume yet, let the user retry
                }
            }

            val prompt = BiometricPrompt(activity, executor, callback)

            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Accesso ad Amadeus System")
                .setSubtitle("Autenticazione richiesta")
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                // setNegativeButtonText is mutually exclusive with DEVICE_CREDENTIAL fallback
                .build()

            continuation.invokeOnCancellation { prompt.cancelAuthentication() }

            prompt.authenticate(promptInfo)
        }
}
