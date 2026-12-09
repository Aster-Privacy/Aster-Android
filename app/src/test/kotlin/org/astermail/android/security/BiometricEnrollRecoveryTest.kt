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
package org.astermail.android.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricEnrollRecoveryTest {

    private fun step(code: Int, strongbox: Boolean = true, cancel_retry_left: Boolean = true, resumed: Boolean = true) =
        biometric_enroll_error_step(
            error_code = code,
            allowed_strongbox = strongbox,
            strongbox_available = strongbox,
            cancel_retry_left = cancel_retry_left,
            host_resumed = resumed,
        )

    @Test
    fun a_system_cancel_while_the_app_is_open_retries_once_then_explains() {
        assertEquals(BiometricEnrollStep.RETRY, step(BiometricPrompt.ERROR_CANCELED))
        assertEquals(BiometricEnrollStep.REPORT, step(BiometricPrompt.ERROR_CANCELED, cancel_retry_left = false))
    }

    @Test
    fun a_system_cancel_after_leaving_the_app_stays_quiet() {
        assertEquals(BiometricEnrollStep.QUIET, step(BiometricPrompt.ERROR_CANCELED, resumed = false))
    }

    @Test
    fun a_user_dismissal_stays_quiet() {
        assertEquals(BiometricEnrollStep.QUIET, step(BiometricPrompt.ERROR_USER_CANCELED))
        assertEquals(BiometricEnrollStep.QUIET, step(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
    }

    @Test
    fun a_strongbox_key_fault_falls_back_to_the_standard_keystore() {
        listOf(
            BiometricPrompt.ERROR_HW_UNAVAILABLE,
            BiometricPrompt.ERROR_VENDOR,
            BiometricPrompt.ERROR_UNABLE_TO_PROCESS,
        ).forEach { code ->
            assertEquals("code $code", BiometricEnrollStep.RETRY_WITHOUT_STRONGBOX, step(code))
            assertEquals("code $code", BiometricEnrollStep.REPORT, step(code, strongbox = false))
        }
    }

    @Test
    fun lockout_and_missing_enrollment_are_reported_without_a_key_retry() {
        listOf(
            BiometricPrompt.ERROR_LOCKOUT,
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
            BiometricPrompt.ERROR_NO_BIOMETRICS,
            BiometricPrompt.ERROR_TIMEOUT,
        ).forEach { code ->
            assertEquals("code $code", BiometricEnrollStep.REPORT, step(code))
        }
    }

    @Test
    fun a_declined_strongbox_is_never_requested_again() {
        assertTrue(biometric_key_requests_strongbox(allowed = true, available = true, declined = false))
        assertFalse(biometric_key_requests_strongbox(allowed = true, available = true, declined = true))
        assertFalse(biometric_key_requests_strongbox(allowed = false, available = true, declined = false))
        assertFalse(biometric_key_requests_strongbox(allowed = true, available = false, declined = false))
    }

    @Test
    fun a_temporary_fault_or_a_later_enroll_brings_strongbox_back() {
        val after_hw_busy = strongbox_declined_after(
            declined = false,
            event = strongbox_enroll_event_for_error(BiometricPrompt.ERROR_HW_UNAVAILABLE),
        )
        assertFalse(after_hw_busy)
        assertFalse(strongbox_declined_after(declined = true, event = StrongBoxEnrollEvent.ENROLLED))
        assertEquals(
            StrongBoxEnrollEvent.KEY_FAULT,
            strongbox_enroll_event_for_error(BiometricPrompt.ERROR_VENDOR),
        )
        val after_key_fault = strongbox_declined_after(declined = false, event = StrongBoxEnrollEvent.KEY_FAULT)
        assertTrue(after_key_fault)
        assertTrue(
            biometric_key_requests_strongbox(
                allowed = true,
                available = true,
                declined = strongbox_declined_after(after_key_fault, StrongBoxEnrollEvent.ENROLLED),
            ),
        )
    }

    @Test
    fun weak_only_biometrics_explain_why_the_row_is_off() {
        val weak_only = biometric_availability(
            strong_status = BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            weak_status = BiometricManager.BIOMETRIC_SUCCESS,
        )
        assertEquals(BiometricAvailability.WEAK_ONLY, weak_only)
        assertEquals(BiometricToggleState.WEAK_ONLY, biometric_toggle_state(true, weak_only))
        assertEquals(BiometricToggleState.WEAK_ONLY, biometric_toggle_state(false, weak_only))
        assertFalse(
            may_enroll_biometric_unlock(
                BiometricEnrollOrigin.SETTINGS_AFTER_PIN,
                pin_verified = true,
                biometric_available = biometric_toggle_state(true, weak_only) == BiometricToggleState.READY,
            ),
        )
    }

    @Test
    fun face_only_enrollment_asks_for_a_fingerprint() {
        val face_only = biometric_availability(
            strong_status = BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
            weak_status = BiometricManager.BIOMETRIC_SUCCESS,
        )
        assertEquals(BiometricAvailability.STRONG_NOT_ENROLLED, face_only)
        assertEquals(BiometricToggleState.NEEDS_STRONG_ENROLLMENT, biometric_toggle_state(true, face_only))
    }

    @Test
    fun strong_results_are_unchanged_by_the_weak_check() {
        assertEquals(
            BiometricAvailability.AVAILABLE,
            biometric_availability(BiometricManager.BIOMETRIC_SUCCESS, BiometricManager.BIOMETRIC_SUCCESS),
        )
        assertEquals(
            BiometricAvailability.NOT_ENROLLED,
            biometric_availability(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED),
        )
        assertEquals(
            BiometricAvailability.UNAVAILABLE,
            biometric_availability(BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE, BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE),
        )
    }
}
