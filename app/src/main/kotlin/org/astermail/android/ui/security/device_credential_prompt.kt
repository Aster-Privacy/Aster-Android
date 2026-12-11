//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import org.astermail.android.security.AppLockStore
import org.astermail.android.util.run_off_main
import org.astermail.android.security.BiometricGatePreparation
import org.astermail.android.security.DeviceCredentialPolicy
import org.astermail.android.security.DeviceCredentialResult
import org.astermail.android.security.DeviceCredentialRoute
import org.astermail.android.security.DeviceCredentialUnlockGate

private val confirm_request_counter = AtomicInteger(0)

fun has_strong_biometric(context: Context): Boolean = runCatching {
    BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
}.getOrDefault(false)

fun has_secure_screen_lock(context: Context): Boolean =
    runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true }.getOrDefault(false)

private fun prompt_error_result(code: Int): DeviceCredentialResult = when (code) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    BiometricPrompt.ERROR_CANCELED,
    -> DeviceCredentialResult.CANCELED
    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
    BiometricPrompt.ERROR_HW_NOT_PRESENT,
    BiometricPrompt.ERROR_HW_UNAVAILABLE,
    -> DeviceCredentialResult.UNAVAILABLE
    else -> DeviceCredentialResult.FAILED
}

fun launch_device_credential(
    activity: FragmentActivity,
    store: AppLockStore,
    title: String,
    subtitle: String?,
    bound_cipher: Cipher?,
    on_confirmed: (Cipher?) -> DeviceCredentialResult,
    on_result: (DeviceCredentialResult) -> Unit,
    allowed_authenticators: Int = DEVICE_CREDENTIAL,
) {
    if (!has_secure_screen_lock(activity)) {
        on_result(DeviceCredentialResult.UNAVAILABLE)
        return
    }
    fun finish(cipher: Cipher?) = run_off_main(
        work = { runCatching { on_confirmed(cipher) }.getOrDefault(DeviceCredentialResult.FAILED) },
        on_done = on_result,
    )
    val route = DeviceCredentialPolicy.route(Build.VERSION.SDK_INT)
    if (route == DeviceCredentialRoute.BIOMETRIC_PROMPT) {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .apply { if (subtitle != null) setSubtitle(subtitle) }
            .setAllowedAuthenticators(allowed_authenticators)
            .build()
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                store.end_external_flow()
                finish(if (bound_cipher == null) null else result.cryptoObject?.cipher ?: bound_cipher)
            }

            override fun onAuthenticationError(code: Int, message: CharSequence) {
                store.end_external_flow()
                on_result(prompt_error_result(code))
            }
        }
        store.begin_external_flow()
        activity.after_prompt_closed {
            try {
                val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
                if (bound_cipher != null) prompt.authenticate(info, BiometricPrompt.CryptoObject(bound_cipher))
                else prompt.authenticate(info)
            } catch (t: Throwable) {
                store.end_external_flow()
                on_result(DeviceCredentialResult.FAILED)
            }
        }
        return
    }
    val keyguard = activity.getSystemService(KeyguardManager::class.java)
    @Suppress("DEPRECATION")
    val intent = runCatching { keyguard?.createConfirmDeviceCredentialIntent(title, subtitle) }.getOrNull()
    if (intent == null) {
        on_result(DeviceCredentialResult.UNAVAILABLE)
        return
    }
    val key = "aster_app_lock_confirm_" + confirm_request_counter.incrementAndGet()
    val holder = arrayOfNulls<androidx.activity.result.ActivityResultLauncher<android.content.Intent>>(1)
    val launcher = activity.activityResultRegistry.register(key, ActivityResultContracts.StartActivityForResult()) { result ->
        holder[0]?.unregister()
        store.end_external_flow()
        if (result.resultCode != Activity.RESULT_OK) {
            on_result(DeviceCredentialResult.CANCELED)
            return@register
        }
        finish(null)
    }
    holder[0] = launcher
    store.begin_external_flow()
    try {
        launcher.launch(intent)
    } catch (t: Throwable) {
        launcher.unregister()
        on_result(DeviceCredentialResult.FAILED)
    }
}

fun launch_device_unlock(
    activity: FragmentActivity,
    store: AppLockStore,
    title: String,
    subtitle: String?,
    unlock_session: Boolean,
    on_result: (DeviceCredentialResult) -> Unit,
) {
    val app_context = activity.applicationContext
    val route = DeviceCredentialPolicy.route(Build.VERSION.SDK_INT)
    run_off_main(work = { prepare_device_unlock(app_context, route) }) { prepared ->
        when {
            prepared == null -> on_result(DeviceCredentialResult.UNAVAILABLE)
            !activity.can_show_prompt() -> on_result(DeviceCredentialResult.CANCELED)
            else -> show_device_unlock(activity, store, title, subtitle, unlock_session, route, prepared, on_result)
        }
    }
}

