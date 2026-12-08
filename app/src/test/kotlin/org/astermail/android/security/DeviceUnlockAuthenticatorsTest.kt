// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceUnlockAuthenticatorsTest {

    private fun authenticators(
        sdk_int: Int,
        binds_cipher: Boolean = false,
        key_accepts_biometric: Boolean = true,
        biometric_available: Boolean = true,
    ): Int = DeviceCredentialPolicy.unlock_authenticators(
        route = DeviceCredentialPolicy.route(sdk_int),
        binds_cipher = binds_cipher,
        key_accepts_biometric = key_accepts_biometric,
        biometric_available = biometric_available,
    )

    @Test
    fun `fingerprint and screen lock are both offered on Android 11 and later`() {
        for (sdk in 30..36) {
            assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, authenticators(sdk))
        }
    }

    @Test
    fun `older Android versions keep the screen lock only combination`() {
        for (sdk in 26..29) {
            assertEquals(DEVICE_CREDENTIAL, authenticators(sdk))
        }
    }

    @Test
    fun `a key that only accepts the screen lock never offers fingerprint`() {
        assertEquals(DEVICE_CREDENTIAL, authenticators(35, key_accepts_biometric = false))
    }

    @Test
    fun `no enrolled strong biometric keeps the screen lock only combination`() {
        assertEquals(DEVICE_CREDENTIAL, authenticators(35, biometric_available = false))
    }

    @Test
    fun `a prompt bound to a per use key stays on the screen lock`() {
        assertEquals(DEVICE_CREDENTIAL, authenticators(35, binds_cipher = true))
    }

    @Test
    fun `weak biometrics are never offered`() {
        for (sdk in 26..36) {
            for (accepts in listOf(true, false)) {
                for (available in listOf(true, false)) {
                    val selected = authenticators(sdk, key_accepts_biometric = accepts, biometric_available = available)
                    assertEquals(0, selected and BIOMETRIC_WEAK and BIOMETRIC_STRONG.inv())
                    assertTrue(selected and DEVICE_CREDENTIAL != 0)
                }
            }
        }
    }

    @Test
    fun `a screen lock only key is rebound once a fingerprint is available`() {
        assertTrue(
            DeviceCredentialPolicy.should_rebind_with_biometric(
                DeviceCredentialRoute.BIOMETRIC_PROMPT,
                key_accepts_biometric = false,
                biometric_available = true,
            ),
        )
    }

    @Test
    fun `no rebind when the key already accepts fingerprint or none is available`() {
        assertFalse(
            DeviceCredentialPolicy.should_rebind_with_biometric(
                DeviceCredentialRoute.BIOMETRIC_PROMPT,
                key_accepts_biometric = true,
                biometric_available = true,
            ),
        )
        assertFalse(
            DeviceCredentialPolicy.should_rebind_with_biometric(
                DeviceCredentialRoute.BIOMETRIC_PROMPT,
                key_accepts_biometric = false,
                biometric_available = false,
            ),
        )
        assertFalse(
            DeviceCredentialPolicy.should_rebind_with_biometric(
                DeviceCredentialRoute.KEYGUARD_CONFIRM,
                key_accepts_biometric = false,
                biometric_available = true,
            ),
        )
    }
}
