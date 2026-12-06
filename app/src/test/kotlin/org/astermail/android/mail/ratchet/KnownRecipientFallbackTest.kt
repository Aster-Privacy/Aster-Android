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

package org.astermail.android.mail.ratchet

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownRecipientFallbackTest {

    private val known = "kchaos@aster.cx"
    private val stranger = "new@aster.cx"

    private suspend fun seal(
        failure: RatchetEncryptionException,
        recipients: List<String> = listOf(known, stranger),
        on_pgp: () -> Unit,
    ): Result<String?> = runCatching {
        seal_internal_body_granted(
            recipients = recipients,
            allow_non_post_quantum = true,
            seal_ratchet = { throw failure },
            seal_pgp = {
                on_pgp()
                "pgp"
            },
            is_known_recipient = { it == known },
        )
    }

    @Test
    fun `an unverified bundle for a known recipient is refused instead of sealed with pgp`() = runTest {
        var sealed_with_pgp = false
        val result = seal(UnverifiedPrekeyBundleException(known)) { sealed_with_pgp = true }
        assertTrue(result.exceptionOrNull() is UnverifiedPrekeyBundleException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `a lane without a post quantum key for a known recipient is refused instead of sealed with pgp`() = runTest {
        var sealed_with_pgp = false
        val result = seal(RecoveryLaneDowngradeException(known)) { sealed_with_pgp = true }
        assertTrue(result.exceptionOrNull() is RecoveryLaneDowngradeException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `a failure with no named recipient is refused when any recipient is known`() = runTest {
        var sealed_with_pgp = false
        val result = seal(UnverifiedPrekeyBundleException(null)) { sealed_with_pgp = true }
        assertTrue(result.exceptionOrNull() is UnverifiedPrekeyBundleException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `a first contact failure is refused when a known recipient shares the envelope`() = runTest {
        var sealed_with_pgp = false
        val result = seal(UnverifiedPrekeyBundleException(stranger)) { sealed_with_pgp = true }
        assertTrue(result.exceptionOrNull() is UnverifiedPrekeyBundleException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an entry missing for a first contact is refused when a known recipient shares the envelope`() = runTest {
        var sealed_with_pgp = false
        val result = seal(RecipientEntryMissingException(stranger)) { sealed_with_pgp = true }
        assertTrue(result.exceptionOrNull() is RecipientEntryMissingException)
        assertFalse(sealed_with_pgp)
    }

    @Test
    fun `an unverified bundle for a first contact still falls back to pgp`() = runTest {
        var sealed_with_pgp = false
        val result = seal(UnverifiedPrekeyBundleException(stranger), listOf(stranger)) { sealed_with_pgp = true }
        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `a lane that cannot be sealed for a first contact falls back to pgp`() = runTest {
        var sealed_with_pgp = false
        val result = seal(RecoveryLaneSealFailedException(stranger, null), listOf(stranger)) { sealed_with_pgp = true }
        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)
    }

    @Test
    fun `a lane that cannot be sealed for a known recipient is refused instead of sealed with pgp`() = runTest {
        var sealed_with_pgp = false
        val result = seal(RecoveryLaneSealFailedException(known, null)) { sealed_with_pgp = true }
        assertTrue(result.exceptionOrNull() is RecoveryLaneSealFailedException)
        assertFalse(sealed_with_pgp)
    }
}
