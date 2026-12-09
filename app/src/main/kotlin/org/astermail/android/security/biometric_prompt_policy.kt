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

package org.astermail.android.security

import androidx.biometric.BiometricPrompt

enum class BiometricErrorOutcome { IGNORE, SHOW_MESSAGE, SHOW_MESSAGE_AND_HIDE }

enum class BiometricLaunchBlock { NONE, NO_HOST, NOT_RESUMED, STATE_SAVED }

fun biometric_error_outcome(code: Int): BiometricErrorOutcome = when (code) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    -> BiometricErrorOutcome.IGNORE
    BiometricPrompt.ERROR_HW_NOT_PRESENT,
    BiometricPrompt.ERROR_HW_UNAVAILABLE,
    BiometricPrompt.ERROR_NO_BIOMETRICS,
    BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED,
    -> BiometricErrorOutcome.SHOW_MESSAGE_AND_HIDE
    else -> BiometricErrorOutcome.SHOW_MESSAGE
}

fun biometric_error_message(platform_message: CharSequence?, fallback: String): String =
    platform_message?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

fun biometric_launch_block(has_host: Boolean, resumed: Boolean, state_saved: Boolean): BiometricLaunchBlock = when {
    !has_host -> BiometricLaunchBlock.NO_HOST
    !resumed -> BiometricLaunchBlock.NOT_RESUMED
    state_saved -> BiometricLaunchBlock.STATE_SAVED
    else -> BiometricLaunchBlock.NONE
}

fun should_auto_prompt_biometric(
    armed: Boolean,
    resumed: Boolean,
    biometric_available: Boolean,
    biometric_enrolled: Boolean,
): Boolean = armed && resumed && biometric_available && biometric_enrolled

fun should_rearm_auto_prompt(started: Boolean): Boolean = !started

fun should_retry_biometric_enroll_without_strongbox(
    allowed_strongbox: Boolean,
    strongbox_available: Boolean,
    error_code: Int,
): Boolean = allowed_strongbox && strongbox_available &&
    biometric_error_outcome(error_code) != BiometricErrorOutcome.IGNORE &&
    error_code !in ENROLL_ERRORS_UNRELATED_TO_KEY

private val ENROLL_ERRORS_UNRELATED_TO_KEY = setOf(
    BiometricPrompt.ERROR_CANCELED,
    BiometricPrompt.ERROR_LOCKOUT,
    BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
    BiometricPrompt.ERROR_TIMEOUT,
    BiometricPrompt.ERROR_NO_BIOMETRICS,
    BiometricPrompt.ERROR_HW_NOT_PRESENT,
    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
    BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED,
)

enum class BiometricEnrollStep { QUIET, REPORT, RETRY, RETRY_WITHOUT_STRONGBOX }

fun biometric_enroll_error_step(
    error_code: Int,
    allowed_strongbox: Boolean,
    strongbox_available: Boolean,
    cancel_retry_left: Boolean,
    host_resumed: Boolean,
): BiometricEnrollStep = when {
    biometric_error_outcome(error_code) == BiometricErrorOutcome.IGNORE -> BiometricEnrollStep.QUIET
    error_code == BiometricPrompt.ERROR_CANCELED -> when {
        !host_resumed -> BiometricEnrollStep.QUIET
        cancel_retry_left -> BiometricEnrollStep.RETRY
        else -> BiometricEnrollStep.REPORT
    }
    should_retry_biometric_enroll_without_strongbox(allowed_strongbox, strongbox_available, error_code) ->
        BiometricEnrollStep.RETRY_WITHOUT_STRONGBOX
    else -> BiometricEnrollStep.REPORT
}

enum class StrongBoxEnrollEvent { KEY_FAULT, TEMPORARY_FAULT, ENROLLED }

private val TEMPORARY_ENROLL_ERRORS = setOf(
    BiometricPrompt.ERROR_HW_UNAVAILABLE,
    BiometricPrompt.ERROR_UNABLE_TO_PROCESS,
)

fun strongbox_enroll_event_for_error(error_code: Int): StrongBoxEnrollEvent =
    if (error_code in TEMPORARY_ENROLL_ERRORS) StrongBoxEnrollEvent.TEMPORARY_FAULT else StrongBoxEnrollEvent.KEY_FAULT

fun strongbox_declined_after(declined: Boolean, event: StrongBoxEnrollEvent): Boolean = when (event) {
    StrongBoxEnrollEvent.KEY_FAULT -> true
    StrongBoxEnrollEvent.TEMPORARY_FAULT -> declined
    StrongBoxEnrollEvent.ENROLLED -> false
}
