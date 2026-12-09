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

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt

enum class BiometricAvailability { AVAILABLE, NOT_ENROLLED, STRONG_NOT_ENROLLED, WEAK_ONLY, UPDATE_REQUIRED, UNAVAILABLE }

enum class BiometricToggleState { HIDDEN, WEAK_ONLY, NEEDS_APP_LOCK, NEEDS_ENROLLMENT, NEEDS_STRONG_ENROLLMENT, NEEDS_UPDATE, READY }

fun biometric_availability(status: Int): BiometricAvailability = when (status) {
    BiometricManager.BIOMETRIC_SUCCESS,
    BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
    -> BiometricAvailability.AVAILABLE
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NOT_ENROLLED
    BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> BiometricAvailability.UPDATE_REQUIRED
    else -> BiometricAvailability.UNAVAILABLE
}

fun biometric_availability(strong_status: Int, weak_status: Int): BiometricAvailability {
    val strong = biometric_availability(strong_status)
    val weak_ready = weak_status == BiometricManager.BIOMETRIC_SUCCESS
    return when {
        strong == BiometricAvailability.NOT_ENROLLED && weak_ready -> BiometricAvailability.STRONG_NOT_ENROLLED
        strong == BiometricAvailability.UNAVAILABLE && weak_ready -> BiometricAvailability.WEAK_ONLY
        else -> strong
    }
}

fun biometric_toggle_state(app_lock_enabled: Boolean, availability: BiometricAvailability): BiometricToggleState = when {
    availability == BiometricAvailability.UNAVAILABLE -> BiometricToggleState.HIDDEN
    availability == BiometricAvailability.WEAK_ONLY -> BiometricToggleState.WEAK_ONLY
    !app_lock_enabled -> BiometricToggleState.NEEDS_APP_LOCK
    availability == BiometricAvailability.NOT_ENROLLED -> BiometricToggleState.NEEDS_ENROLLMENT
    availability == BiometricAvailability.STRONG_NOT_ENROLLED -> BiometricToggleState.NEEDS_STRONG_ENROLLMENT
    availability == BiometricAvailability.UPDATE_REQUIRED -> BiometricToggleState.NEEDS_UPDATE
    else -> BiometricToggleState.READY
}

fun should_report_biometric_enroll_error(code: Int): Boolean =
    biometric_error_outcome(code) != BiometricErrorOutcome.IGNORE &&
        code != BiometricPrompt.ERROR_CANCELED

fun strong_biometric_availability(context: Context): BiometricAvailability = runCatching {
    val manager = BiometricManager.from(context)
    val strong = manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    val weak = if (biometric_availability(strong) == BiometricAvailability.AVAILABLE) {
        strong
    } else {
        runCatching { manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) }
            .getOrDefault(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE)
    }
    biometric_availability(strong, weak)
}.getOrDefault(BiometricAvailability.UNAVAILABLE)

fun strong_biometric_usable(context: Context): Boolean =
    strong_biometric_availability(context) == BiometricAvailability.AVAILABLE
