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

package org.astermail.android.crypto.storage_rotation

import android.util.Base64
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.mail.invite.calendar_vault_keys
import org.astermail.android.mail.ratchet.RatchetBootstrapOutcome
import org.astermail.android.mail.ratchet.RatchetBootstrapService
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class vault_account_switch_test {

    private val phrase = "correct horse battery staple"
    private val other_vault = "b3RoZXI=" to "bm9uY2U="

    @Before
    fun set_up() {
        mockkStatic(Base64::class)
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
    }

    @After
    fun tear_down() {
        unmockkAll()
    }

    private fun sealed(json: String): Pair<String, String> {
        val envelope = CryptoNative.encrypt_vault_with_password(
            json.toByteArray(Charsets.UTF_8),
            phrase.toByteArray(Charsets.UTF_8),
        )
        return encode_b64(envelope.encrypted_vault) to encode_b64(envelope.vault_nonce)
    }

    private fun signed_in(user: String): SessionKeyStore = SessionKeyStore().also {
        it.put_user_id(user)
        it.put_passphrase(phrase.toByteArray(Charsets.UTF_8))
    }

    private fun switch_account(store: SessionKeyStore) {
        store.clear()
        store.put_user_id("user-b")
        store.put_passphrase(phrase.toByteArray(Charsets.UTF_8))
        store.put_encrypted_vault(other_vault.first, other_vault.second)
    }

    private class blob_server(var blob: Pair<String, String>, val on_put: () -> Unit) : ResealApi {
        var puts = 0

        private fun digest(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        override suspend fun get(path: String): ApiReply = ApiReply(
            200,
            json_object(
                "encrypted_vault" to blob.first,
                "vault_nonce" to blob.second,
                "vault_sha256" to digest(blob.first),
            ),
        )

        override suspend fun post(path: String, body: JsonElement): ApiReply = ApiReply(404)

        override suspend fun put(path: String, body: JsonElement): ApiReply {
            puts += 1
            val sent = body as JsonObject
            blob = checkNotNull(sent.str("encrypted_vault")) to checkNotNull(sent.str("vault_nonce"))
            on_put()
            return ApiReply(200, json_object("ok" to true))
        }
    }

    private suspend fun add_storage_key(store: SessionKeyStore, server: blob_server): VaultUpdateOutcome =
        session_vault_updater(server, store, { phrase.toByteArray(Charsets.UTF_8) }).update { draft ->
            draft.vault.put("legacy_keks", org.json.JSONArray().put(org.json.JSONObject().put("k", "a2V5")))
            VaultEdit.CHANGED
        }

    @Test
    fun an_update_finishing_after_an_account_switch_leaves_the_new_account_untouched() = runBlocking {
        val store = signed_in("user-a")
        val server = blob_server(sealed("{\"identity_key\":\"a\"}")) { switch_account(store) }
        add_storage_key(store, server)
        assertEquals(1, server.puts)
        assertEquals("user-b", store.get_user_id())
        assertEquals(other_vault, store.get_encrypted_vault())
        assertTrue(store.get_legacy_keks().isNullOrEmpty())
    }

    @Test
    fun an_update_for_the_same_account_is_stored() = runBlocking {
        val store = signed_in("user-a")
        val server = blob_server(sealed("{\"identity_key\":\"a\"}")) {}
        add_storage_key(store, server)
        assertEquals(1, server.puts)
        assertEquals(server.blob, store.get_encrypted_vault())
        assertEquals(listOf("a2V5"), store.get_legacy_keks())
    }

    @Test
    fun a_vault_fetched_before_an_account_switch_is_not_kept_for_the_new_account() = runBlocking {
        val store = signed_in("user-a")
        val fetched = sealed("{\"identity_key\":\"a\"}")
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.fetch_current_vault() } coAnswers {
            switch_account(store)
            CurrentVaultResult.Available(encrypted_vault = fetched.first, vault_nonce = fetched.second)
        }
        val tokens = mockk<TokenStore>(relaxed = true)
        every { tokens.refresh_token } returns null
        every { tokens.access_token } returns null
        val outcome = RatchetBootstrapService(
            store,
            mockk<RatchetApi>(relaxed = true),
            keys_api,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            tokens,
        ).bootstrap_if_needed()
        assertTrue(
            outcome is RatchetBootstrapOutcome.Deferred || outcome is RatchetBootstrapOutcome.OwnerChanged,
        )
        assertEquals(other_vault, store.get_encrypted_vault())
    }

    @Test
    fun a_calendar_vault_fetched_before_an_account_switch_is_not_kept() = runBlocking {
        val store = signed_in("user-a")
        val fetched = sealed("{\"identity_key\":\"a\"}")
        val keys = calendar_vault_keys(
            session_key_store = store,
            fetch_vault = {
                CurrentVaultResult.Available(encrypted_vault = fetched.first, vault_nonce = fetched.second)
            },
            upload_vault = { _, _, _ -> false },
            open_vault = { _, _, _ ->
                "{\"identity_key\":\"a\"}".toByteArray(Charsets.UTF_8)
            },
            expand_seed = { null },
            clock = { 0L },
        )
        assertTrue(keys.synchronize())
        assertEquals(fetched, store.get_encrypted_vault())

        val switched = calendar_vault_keys(
            session_key_store = store,
            fetch_vault = {
                switch_account(store)
                CurrentVaultResult.Available(encrypted_vault = fetched.first, vault_nonce = fetched.second)
            },
            upload_vault = { _, _, _ -> false },
            open_vault = { _, _, _ ->
                "{\"identity_key\":\"a\"}".toByteArray(Charsets.UTF_8)
            },
            expand_seed = { null },
        )
        assertFalse(switched.synchronize(force = true))
        assertEquals(other_vault, store.get_encrypted_vault())
    }

    @Test
    fun a_write_without_an_owner_is_refused() {
        val store = SessionKeyStore()
        var ran = false
        assertFalse(store.write_for_owner(null) { ran = true })
        assertFalse(ran)
        assertNull(store.get_encrypted_vault())
    }
}
