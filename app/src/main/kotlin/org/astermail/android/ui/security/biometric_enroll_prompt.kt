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

import android.content.Context
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import javax.crypto.Cipher
import org.astermail.android.R
import org.astermail.android.util.run_off_main
import org.astermail.android.security.BiometricEnrollOrigin
import org.astermail.android.security.BiometricEnrollStep
import org.astermail.android.security.BiometricGatePreparation
import org.astermail.android.security.BiometricUnlockGate
import org.astermail.android.security.StrongBoxEnrollEvent
import org.astermail.android.security.biometric_enroll_error_step
import org.astermail.android.security.may_enroll_biometric_unlock
import org.astermail.android.security.strongbox_enroll_event_for_error

fun launch_biometric_enroll(
    activity: FragmentActivity,
    origin: BiometricEnrollOrigin,
    pin_verified: Boolean,
    biometric_available: Boolean,
    allow_strongbox: Boolean = true,
    cancel_retry_left: Boolean = true,
    on_failure: (CharSequence?) -> Unit = {},
    on_finished: (Boolean) -> Unit,
) {
    if (!may_enroll_biometric_unlock(origin, pin_verified, biometric_available)) {
        on_finished(false)
        return
    }
    val app_context = activity.applicationContext
    fun relaunch(strongbox: Boolean, cancel_retry: Boolean) {
        launch_biometric_enroll(
            activity,
            origin,
            pin_verified,
            biometric_available,
            allow_strongbox = strongbox,
            cancel_retry_left = cancel_retry,
            on_failure = on_failure,
            on_finished = on_finished,
        )
    }
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(activity.getString(R.string.app_lock_use_biometric))
        .setSubtitle(activity.getString(R.string.app_lock_biometric_subtitle))
        .setNegativeButtonText(activity.getString(R.string.cancel))
        .setAllowedAuthenticators(BIOMETRIC_STRONG)
        .setConfirmationRequired(false)
        .build()
    activity.after_prompt_closed(wait_for_focus = true) {
        run_off_main(work = { prepare_biometric_enroll(app_context, allow_strongbox) }) { prepared ->
            val strongbox_in_use = prepared.strongbox_in_use
            val cipher = prepared.cipher
            if (cipher == null) {
                if (strongbox_in_use) {
                    relaunch(strongbox = false, cancel_retry = cancel_retry_left)
                } else {
                    on_failure(null)
                    on_finished(false)
                }
                return@run_off_main
            }
            if (!activity.can_show_prompt()) {
                run_off_main(work = { BiometricUnlockGate.reset(app_context) }) { on_finished(false) }
                return@run_off_main
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val confirmed = result.cryptoObject?.cipher ?: cipher
                    run_off_main(work = { finish_biometric_enroll(app_context, confirmed, strongbox_in_use) }) { ok ->
                        if (!ok && strongbox_in_use) {
                            relaunch(strongbox = false, cancel_retry = cancel_retry_left)
                        } else {
                            if (!ok) on_failure(null)
                            on_finished(ok)
                        }
                    }
                }

                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    val step = biometric_enroll_error_step(
                        error_code = code,
                        allowed_strongbox = allow_strongbox,
                        strongbox_available = strongbox_in_use,
                        cancel_retry_left = cancel_retry_left,
                        host_resumed = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                    )
                    run_off_main(
                        work = {
                            BiometricUnlockGate.reset(app_context)
                            if (step == BiometricEnrollStep.RETRY_WITHOUT_STRONGBOX) {
                                BiometricUnlockGate.record_strongbox_event(app_context, strongbox_enroll_event_for_error(code))
                            }
                        },
                    ) {
                        when (step) {
                            BiometricEnrollStep.RETRY -> relaunch(strongbox = allow_strongbox, cancel_retry = false)
                            BiometricEnrollStep.RETRY_WITHOUT_STRONGBOX -> relaunch(strongbox = false, cancel_retry = cancel_retry_left)
                            BiometricEnrollStep.REPORT -> {
                                on_failure(message)
                                on_finished(false)
                            }
                            BiometricEnrollStep.QUIET -> on_finished(false)
                        }
                    }
                }
            }
            try {
                BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
                    .authenticate(info, BiometricPrompt.CryptoObject(cipher))
            } catch (t: Throwable) {
                run_off_main(work = { BiometricUnlockGate.reset(app_context) }) {
                    on_failure(null)
                    on_finished(false)
                }
            }
        }
    }
}

private class PreparedBiometricEnroll(val strongbox_in_use: Boolean, val cipher: Cipher?)

private fun prepare_biometric_enroll(context: Context, allow_strongbox: Boolean): PreparedBiometricEnroll {
    val strongbox_in_use = allow_strongbox && BiometricUnlockGate.uses_strongbox(context)
    val preparation = BiometricUnlockGate.prepare_enroll(context, allow_strongbox)
    val cipher = (preparation as? BiometricGatePreparation.Enroll)?.cipher
    if (cipher == null && strongbox_in_use) {
        BiometricUnlockGate.record_strongbox_event(context, StrongBoxEnrollEvent.KEY_FAULT)
    }
    return PreparedBiometricEnroll(strongbox_in_use, cipher)
}

private fun finish_biometric_enroll(context: Context, cipher: Cipher, strongbox_in_use: Boolean): Boolean {
    val ok = BiometricUnlockGate.complete_enroll(context, cipher)
    if (!ok) {
        BiometricUnlockGate.reset(context)
        if (strongbox_in_use) BiometricUnlockGate.record_strongbox_event(context, StrongBoxEnrollEvent.KEY_FAULT)
    }
    return ok
}
