package com.unidown.app.engine.security

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.unidown.app.data.prefs.AppPreferences

/**
 * Coordinates BiometricPrompt (strong biometric or device credential) with fallback
 * to the app's SHA-256 Vault PIN when gating access to Private Vault or stealth storage.
 */
object VaultAuthHelper {

    fun findFragmentActivity(context: Context): FragmentActivity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is FragmentActivity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    fun canUseBiometricsOrDeviceCredential(context: Context): Boolean {
        val bm = BiometricManager.from(context)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        return bm.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        context: Context,
        prefs: AppPreferences,
        title: String = "Unlock Private Vault",
        subtitle: String = "Verify your identity to access hidden vault files",
        onAuthenticated: () -> Unit,
        onRequestPinFallback: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val activity = findFragmentActivity(context)
        if (activity == null || !canUseBiometricsOrDeviceCredential(context)) {
            if (prefs.hasVaultPin()) {
                onRequestPinFallback()
            } else {
                onError("Set a Vault PIN in Settings or enroll device lock to protect Private Vault.")
            }
            return
        }

        val executor = ContextCompat.getMainExecutor(context)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onAuthenticated()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (prefs.hasVaultPin() &&
                        (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                            errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS ||
                            errorCode == BiometricPrompt.ERROR_HW_UNAVAILABLE)
                    ) {
                        onRequestPinFallback()
                    } else if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        onError(errString.toString())
                    }
                }
            }
        )

        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators)
            .build()

        prompt.authenticate(promptInfo)
    }
}
