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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.AddressBundleUpload
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.storage_rotation.StoredVaultServer
import org.astermail.android.crypto.storage_rotation.VaultDraft
import org.astermail.android.crypto.storage_rotation.VaultEdit
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.crypto.storage_rotation.key_set_names
import org.astermail.android.crypto.storage_rotation.large_key_sets
import org.astermail.android.crypto.storage_rotation.saved_set_names
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun service(
        store: SessionKeyStore = session_key_store,
        updates: VaultUpdates = mockk(relaxed = true),
    ): RatchetBootstrapService = RatchetBootstrapService(
        store,
        ratchet_api,
        keys_api,
        mockk(relaxed = true),
        mockk(relaxed = true),
        updates,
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

    @Test
    fun a_newer_signed_prekey_is_adopted_next_to_a_long_key_history() = runTest {
        for (held in listOf(5, 90, 140)) {
            val identity = RatchetCrypto.generate_p256_keypair()
            val local_prekey = RatchetCrypto.generate_p256_keypair()
            val newer_prekey = RatchetCrypto.generate_p256_keypair()
            val identity_jwk = RatchetCrypto.p256_private_to_jwk(identity.private_key)
            val identity_public = RatchetCrypto.b64_encode(identity.public_raw)
            val newer_public = RatchetCrypto.b64_encode(newer_prekey.public_raw)
            val store = SessionKeyStore(null)
            store.put_user_id("user-a")
            store.put_passphrase(vault_phrase.toByteArray(Charsets.UTF_8))
            store.put_ratchet_keys(
                identity_jwk,
                identity_public,
                RatchetCrypto.p256_private_to_jwk(local_prekey.private_key),
                RatchetCrypto.b64_encode(local_prekey.public_raw),
            )
            store.put_ratchet_pq_identity("local_pq", "local_pq_public")
            store.put_ratchet_previous_keys(large_key_sets("device", 150).toString())
            val server = StoredVaultServer(
                JSONObject()
                    .put("ratchet_identity_key", identity_jwk)
                    .put("ratchet_identity_public", identity_public)
                    .put("ratchet_signed_prekey", RatchetCrypto.p256_private_to_jwk(newer_prekey.private_key))
                    .put("ratchet_signed_prekey_public", newer_public)
                    .put("ratchet_previous_keys", large_key_sets("held", held)),
            )
            val updater = server.updater("user-a")
            val updates = mockk<VaultUpdates>()
            every { updates.session() } returns updater
            coEvery { updates.update_identity(any(), any()) } coAnswers {
                updater.update(edit = secondArg<suspend (VaultDraft) -> VaultEdit>())
            }

            assertTrue(service(store, updates).persist_ratchet_identity_to_vault_if_needed())

            val saved = saved_set_names(server.vault)
            assertEquals(1, server.puts)
            assertEquals(newer_public, store.get_ratchet_signed_prekey_public_b64())
            assertTrue(saved.containsAll(key_set_names("held", held)))
            assertEquals(held < 140, identity_public in saved)
            assertTrue(store.get_ratchet_previous_keys_json().orEmpty().contains("local_pq_public"))
        }
    }

    @Test
    fun a_signed_prekey_the_vault_could_not_take_is_kept_and_not_published() = runTest {
        val identity = RatchetCrypto.generate_p256_keypair()
        val prekey = RatchetCrypto.generate_p256_keypair()
        val identity_jwk = RatchetCrypto.p256_private_to_jwk(identity.private_key)
        val prekey_jwk = RatchetCrypto.p256_private_to_jwk(prekey.private_key)
        val envelope = CryptoNative.encrypt_vault_with_password(
            JSONObject().put("ratchet_identity_key", identity_jwk).toString().toByteArray(Charsets.UTF_8),
            vault_phrase.toByteArray(Charsets.UTF_8),
        )
        val encoder = java.util.Base64.getEncoder()
        val store = SessionKeyStore(null)
        store.put_user_id("user-a")
        store.put_user_email("person@astermail.org")
        store.put_passphrase(vault_phrase.toByteArray(Charsets.UTF_8))
        store.put_encrypted_vault(
            encoder.encodeToString(envelope.encrypted_vault),
            encoder.encodeToString(envelope.vault_nonce),
            310_000,
        )
        store.put_ratchet_keys(
            identity_jwk,
            RatchetCrypto.b64_encode(identity.public_raw),
            prekey_jwk,
            RatchetCrypto.b64_encode(prekey.public_raw),
        )
        store.put_ratchet_pq_identity("local_pq", "local_pq_public")
        coEvery { ratchet_api.fetch_own_ratchet_identity(any(), any()) } returns OwnRatchetIdentityLookup.NotFound

        val outcome = service(store).bootstrap_if_needed()

        assertEquals(
            RatchetBootstrapOutcome.Deferred("the key vault does not hold the keys to publish"),
            outcome,
        )
        assertEquals(prekey_jwk, store.get_ratchet_signed_prekey_jwk())
        coVerify(exactly = 0) { ratchet_api.upload_prekey_bundle(any()) }
    }

    private fun store_with_unsaved_set(vault: JSONObject): SessionKeyStore {
        val identity = RatchetCrypto.generate_p256_keypair()
        val prekey = RatchetCrypto.generate_p256_keypair()
        val envelope = CryptoNative.encrypt_vault_with_password(
            vault.toString().toByteArray(Charsets.UTF_8),
            vault_phrase.toByteArray(Charsets.UTF_8),
        )
        val encoder = java.util.Base64.getEncoder()
        coEvery { keys_api.fetch_current_vault() } returns CurrentVaultResult.Available(
            encrypted_vault = encoder.encodeToString(envelope.encrypted_vault),
            vault_nonce = encoder.encodeToString(envelope.vault_nonce),
            vault_kdf_iterations = 310_000,
        )
        return SessionKeyStore(null).also { store ->
            store.put_user_id("user-a")
            store.put_passphrase(vault_phrase.toByteArray(Charsets.UTF_8))
            store.put_ratchet_keys(
                RatchetCrypto.p256_private_to_jwk(identity.private_key),
                RatchetCrypto.b64_encode(identity.public_raw),
                RatchetCrypto.p256_private_to_jwk(prekey.private_key),
                RatchetCrypto.b64_encode(prekey.public_raw),
            )
            store.put_ratchet_pq_identity("local_pq", "local_pq_public")
        }
    }

    private fun updates_to(server: StoredVaultServer): VaultUpdates {
        val updater = server.updater("user-a")
        val updates = mockk<VaultUpdates>()
        every { updates.session() } returns updater
        coEvery { updates.update_identity(any(), any()) } coAnswers {
            updater.update(edit = secondArg<suspend (VaultDraft) -> VaultEdit>())
        }
        return updates
    }

    @Test
    fun saving_the_current_set_reports_whether_the_vault_took_it() = runTest {
        for ((held, replaced_pq, expected) in listOf(
            Triple(5, "held_pq", KeySetSave.SAVED),
            Triple(140, "", KeySetSave.SAVED),
            Triple(140, "held_pq", KeySetSave.REFUSED),
        )) {
            val vault = JSONObject()
                .put("ratchet_previous_keys", large_key_sets("held", held))
                .put("ratchet_pq_identity_key", replaced_pq)
            val store = store_with_unsaved_set(vault)
            val identity = store.get_ratchet_identity_jwk()
            val server = StoredVaultServer(vault)

            assertEquals(expected, service(store, updates_to(server)).save_current_key_set())

            assertEquals(identity, store.get_ratchet_identity_jwk())
            assertEquals(if (expected == KeySetSave.SAVED) identity else "", server.vault.optString("ratchet_identity_key", ""))
            assertTrue(saved_set_names(server.vault).containsAll(key_set_names("held", held)))
        }
    }

    @Test
    fun saving_the_current_set_waits_while_the_server_cannot_be_reached() = runTest {
        val store = store_with_unsaved_set(JSONObject())
        coEvery { keys_api.fetch_current_vault() } returns CurrentVaultResult.Unavailable
        assertEquals(KeySetSave.UNREACHABLE, service(store).save_current_key_set())
    }

    @Test
    fun the_run_lock_is_free_after_a_save_is_cancelled() = runTest {
        val store = store_with_unsaved_set(JSONObject())
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { keys_api.fetch_current_vault() } coAnswers {
            started.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        val running = service(store)
        val first = launch { running.save_current_key_set() }
        started.await()

        assertEquals(KeySetSave.UNREACHABLE, running.save_current_key_set())
        assertEquals(RatchetBootstrapOutcome.InFlight, running.bootstrap_if_needed())
        first.cancelAndJoin()

        coEvery { keys_api.fetch_current_vault() } returns CurrentVaultResult.Unavailable
        assertTrue(running.bootstrap_if_needed() is RatchetBootstrapOutcome.Deferred)
    }

    @Test
    fun an_address_entry_is_published_after_the_vault_is_written() = kotlinx.coroutines.runBlocking {
        val alias = "second@aster.cx"
        val store = store_with_unsaved_set(JSONObject())
        store.put_user_email("person@astermail.org")
        val server = StoredVaultServer(JSONObject())
        val saver = service(store, updates_to(server))
        val writes_before_upload = mutableListOf<Int>()
        coEvery { ratchet_api.upload_address_bundle(any()) } answers {
            writes_before_upload.add(server.puts)
            AddressBundleUpload.Accepted(active = true)
        }
        val directory = AddressIdentityDirectory(
            store,
            ratchet_api,
            mockk(relaxed = true),
            token_store = token_store,
            saved_keys = SavedKeySetCheck(store),
            key_saver = javax.inject.Provider { saver },
        )

        val sender = directory.resolve_sender_identity(alias)

        assertEquals(listOf(1), writes_before_upload)
        assertEquals(store.get_ratchet_identity_jwk(), server.vault.getString("ratchet_identity_key"))
        assertEquals(
            AddressIdentity.derive_sender_identity(store.get_ratchet_identity_jwk(), alias)?.identity_public,
            sender?.identity_public,
        )
    }
}
