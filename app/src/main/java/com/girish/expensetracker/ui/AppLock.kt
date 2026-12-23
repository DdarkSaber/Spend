package com.girish.expensetracker.ui

import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf

/**
 * Optional lock: after the app has been in the background for 30 seconds (or on a fresh start) it asks for the
 * fingerprint, face or phone PIN. Uses Android's own prompt, so no extra library and nothing is stored by the app.
 */
internal class AppLock(private val activity: ComponentActivity) {

    private val prefs = activity.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
    private var hiddenAt = 0L

    val enabled = mutableStateOf(prefs.getBoolean(KEY, false))
    val locked = mutableStateOf(enabled.value)
    /** With the lock on, screenshots are blocked unless the owner allows them. */
    val screenshots = mutableStateOf(prefs.getBoolean(KEY_SCREENSHOTS, false))

    fun onStop() {
        hiddenAt = SystemClock.elapsedRealtime()
        // A prompt left open in the background is cancelled by the system; forget it so the next start asks again.
        showing?.cancel()
        showing = null
    }

    fun onStart() {
        if (enabled.value && hiddenAt > 0 && SystemClock.elapsedRealtime() - hiddenAt > GRACE_MS) locked.value = true
        if (locked.value) unlock()
        hideFromRecents(enabled.value)
    }

    fun unlock() {
        // With no screen lock there is nothing to unlock with: open, and turn the lock off.
        if (!activity.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            locked.value = false
            if (enabled.value) save(false)
            return
        }
        prompt("Unlock Spend") { locked.value = false }
    }

    /** Turning it on asks once, so the owner knows their fingerprint/PIN works; turning it off asks too, so nobody holding the open phone can. */
    fun setEnabled(on: Boolean) {
        if (!on) return if (activity.getSystemService(KeyguardManager::class.java).isDeviceSecure) prompt("Turn off app lock") { save(false) } else save(false)
        if (!activity.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            Toast.makeText(activity, "Set a screen lock (PIN, pattern or fingerprint) in phone settings first", Toast.LENGTH_LONG).show()
            return
        }
        prompt("Turn on app lock") { save(true) }
    }

    fun allowScreenshots(on: Boolean) {
        prefs.edit().putBoolean(KEY_SCREENSHOTS, on).apply()
        screenshots.value = on
        hideFromRecents(enabled.value)
    }

    private fun save(on: Boolean) {
        prefs.edit().putBoolean(KEY, on).apply()
        enabled.value = on
        hideFromRecents(on)
    }

    /** With the lock on, the recent-apps preview doesn't show your spending either. */
    private fun hideFromRecents(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!on)
        // With the lock on, screenshots and screen recording show nothing either, unless the owner allowed them.
        if (on && !screenshots.value) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    /**
     * If the combined prompt can't open, the phone PIN alone is asked for. A failure never unlocks: the app stays on the
     * lock screen, where Unlock tries again (a phone with no screen lock at all is handled in [unlock]).
     */
    private fun prompt(title: String, onSuccess: () -> Unit) {
        runCatching { show(title, onSuccess) }.recoverCatching { showing = null; show(title, onSuccess, pinOnly = true) }.onFailure {
            showing = null
            Toast.makeText(activity, "Couldn't show the unlock prompt", Toast.LENGTH_SHORT).show()
        }
    }

    // The prompt on screen now, if any: a second one (app start + an Unlock tap) would cancel the first silently.
    private var showing: CancellationSignal? = null

    private fun show(title: String, onSuccess: () -> Unit, pinOnly: Boolean = false) {
        if (showing != null) return
        val signal = CancellationSignal()
        showing = signal
        BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setAllowedAuthenticators(if (pinOnly) DEVICE_CREDENTIAL else BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
            .authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    showing = null
                    onSuccess()
                }

                // Closed without success (cancelled, another window took over, too many tries): say why, so the
                // Unlock button never looks dead; tapping it again opens a fresh prompt.
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    showing = null
                    // No fingerprint or face enrolled, or the sensor is busy or missing: ask for the phone PIN alone.
                    if (errorCode in useThePin && !pinOnly) {
                        runCatching { show(title, onSuccess, pinOnly = true) }.onFailure { showing = null }
                        return
                    }
                    // The screen lock itself was removed: there is nothing left to unlock with.
                    if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL && !activity.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
                        locked.value = false
                        save(false)
                        Toast.makeText(activity, "App lock turned off: this phone has no screen lock to unlock with", Toast.LENGTH_LONG).show()
                        return
                    }
                    if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                        Toast.makeText(activity, errString ?: "Couldn't unlock", Toast.LENGTH_SHORT).show()
                    }
                }
            })
    }

    private companion object {
        val useThePin = setOf(
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
        )
        const val KEY = "lock"
        const val KEY_SCREENSHOTS = "lock_screenshots"
        const val GRACE_MS = 30_000L
    }
}
