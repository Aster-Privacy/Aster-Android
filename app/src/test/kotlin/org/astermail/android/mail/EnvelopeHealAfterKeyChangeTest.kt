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
package org.astermail.android.mail

import android.app.Application
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class EnvelopeHealAfterKeyChangeTest {

    @After
    fun teardown() {
        unmockkAll()
    }

    @Test
    fun a_message_is_retried_when_someone_else_refreshed_the_keys() = runBlocking {
        val passphrase = "correct horse".toCharArray()
        val old_key = PgpKeyGenerator.generate("Me", "me@example.com", passphrase)
        val new_key = PgpKeyGenerator.generate("Me", "me@example.com", passphrase)
        val armored = PgpEncryptor.encrypt_to_keys(
            "From: Alice <alice@example.com>\r\nSubject: Quarterly numbers\r\n" +
                "Content-Type: text/plain\r\n\r\nSee attached",
            listOf(new_key.armored_public_key),
        )!!
        var identity = old_key.armored_private_key
        var epoch = 1L
        val keys = pending_test_key_store()
        every { keys.keys_settled() } returns true
        every { keys.get_previous_keys() } returns emptyList()
        every { keys.get_identity_key() } answers { identity }
        every { keys.get_passphrase() } answers { "correct horse".toByteArray() }
        every { keys.key_readiness_epoch() } answers { epoch }
        val auth = mockk<AuthRepository>(relaxed = true)
        coEvery { auth.try_refresh_vault_keys() } answers {
            identity = new_key.armored_private_key
            epoch = 2L
            false
        }

        val result = build_repository(keys, auth = auth).decrypt_envelope_with_heal(
            java.util.Base64.getEncoder().encodeToString(armored.toByteArray()),
            null,
        )

        assertFalse(result.envelope!!.is_pgp_placeholder)
        assertTrue(result.envelope!!.body_text.contains("See attached"))
    }

    @Test
    fun a_key_refresh_for_one_account_does_not_hold_back_the_next_account() = runBlocking {
        val passphrase = "correct horse".toCharArray()
        val old_key = PgpKeyGenerator.generate("Me", "me@example.com", passphrase)
        val new_key = PgpKeyGenerator.generate("Me", "me@example.com", passphrase)
        val armored = PgpEncryptor.encrypt_to_keys(
            "From: Alice <alice@example.com>\r\nSubject: Quarterly numbers\r\n" +
                "Content-Type: text/plain\r\n\r\nSee attached",
            listOf(new_key.armored_public_key),
        )!!
        val envelope = java.util.Base64.getEncoder().encodeToString(armored.toByteArray())
        var identity = old_key.armored_private_key
        var session = 1L
        var refreshes = 0
        val keys = pending_test_key_store()
        every { keys.keys_settled() } returns true
        every { keys.get_previous_keys() } returns emptyList()
        every { keys.get_identity_key() } answers { identity }
        every { keys.get_passphrase() } answers { "correct horse".toByteArray() }
        every { keys.account_session_epoch() } answers { session }
        val auth = mockk<AuthRepository>(relaxed = true)
        coEvery { auth.try_refresh_vault_keys() } answers {
            refreshes += 1
            if (session == 2L) identity = new_key.armored_private_key
            session == 2L
        }
        val repository = build_repository(keys, auth = auth)

        val first = repository.decrypt_envelope_with_heal(envelope, null)
        repository.decrypt_envelope_with_heal(envelope, null)
        assertTrue(first.envelope!!.is_pgp_placeholder)
        assertTrue(refreshes == 1)

        session = 2L
        repository.clear_account_data()
        val second = repository.decrypt_envelope_with_heal(envelope, null)

        assertTrue(refreshes == 2)
        assertFalse(second.envelope!!.is_pgp_placeholder)
        assertTrue(second.envelope!!.body_text.contains("See attached"))
    }
}
