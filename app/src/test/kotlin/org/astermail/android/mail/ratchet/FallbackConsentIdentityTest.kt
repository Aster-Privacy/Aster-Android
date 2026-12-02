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
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackConsentIdentityTest {

    private val recipient_email = "kchaos@aster.cx"
    private val co_recipient = "friend@aster.cx"

    private suspend fun seal_with(
        consent: Map<String, String>,
        current: Map<String, String>,
        failure: RatchetEncryptionException = UnverifiedPrekeyBundleException(recipient_email),
        recipients: List<String> = listOf(recipient_email),
        on_pgp: () -> Unit,
    ): Result<String?> = runCatching {
        withContext(PostQuantumConsent(consent)) {
            seal_internal_body(
                recipients = recipients,
                allow_non_post_quantum = true,
                seal_ratchet = { throw failure },
                seal_pgp = {
                    on_pgp()
                    "pgp"
                },
                current_identities = { current },
            )
        }
    }

    @Test
    fun `a grant made with no bundle does not cover a recipient that now has an identity`() = runTest {
        var pgp_calls = 0
        val thrown = seal_with(
            consent = mapOf(recipient_email to NO_BUNDLE_IDENTITY),
            current = mapOf(recipient_email to "id_new"),
        ) { pgp_calls++ }.exceptionOrNull()
        assertTrue(thrown is PostQuantumUnavailableException)
        thrown as PostQuantumUnavailableException
        assertEquals(listOf(recipient_email), thrown.recipients)
        assertEquals(mapOf(recipient_email to "id_new"), thrown.identities)
        assertEquals(0, pgp_calls)
    }

    @Test
    fun `a grant for one identity does not cover a changed identity`() = runTest {
        var pgp_calls = 0
        val thrown = seal_with(
            consent = mapOf(recipient_email to "id_shown"),
            current = mapOf(recipient_email to "id_other"),
        ) { pgp_calls++ }.exceptionOrNull()
        assertTrue(thrown is PostQuantumUnavailableException)
        assertEquals(mapOf(recipient_email to "id_other"), (thrown as PostQuantumUnavailableException).identities)
        assertEquals(0, pgp_calls)
    }

    @Test
    fun `a grant for an identity does not cover a recipient whose bundle is gone`() = runTest {
        var pgp_calls = 0
        val thrown = seal_with(
            consent = mapOf(recipient_email to "id_shown"),
            current = emptyMap(),
            failure = RecipientEntryMissingException(recipient_email),
        ) { pgp_calls++ }.exceptionOrNull()
        assertTrue(thrown is PostQuantumUnavailableException)
        assertEquals(
            mapOf(recipient_email to NO_BUNDLE_IDENTITY),
            (thrown as PostQuantumUnavailableException).identities,
        )
        assertEquals(0, pgp_calls)
    }

    @Test
    fun `only the co-recipient whose identity changed is asked again`() = runTest {
        var pgp_calls = 0
        val thrown = seal_with(
            consent = mapOf(recipient_email to "id_a", co_recipient to "id_b"),
            current = mapOf("KChaos@Aster.cx" to "id_a", co_recipient to "id_b2"),
            recipients = listOf(recipient_email, co_recipient),
        ) { pgp_calls++ }.exceptionOrNull()
        assertTrue(thrown is PostQuantumUnavailableException)
        assertEquals(listOf(co_recipient), (thrown as PostQuantumUnavailableException).recipients)
        assertEquals(0, pgp_calls)
    }

    @Test
    fun `a grant matching the shown identity seals with pgp`() = runTest {
        var pgp_calls = 0
        val sealed = seal_with(
            consent = mapOf(recipient_email to "id_shown"),
            current = mapOf(recipient_email to "id_shown"),
        ) { pgp_calls++ }.getOrThrow()
        assertEquals("pgp", sealed)
        assertEquals(1, pgp_calls)
    }

    @Test
    fun `a no bundle grant still covers a recipient with no bundle`() = runTest {
        var pgp_calls = 0
        val sealed = seal_with(
            consent = mapOf(recipient_email to NO_BUNDLE_IDENTITY),
            current = emptyMap(),
            failure = RecipientEntryMissingException(recipient_email),
        ) { pgp_calls++ }.getOrThrow()
        assertEquals("pgp", sealed)
        assertEquals(1, pgp_calls)
    }
}
