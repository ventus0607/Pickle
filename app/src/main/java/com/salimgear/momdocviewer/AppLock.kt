package com.salimgear.momdocviewer

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.DialogInterface
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/**
 * State of the optional fingerprint app lock (v1.7.2).
 *
 * The very first launch after install/update asks one question ("지문 잠금을 켜시겠어요?").
 * Whatever the answer, [prompted] becomes true and the question is never shown again.
 * Default is OFF: with [enabled] false the app opens straight away with no lock screen.
 * When ON, the app asks for fingerprint / device credential on cold start and when it returns
 * from the background ([afterBackground] clears [unlocked]).
 *
 * Pure Kotlin so the state transitions are unit tested on the host JVM.
 */
data class LockState(
    val prompted: Boolean = false,
    val enabled: Boolean = false,
    val unlocked: Boolean = false
) {
    /** True when the visitor must authenticate before seeing the app. */
    fun needsAuth(deviceSecure: Boolean): Boolean = prompted && enabled && deviceSecure && !unlocked

    /** The one-time first-run question was answered with "켜기" or "사용 안 함". */
    fun afterFirstPrompt(enable: Boolean): LockState =
        LockState(prompted = true, enabled = enable, unlocked = true)

    /** Turned ON later from the main screen. */
    fun afterEnable(): LockState = copy(prompted = true, enabled = true, unlocked = true)

    /** Turned OFF later from the main screen. */
    fun afterDisable(): LockState = copy(enabled = false, unlocked = true)

    /** The user passed the fingerprint / device credential prompt. */
    fun afterUnlocked(): LockState = copy(unlocked = true)

    /** The whole app went to the background: the next visit must unlock again. */
    fun afterBackground(): LockState = if (enabled) copy(unlocked = false) else this

    companion object {
        const val KEY_PROMPTED = "biometric_prompted"
        const val KEY_ENABLED = "biometric_lock"
    }
}

/** Process-wide lock session flag shared by MainActivity and DocumentActivity. */
object AppLock {
    @Volatile
    var unlocked: Boolean = false

    @Volatile
    private var startedActivities: Int = 0

    fun onActivityStarted() {
        startedActivities++
    }

    fun onActivityStopped() {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (startedActivities == 0) unlocked = false
    }

    /** Testing aid: simulates a cold start. */
    fun resetSession() {
        startedActivities = 0
        unlocked = false
    }
}

/**
 * Shows the lock overlay and asks for fingerprint / device credential.
 *
 * Uses the platform BiometricPrompt (API 28+ with device-credential fallback on 29+) and the
 * Keyguard confirm-credential screen on Android 7.0–8.1 — no extra library dependency.
 */
class AppLockController(
    private val activity: AppCompatActivity,
    private val overlay: View,
    private val onStateChanged: (() -> Unit)? = null
) {
    private val prefs = activity.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
    private val hintView: TextView? = overlay.findViewById(R.id.tvLockHint)
    private var prompting = false
    private var pendingSuccess: (() -> Unit)? = null

    // Android 7.0–8.1: 화면 잠금 확인 화면(Keyguard)에서 돌아온 결과
    private val legacyLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) handleAuthSuccess() else handleAuthFailure()
    }

    init {
        overlay.findViewById<View>(R.id.btnUnlock)?.setOnClickListener {
            authenticate(pendingSuccess)
        }
    }

    fun isPrompted(): Boolean = prefs.getBoolean(LockState.KEY_PROMPTED, false)
    fun isEnabled(): Boolean = prefs.getBoolean(LockState.KEY_ENABLED, false)

    fun state(): LockState = LockState(isPrompted(), isEnabled(), AppLock.unlocked)

    fun deviceSecure(): Boolean = try {
        (activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure
    } catch (_: Exception) {
        false
    }

    /** Records the answer to the one-time first-run question. */
    fun markFirstPrompt(enable: Boolean) {
        prefs.edit()
            .putBoolean(LockState.KEY_PROMPTED, true)
            .putBoolean(LockState.KEY_ENABLED, enable)
            .apply()
        AppLock.unlocked = true
        onStateChanged?.invoke()
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(LockState.KEY_PROMPTED, true)
            .putBoolean(LockState.KEY_ENABLED, enabled)
            .apply()
        onStateChanged?.invoke()
    }

    /** Called from Activity.onStart(): lock the screen when needed, otherwise hide it. */
    fun onStart() {
        val st = state()
        if (st.needsAuth(deviceSecure())) {
            showOverlay()
            pendingSuccess = null
            authenticate(null)
        } else {
            overlay.visibility = View.GONE
        }
    }

    fun showOverlay() {
        overlay.visibility = View.VISIBLE
        hintView?.text = activity.getString(R.string.lock_body)
    }

    private fun handleAuthSuccess() {
        prompting = false
        val cb = pendingSuccess
        AppLock.unlocked = true
        overlay.visibility = View.GONE
        onStateChanged?.invoke()
        cb?.invoke()
    }

    private fun handleAuthFailure() {
        prompting = false
        if (overlay.visibility == View.VISIBLE) {
            hintView?.text = activity.getString(R.string.lock_retry)
        }
    }

    /**
     * Asks for fingerprint / device credential. On success [onSuccess] runs (in addition to
     * clearing the lock overlay).
     */
    fun authenticate(onSuccess: (() -> Unit)? = null) {
        pendingSuccess = onSuccess
        if (!deviceSecure()) {
            // No screen lock on the phone: nothing to ask for, never trap the user.
            handleAuthSuccess()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                if (prompting) return
                val builder = BiometricPrompt.Builder(activity)
                    .setTitle(activity.getString(R.string.lock_title))
                    .setSubtitle(activity.getString(R.string.lock_subtitle))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_STRONG or
                            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                } else {
                    builder.setNegativeButton(
                        activity.getString(R.string.cancel),
                        activity.mainExecutor,
                        DialogInterface.OnClickListener { _, _ -> handleAuthFailure() }
                    )
                }
                prompting = true
                builder.build().authenticate(
                    CancellationSignal(),
                    activity.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                            handleAuthSuccess()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            handleAuthFailure()
                        }
                    }
                )
                return
            } catch (_: Throwable) {
                prompting = false
            }
        }
        // Android 7.0–8.1 (or BiometricPrompt unavailable): confirm device credential screen.
        try {
            val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val intent = km.createConfirmDeviceCredentialIntent(
                activity.getString(R.string.lock_title),
                activity.getString(R.string.lock_subtitle)
            )
            if (intent != null) {
                legacyLauncher.launch(intent)
            } else {
                handleAuthFailure()
            }
        } catch (_: Exception) {
            handleAuthFailure()
        }
    }
}
