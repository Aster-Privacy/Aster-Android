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

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class storage_rotation_account_switch_test {

    private var current_user = "user-1"
    private val lock = Mutex()
    private val absorbed = ArrayList<JSONObject>()

    @Before
    fun mock_android_base64() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            Base64.getDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun unmock_android_base64() {
        unmockkStatic(android.util.Base64::class)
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

    private class PlainCrypto : StorageKeyWrapCrypto {
        override fun seal(data_kek: ByteArray, identity_private_key: String): ByteArray = data_kek.copyOf()
        override fun open(wrap: ByteArray, private_keys: List<String>): ByteArray? = null
    }

    private class Server(var vault: JSONObject) : ResealApi {
        var puts = 0
        var posts = 0
        var on_list: () -> Unit = {}

        private fun sealed(): String = encode_b64(vault.toString().toByteArray(Charsets.UTF_8))

        private fun digest(): String =
            MessageDigest.getInstance("SHA-256").digest(sealed().toByteArray()).joinToString("") { "%02x".format(it) }

        override suspend fun get(path: String): ApiReply {
            if (path == STORAGE_KEY_WRAPS_PATH) {
                on_list()
                return ApiReply(200, JsonObject(mapOf("wraps" to JsonArray(emptyList()))))
            }
            return ApiReply(
                200,
                json_object("encrypted_vault" to sealed(), "vault_nonce" to "bm9uY2U=", "vault_sha256" to digest()),
            )
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts += 1
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply {
            puts += 1
            vault = JSONObject(String(decode_b64((body as JsonObject).str("encrypted_vault"))!!, Charsets.UTF_8))
            return ApiReply(200, json_object("ok" to true))
        }
    }

    private fun public_key(seed: Int): String = encode_b64(ByteArray(65) { if (it == 0) 4 else seed.toByte() })

    private fun random_vault(): JSONObject = JSONObject()
        .put("identity_key", "id-old")
        .put("ratchet_identity_public", public_key(5))
        .put("data_kek", encode_b64(ByteArray(32) { 21 }))
        .put("data_kek_random", true)

    private fun rotator(server: Server) = StorageVaultRotator(
        api = server,
        codec = Codec(),
        user_id = { current_user },
        lock = lock,
        on_vault_changed = { vault, _ -> absorbed.add(vault) },
    )

    private fun updater(server: Server) = VaultUpdater(
        api = server,
        codec = Codec(),
        user_id = { current_user },
        lock = lock,
        on_vault_changed = { vault, _ -> absorbed.add(vault) },
    )

    private fun rotate_after_waiting(server: Server, meanwhile: () -> Unit): StorageVaultOutcome = runBlocking {
        val subject = rotator(server)
        lock.lock()
        val pending = async { subject.ensure_random_storage_key() }
        yield()
        meanwhile()
        lock.unlock()
        pending.await()
    }

    private suspend fun change_identity(server: Server): VaultUpdateOutcome =
        update_identity_with_side_copy(updater(server), server, PlainCrypto()) { draft ->
            draft.vault.put("identity_key", "id-new").put("ratchet_identity_public", public_key(6))
            VaultEdit.CHANGED
        }

    @Test
    fun a_rotation_that_waited_stops_after_an_account_change() {
        val server = Server(JSONObject().put("identity_key", "id-old"))
        val outcome = rotate_after_waiting(server) { current_user = "user-2" }
        assertEquals(0, server.puts)
        assertTrue(absorbed.isEmpty())
        assertEquals("account_changed", (outcome as StorageVaultOutcome.Skipped).reason)
    }

    @Test
    fun a_rotation_that_waited_completes_for_the_same_account() {
        val server = Server(JSONObject().put("identity_key", "id-old"))
        val outcome = rotate_after_waiting(server) { current_user = "USER-1" }
        assertTrue(outcome is StorageVaultOutcome.Rotated)
        assertEquals(1, server.puts)
    }

    @Test
    fun a_key_copy_is_not_sent_after_an_account_change() = runBlocking {
        val server = Server(random_vault())
        server.on_list = { current_user = "user-2" }
        val outcome = change_identity(server)
        assertTrue(outcome is VaultUpdateOutcome.Written)
        assertEquals(0, server.posts)
    }

    @Test
    fun a_key_copy_is_sent_for_the_same_account() = runBlocking {
        val server = Server(random_vault())
        val outcome = change_identity(server)
        assertTrue(outcome is VaultUpdateOutcome.Written)
        assertEquals(1, server.posts)
    }

    private fun service_copies(on_second_list: () -> Unit): Pair<StorageVaultOutcome, Server> = runBlocking {
        val server = Server(random_vault())
        var lists = 0
        server.on_list = {
            lists += 1
            if (lists == 2) on_second_list()
        }
        val store = mockk<SessionKeyStore>(relaxed = true)
        every { store.get_user_id() } answers { current_user }
        every { store.get_passphrase() } answers { ByteArray(8) { 1 } }
        mockkConstructor(KtorResealApi::class, SessionVaultCodec::class, PgpStorageKeyWrapCrypto::class)
        try {
            coEvery { anyConstructed<KtorResealApi>().get(any()) } coAnswers { server.get(firstArg()) }
            coEvery { anyConstructed<KtorResealApi>().post(any(), any()) } coAnswers {
                server.post(firstArg(), secondArg())
            }
            every { anyConstructed<SessionVaultCodec>().decrypt_at(any(), any(), any()) } answers {
                Codec().decrypt(firstArg(), secondArg())
            }
            every { anyConstructed<PgpStorageKeyWrapCrypto>().seal(any(), any()) } answers { ByteArray(32) { 9 } }
            val service = StorageRekeyService(mockk(relaxed = true), mockk(relaxed = true), store)
            val outcome = service.ensure_random_storage_key()
            assertEquals(2, lists)
            outcome to server
        } finally {
            unmockkConstructor(KtorResealApi::class, SessionVaultCodec::class, PgpStorageKeyWrapCrypto::class)
        }
    }

    @Test
    fun the_service_does_not_send_a_key_copy_after_an_account_change() {
        val (outcome, server) = service_copies { current_user = "user-2" }
        assertTrue(outcome is StorageVaultOutcome.Current)
        assertEquals(0, server.posts)
    }

    @Test
    fun the_service_sends_a_key_copy_for_the_same_account() {
        val (outcome, server) = service_copies {}
        assertTrue(outcome is StorageVaultOutcome.Current)
        assertEquals(1, server.posts)
    }
}