private class PreparedDeviceUnlock(
    val binds_cipher: Boolean,
    val bound_cipher: Cipher?,
    val biometric_available: Boolean,
    val key_accepts_biometric: Boolean,
)

private fun prepare_device_cipher(context: Context): Cipher? =
    (DeviceCredentialUnlockGate.prepare_unlock(context) as? BiometricGatePreparation.Verify)?.cipher

private fun prepare_device_unlock(context: Context, route: DeviceCredentialRoute): PreparedDeviceUnlock? {
    if (!DeviceCredentialUnlockGate.is_enrolled(context)) return null
    val binds_cipher = DeviceCredentialPolicy.binds_cipher_to_prompt(route, DeviceCredentialUnlockGate.has_per_use_key(context))
    val biometric_available = has_strong_biometric(context)
    val key_accepts_biometric = DeviceCredentialUnlockGate.accepts_biometric(context)
    val bound_cipher = if (binds_cipher) prepare_device_cipher(context) ?: return null else null
    return PreparedDeviceUnlock(binds_cipher, bound_cipher, biometric_available, key_accepts_biometric)
}

private fun show_device_unlock(
    activity: FragmentActivity,
    store: AppLockStore,
    title: String,
    subtitle: String?,
    unlock_session: Boolean,
    route: DeviceCredentialRoute,
    prepared: PreparedDeviceUnlock,
    on_result: (DeviceCredentialResult) -> Unit,
) {
    val app_context = activity.applicationContext
    launch_device_credential(
        activity = activity,
        store = store,
        title = title,
        subtitle = subtitle,
        bound_cipher = prepared.bound_cipher,
        on_confirmed = { confirmed ->
            val cipher = confirmed ?: prepare_device_cipher(app_context)
            when {
                cipher == null -> DeviceCredentialResult.UNAVAILABLE
                store.complete_device_unlock(cipher, unlock_session) -> {
                    if (DeviceCredentialPolicy.should_rebind_with_biometric(route, prepared.key_accepts_biometric, prepared.biometric_available)) {
                        runCatching { DeviceCredentialUnlockGate.rebind_with_biometric(app_context) }
                    }
                    DeviceCredentialResult.SUCCESS
                }
                else -> DeviceCredentialResult.FAILED
            }
        },
        on_result = on_result,
        allowed_authenticators = DeviceCredentialPolicy.unlock_authenticators(
            route = route,
            binds_cipher = prepared.binds_cipher,
            key_accepts_biometric = prepared.key_accepts_biometric,
            biometric_available = prepared.biometric_available,
        ),
    )
}

fun launch_device_lock_setup(
    activity: FragmentActivity,
    store: AppLockStore,
    title: String,
    subtitle: String?,
    on_result: (DeviceCredentialResult) -> Unit,
) {
    val app_context = activity.applicationContext
    val lock_key = store.new_device_lock_key()
    if (lock_key == null) {
        on_result(DeviceCredentialResult.UNAVAILABLE)
        return
    }
    launch_device_credential(
        activity = activity,
        store = store,
        title = title,
        subtitle = subtitle,
        bound_cipher = null,
        on_confirmed = { finish_device_lock_setup(app_context, store, lock_key) },
        on_result = { result ->
            lock_key.fill(0)
            if (result == DeviceCredentialResult.SUCCESS) {
                on_result(result)
            } else {
                run_off_main(
                    work = {
                        if (!store.is_device_mode()) runCatching { DeviceCredentialUnlockGate.reset(app_context) }
                    },
                ) { on_result(result) }
            }
        },
    )
}

private fun finish_device_lock_setup(context: Context, store: AppLockStore, lock_key: ByteArray): DeviceCredentialResult {
    var prepared = false
    for (allow_strongbox in DeviceCredentialPolicy.enroll_strongbox_attempts(DeviceCredentialUnlockGate.uses_strongbox(context))) {
        val cipher = (DeviceCredentialUnlockGate.prepare_enroll(context, allow_strongbox) as? BiometricGatePreparation.Enroll)?.cipher
            ?: continue
        prepared = true
        if (store.setup_device(cipher, lock_key.copyOf())) return DeviceCredentialResult.SUCCESS
    }
    return if (prepared) DeviceCredentialResult.FAILED else DeviceCredentialResult.UNAVAILABLE
}
