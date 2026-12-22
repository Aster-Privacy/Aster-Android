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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.mail.ratchet.PublishOwner
import org.astermail.android.mail.ratchet.PublishOwnerChangedException
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VaultWriteOwnerTest {

    @Before
    fun set_up() {
        mockkStatic(Base64::class)
        every { Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
    }

    @After
    fun tear_down() {
        unmockkStatic(Base64::class)
    }

    private class Codec : StorageVaultCodec {
        override fun decrypt(encrypted_vault: String, vault_nonce: String): JSONObject? =
            decode_b64(encrypted_vault)?.let { JSONObject(String(it, Charsets.UTF_8)) }
        override fun encrypt(vault: JSONObject): SealedVault =
            SealedVault(encode_b64(vault.toString().toByteArray(Charsets.UTF_8)), "bm9uY2U=")
        override fun password_keys(vault: JSONObject): List<ByteArray> = emptyList()
        override fun generate_key(): ByteArray = ByteArray(32) { 3 }
        override fun fingerprints(vault: JSONObject): List<String> = emptyList()
    }

    private class Server : ResealApi {
        var vault: JSONObject = JSONObject().put("identity_key", "identity")
        var gets = 0
        var puts = 0
        var on_get: () -> Unit = {}

        private fun sealed(): String = encode_b64(vault.toString().toByteArray(Charsets.UTF_8))

        private fun digest(sealed: String): String =
            MessageDigest.getInstance("SHA-256").digest(sealed.toByteArray()).joinToString("") { "%02x".format(it) }

        override suspend fun get(path: String): ApiReply {
            gets += 1
            on_get()
            val sealed = sealed()
            return ApiReply(
                200,
                json_object("encrypted_vault" to sealed, "vault_nonce" to "bm9uY2U=", "vault_sha256" to digest(sealed)),
            )
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply = ApiReply(404)

        override suspend fun put(path: String, body: JsonElement): ApiReply {
            puts += 1
            val sent = (body as JsonObject)["encrypted_vault"]?.jsonPrimitive?.content
            vault = JSONObject(String(decode_b64(sent)!!, Charsets.UTF_8))
            return ApiReply(200, json_object("ok" to true))
        }
    }

    private fun updater(
        server: Server,
        on_vault_changed: () -> Unit = {},
        owner: () -> String?,
    ) = VaultUpdater(
        api = server,
        codec = Codec(),
        user_id = owner,
        lock = Mutex(),
        on_vault_changed = { _, _ -> on_vault_changed() },
        now = { "2026-12-01T00:00:00Z" },
    )

    private fun token_store_for(subject: String): TokenStore {
        val payload = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"sub\":\"$subject\"}".toByteArray(Charsets.UTF_8))
        val token = "header.$payload.signature"
        return mockk<TokenStore>(relaxed = true).also {
            every { it.refresh_token } returns token
            every { it.access_token } returns token
        }
    }

    @Test
    fun a_vault_update_is_not_written_after_the_account_changes_during_the_edit() = runBlocking {
        val server = Server()
        var owner = "user-a"
        val outcome = updater(server) { owner }.update { draft ->
            owner = "user-b"
            draft.vault.put("identity_key", "next")
            VaultEdit.CHANGED
        }
        assertFalse(outcome is VaultUpdateOutcome.Written)
        assertEquals(0, server.puts)
        assertEquals("identity", server.vault.getString("identity_key"))
    }

    @Test
    fun a_vault_replace_is_not_sent_after_the_account_changes_during_the_edit() = runBlocking {
        val server = Server()
        var owner = "user-a"
        var sent = 0
        val outcome = updater(server) { owner }.replace_through(
            edit = { draft ->
                owner = "user-b"
                draft.vault.put("identity_key", "replaced")
                VaultEdit.CHANGED
            },
            send = { _, _, _ ->
                sent += 1
                true
            },
        )
        assertFalse(outcome is VaultUpdateOutcome.Written)
        assertEquals(0, sent)
    }

    @Test
    fun a_vault_write_inside_a_publish_job_stops_when_the_job_owner_no_longer_holds() = runBlocking {
        val server = Server()
        var current = "user-a"
        val failure = runCatching {
            withContext(PublishOwner("user-a") { current }) {
                updater(server) { "user-a" }.update { draft ->
                    current = "user-b"
                    draft.vault.put("identity_key", "next")
                    VaultEdit.CHANGED
                }
            }
        }.exceptionOrNull()
        assertTrue(failure is PublishOwnerChangedException)
        assertEquals(0, server.puts)
    }

    private fun failure_for_owner(current: () -> String, block: suspend () -> Unit): Throwable? = runBlocking {
        runCatching { withContext(PublishOwner("user-a", current)) { block() } }.exceptionOrNull()
    }

    @Test
    fun a_vault_update_does_not_read_the_vault_when_another_account_is_current() {
        val server = Server()
        var edits = 0
        val failure = failure_for_owner({ "user-b" }) {
            updater(server) { "user-b" }.update { draft ->
                edits += 1
                draft.vault.put("identity_key", "next")
                VaultEdit.CHANGED
            }
        }
        assertTrue(failure is PublishOwnerChangedException)
        assertEquals(0, server.gets)
        assertEquals(0, edits)
        assertEquals(0, server.puts)
    }

    @Test
    fun a_vault_update_does_not_edit_a_vault_read_across_an_account_change() {
        val server = Server()
        var current = "user-a"
        var edits = 0
        server.on_get = { current = "user-b" }
        val failure = failure_for_owner({ current }) {
            updater(server) { current }.update { draft ->
                edits += 1
                draft.vault.put("identity_key", "next")
                VaultEdit.CHANGED
            }
        }
        assertTrue(failure is PublishOwnerChangedException)
        assertEquals(0, edits)
        assertEquals(0, server.puts)
    }

    @Test
    fun an_unchanged_vault_is_not_applied_after_the_account_changes_during_the_edit() {
        val server = Server()
        var current = "user-a"
        var applied = 0
        val failure = failure_for_owner({ current }) {
            updater(server, { applied += 1 }) { current }.update {
                current = "user-b"
                VaultEdit.UNCHANGED
            }
        }
        assertTrue(failure is PublishOwnerChangedException)
        assertEquals(0, applied)
    }

    @Test
    fun a_vault_replace_does_not_read_the_vault_when_another_account_is_current() {
        val server = Server()
        var sent = 0
        val failure = failure_for_owner({ "user-b" }) {
            updater(server) { "user-b" }.replace_through(
                edit = { draft ->
                    draft.vault.put("identity_key", "replaced")
                    VaultEdit.CHANGED
                },
                send = { _, _, _ ->
                    sent += 1
                    true
                },
            )
        }
        assertTrue(failure is PublishOwnerChangedException)
        assertEquals(0, server.gets)
        assertEquals(0, sent)
    }

    @Test
    fun a_vault_update_for_the_same_account_is_written() = runBlocking {
        val server = Server()
        val outcome = updater(server) { "user-a" }.update { draft ->
            draft.vault.put("identity_key", "next")
            VaultEdit.CHANGED
        }
        assertTrue(outcome is VaultUpdateOutcome.Written)
        assertEquals(1, server.puts)
    }

    @Test
    fun the_session_vault_updater_refuses_when_the_token_belongs_to_another_account() = runBlocking {
        val server = Server()
        val store = mockk<SessionKeyStore>(relaxed = true)
        every { store.get_user_id() } returns "user-a"
        every { store.vault_generation_floor() } returns 0L
        val outcome = session_vault_updater(server, store, token_store = token_store_for("user-b")).update { draft ->
            draft.vault.put("identity_key", "next")
            VaultEdit.CHANGED
        }
        assertEquals("no_account", (outcome as? VaultUpdateOutcome.Failed)?.reason)
        assertEquals(0, server.gets)
        assertEquals(0, server.puts)
    }
}
