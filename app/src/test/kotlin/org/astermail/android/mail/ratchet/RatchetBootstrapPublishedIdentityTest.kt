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
import org.astermail.android.api.keys.VaultHistoryEntry
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityResponse
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetBootstrapPublishedIdentityTest {

    private data class SavedSet(
        val identity_jwk: String,
        val identity_public: String,
        val prekey_jwk: String?,
        val prekey_public: String?,
    )

    private val saved = mutableListOf<SavedSet>()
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
        every { session_key_store.get_encrypted_vault() } returns sealed_vault(JSONObject())
        every { session_key_store.get_user_email() } returns "person@astermail.org"
        every { session_key_store.get_ratchet_previous_keys_json() } returns null
        every { session_key_store.key_recovery_pending() } returns false
        every { session_key_store.put_ratchet_keys(any(), any(), any(), any()) } answers {
            saved.add(SavedSet(arg(0), arg(1), arg(2), arg(3)))
            Unit
        }
        every { session_key_store.get_passphrase() } answers { vault_phrase.toByteArray(Charsets.UTF_8) }
    }

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun sealed_vault(vault: JSONObject, phrase: String = vault_phrase): Pair<String, String> {
        vault.put("identity_key", "test")
        val envelope = CryptoNative.encrypt_vault_with_password(
            vault.toString().toByteArray(Charsets.UTF_8),
            phrase.toByteArray(Charsets.UTF_8),
        )
        val encoder = java.util.Base64.getEncoder()
        return encoder.encodeToString(envelope.encrypted_vault) to encoder.encodeToString(envelope.vault_nonce)
    }

    private fun history_entry(vault: JSONObject, phrase: String = vault_phrase): VaultHistoryEntry {
        val sealed = sealed_vault(vault, phrase)
        return VaultHistoryEntry(encrypted_vault = sealed.first, vault_nonce = sealed.second)
    }

    private fun ratchet_set(): JSONObject {
        val identity = RatchetCrypto.generate_p256_keypair()
        val prekey = RatchetCrypto.generate_p256_keypair()
        return JSONObject()
            .put("ratchet_identity_key", RatchetCrypto.p256_private_to_jwk(identity.private_key))
            .put("ratchet_identity_public", RatchetCrypto.b64_encode(identity.public_raw))
            .put("ratchet_signed_prekey", RatchetCrypto.p256_private_to_jwk(prekey.private_key))
            .put("ratchet_signed_prekey_public", RatchetCrypto.b64_encode(prekey.public_raw))
    }

    private fun publish(set: JSONObject) {
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.Found(
            RatchetIdentityResponse(
                kem_identity_key = set.getString("ratchet_identity_public"),
                signed_prekey = set.getString("ratchet_signed_prekey_public"),
            ),
        )
    }

    private fun assert_restored(set: JSONObject) {
        assertEquals(
            listOf(
                SavedSet(
                    set.getString("ratchet_identity_key"),
                    set.getString("ratchet_identity_public"),
                    set.getString("ratchet_signed_prekey"),
                    set.getString("ratchet_signed_prekey_public"),
                ),
            ),
            saved,
        )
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

    @Test
    fun an_unreachable_directory_defers_without_saving_keys() = runTest {
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.Unavailable
        assertTrue(service().bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
        assertEquals(emptyList<SavedSet>(), saved)
        coVerify(exactly = 0) { ratchet_api.upload_prekey_bundle(any()) }
    }

    @Test
    fun a_published_bundle_without_an_identity_defers_without_saving_keys() = runTest {
        publish(ratchet_set().put("ratchet_identity_public", ""))
        assertTrue(service().bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
        assertEquals(emptyList<SavedSet>(), saved)
    }

    @Test
    fun a_published_identity_kept_in_the_vault_is_reused() = runTest {
        val published = ratchet_set()
        publish(published)
        every { session_key_store.get_encrypted_vault() } returns sealed_vault(
            JSONObject().put("ratchet_previous_keys", JSONArray().put(ratchet_set()).put(published)),
        )
        service().bootstrap_if_needed()
        assert_restored(published)
    }

    @Test
    fun a_published_identity_kept_on_the_device_is_reused() = runTest {
        val published = ratchet_set()
        publish(published)
        every { session_key_store.get_ratchet_previous_keys_json() } returns
            JSONArray().put(ratchet_set()).put(published).toString()
        service().bootstrap_if_needed()
        assert_restored(published)
    }

    @Test
    fun a_published_identity_kept_in_the_history_is_reused() = runTest {
        val published = ratchet_set()
            .put("ratchet_pq_identity_key", "pq-secret")
            .put("ratchet_pq_identity_public", "pq-public")
        publish(published)
        coEvery { keys_api.get_vault_history() } returns listOf(
            history_entry(ratchet_set(), "another phrase"),
            history_entry(ratchet_set()),
            history_entry(published),
        )
        service().bootstrap_if_needed()
        assert_restored(published)
        verify(exactly = 1) { session_key_store.put_ratchet_pq_identity("pq-secret", "pq-public") }
    }

    @Test
    fun a_stored_public_key_without_its_private_key_is_not_a_match() = runTest {
        val published = ratchet_set()
        publish(published)
        val mislabeled = ratchet_set()
            .put("ratchet_identity_public", published.getString("ratchet_identity_public"))
        coEvery { keys_api.get_vault_history() } returns listOf(history_entry(mislabeled))
        service().bootstrap_if_needed()
        assertEquals(1, saved.size)
        assertNotEquals(mislabeled.getString("ratchet_identity_key"), saved.single().identity_jwk)
        assertNotEquals(published.getString("ratchet_identity_public"), saved.single().identity_public)
    }

    @Test
    fun an_unreadable_history_defers_without_saving_keys() = runTest {
        publish(ratchet_set())
        coEvery { keys_api.get_vault_history() } returns null
        assertTrue(service().bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
        assertEquals(emptyList<SavedSet>(), saved)
    }

    @Test
    fun a_published_identity_held_nowhere_gets_a_new_set() = runTest {
        val published = ratchet_set()
        publish(published)
        coEvery { keys_api.get_vault_history() } returns listOf(history_entry(ratchet_set()))
        service().bootstrap_if_needed()
        assertEquals(1, saved.size)
        assertNotEquals(published.getString("ratchet_identity_public"), saved.single().identity_public)
    }

    @Test
    fun an_account_with_nothing_published_gets_a_new_set() = runTest {
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.NotFound
        service().bootstrap_if_needed()
        assertEquals(1, saved.size)
        coVerify(exactly = 0) { keys_api.get_vault_history() }
    }

    @Test
    fun a_second_device_keeps_the_identity_published_by_the_first() = runTest {
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.NotFound
        service().bootstrap_if_needed()
        val first = saved.single()
        val published = JSONObject()
            .put("ratchet_identity_key", first.identity_jwk)
            .put("ratchet_identity_public", first.identity_public)
            .put("ratchet_signed_prekey", first.prekey_jwk)
            .put("ratchet_signed_prekey_public", first.prekey_public)
        publish(published)
        every { session_key_store.get_encrypted_vault() } returns sealed_vault(
            JSONObject().put("ratchet_previous_keys", JSONArray().put(published)),
        )
        saved.clear()
        service().bootstrap_if_needed()
        assert_restored(published)
    }

    @Test
    fun a_device_identity_without_a_prekey_is_kept() = runTest {
        val local = ratchet_set()
        every { session_key_store.get_ratchet_identity_jwk() } returns local.getString("ratchet_identity_key")
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.Unavailable
        service().bootstrap_if_needed()
        val kept = saved.single()
        assertEquals(local.getString("ratchet_identity_key"), kept.identity_jwk)
        assertEquals(local.getString("ratchet_identity_public"), kept.identity_public)
        assertEquals(kept.prekey_public, public_b64_of_private_jwk(kept.prekey_jwk))
    }
}
