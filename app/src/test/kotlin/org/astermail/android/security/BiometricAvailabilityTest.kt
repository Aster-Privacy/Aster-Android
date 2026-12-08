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

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricAvailabilityTest {

    @Test
    fun an_undetermined_status_still_offers_biometric_unlock() {
        assertEquals(
            BiometricAvailability.AVAILABLE,
            biometric_availability(BiometricManager.BIOMETRIC_STATUS_UNKNOWN),
        )
        assertEquals(
            BiometricToggleState.READY,
            biometric_toggle_state(true, biometric_availability(BiometricManager.BIOMETRIC_STATUS_UNKNOWN)),
        )
    }

    @Test
    fun a_ready_sensor_offers_biometric_unlock() {
        assertEquals(BiometricAvailability.AVAILABLE, biometric_availability(BiometricManager.BIOMETRIC_SUCCESS))
        assertEquals(BiometricToggleState.READY, biometric_toggle_state(true, BiometricAvailability.AVAILABLE))
    }

    @Test
    fun the_row_explains_why_it_cannot_turn_on() {
        assertEquals(
            BiometricToggleState.NEEDS_ENROLLMENT,
            biometric_toggle_state(true, biometric_availability(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)),
        )
        assertEquals(
            BiometricToggleState.NEEDS_UPDATE,
            biometric_toggle_state(true, biometric_availability(BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED)),
        )
        assertEquals(
            BiometricToggleState.NEEDS_APP_LOCK,
            biometric_toggle_state(false, BiometricAvailability.AVAILABLE),
        )
        assertEquals(
            BiometricToggleState.NEEDS_APP_LOCK,
            biometric_toggle_state(false, BiometricAvailability.NOT_ENROLLED),
        )
    }

    @Test
    fun devices_without_a_strong_sensor_hide_the_row() {
        listOf(
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
        ).forEach { status ->
            assertEquals(BiometricAvailability.UNAVAILABLE, biometric_availability(status))
            assertEquals(BiometricToggleState.HIDDEN, biometric_toggle_state(true, biometric_availability(status)))
            assertEquals(BiometricToggleState.HIDDEN, biometric_toggle_state(false, biometric_availability(status)))
        }
    }

    @Test
    fun only_a_ready_row_may_start_enrollment() {
        BiometricToggleState.entries.forEach { state ->
            val available = state == BiometricToggleState.READY
            assertEquals(
                available,
                may_enroll_biometric_unlock(BiometricEnrollOrigin.SETTINGS_AFTER_PIN, pin_verified = true, biometric_available = available),
            )
        }
    }

    @Test
    fun enrollment_failures_are_reported_but_dismissals_are_not() {
        assertFalse(should_report_biometric_enroll_error(BiometricPrompt.ERROR_USER_CANCELED))
        assertFalse(should_report_biometric_enroll_error(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertFalse(should_report_biometric_enroll_error(BiometricPrompt.ERROR_CANCELED))
        assertTrue(should_report_biometric_enroll_error(BiometricPrompt.ERROR_LOCKOUT))
        assertTrue(should_report_biometric_enroll_error(BiometricPrompt.ERROR_NO_BIOMETRICS))
        assertTrue(should_report_biometric_enroll_error(BiometricPrompt.ERROR_HW_UNAVAILABLE))
        assertTrue(should_report_biometric_enroll_error(BiometricPrompt.ERROR_VENDOR))
    }
}
