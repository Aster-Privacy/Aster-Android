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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetBootstrapRecoveryTest {

    private val vault_phrase = "correct horse battery staple"
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val ratchet_api = mockk<RatchetApi>(relaxed = true)
    private val keys_api = mockk<KeysApi>(relaxed = true)
    private val token_store = mockk<TokenStore>(relaxed = true)

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { token_store.refresh_token } returns null
        every { token_store.access_token } returns null
        coEvery { keys_api.fetch_current_vault() } returns CurrentVaultResult.Missing
        every { session_key_store.get_user_id() } returns "user-a"
        every { session_key_store.vault_generation_floor() } returns 0L
        every { session_key_store.get_vault_kdf_iterations() } returns 310_000
        every { session_key_store.get_ratchet_identity_jwk() } returns null
        every { session_key_store.get_ratchet_signed_prekey_jwk() } returns null
        every { session_key_store.get_ratchet_signed_prekey_public_b64() } returns null
        every { session_key_store.get_ratchet_pq_identity_public() } returns null
        every { session_key_store.get_encrypted_vault() } returns sealed_vault(vault_phrase)
        every { session_key_store.get_passphrase() } answers { vault_phrase.toByteArray(Charsets.UTF_8) }
    }

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun sealed_vault(phrase: String): Pair<String, String> {
        val envelope = CryptoNative.encrypt_vault_with_password(
            "{\"identity_key\":\"test\"}".toByteArray(Charsets.UTF_8),
            phrase.toByteArray(Charsets.UTF_8),
        )
        val encoder = java.util.Base64.getEncoder()
        return encoder.encodeToString(envelope.encrypted_vault) to encoder.encodeToString(envelope.vault_nonce)
    }

    private fun service(): RatchetBootstrapService = RatchetBootstrapService(
        session_key_store,
        ratchet_api,
        keys_api,
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        token_store,
    )

    private fun verify_generated(times: Int) {
        verify(exactly = times) { session_key_store.put_ratchet_keys(any(), any(), any(), any()) }
    }

    @Test
    fun no_identity_is_generated_while_key_recovery_is_running() = runTest {
        every { session_key_store.key_recovery_pending() } returns true
        assertTrue(service().bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
        verify_generated(0)
        coVerify(exactly = 0) { ratchet_api.upload_prekey_bundle(any()) }
    }

    @Test
    fun no_identity_is_generated_when_recovery_starts_during_the_bootstrap() = runTest {
        every { session_key_store.key_recovery_pending() } returnsMany listOf(false, true)
        assertTrue(service().bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
        verify_generated(0)
    }

    @Test
    fun no_identity_is_generated_when_the_vault_cannot_be_opened() = runTest {
        every { session_key_store.key_recovery_pending() } returns false
        every { session_key_store.get_encrypted_vault() } returns sealed_vault("another phrase")
        assertTrue(service().bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
        verify_generated(0)
    }

    @Test
    fun an_opened_vault_without_an_identity_gets_one_after_recovery() = runTest {
        every { session_key_store.key_recovery_pending() } returns false
        every { session_key_store.get_user_email() } returns "person@astermail.org"
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.NotFound
        service().bootstrap_if_needed()
        verify_generated(1)
    }
}
