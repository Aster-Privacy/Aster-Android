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

import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.astermail.android.auth.LoginProof
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.astermail.android.auth.retain_password_storage_keys
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerKnownKeysTest {

    private val data_key = ByteArray(32) { 7 }
    private val listed_key = ByteArray(32) { (it + 20).toByte() }
    private val trusted_key = ByteArray(32) { (it + 60).toByte() }

    private val row_formats: Map<String, (ByteArray) -> JsonObject> = mapOf(
        "synced" to { raw -> ratchet_sync_row(raw) },
        "bound" to { raw ->
            state_row(derive_ratchet_key(raw), "aster-ratchet-state-v2:$RATCHET_TEST_CONVERSATION".toByteArray())
        },
        "raw" to { raw -> state_row(raw, null) },
        "derived" to { raw -> state_row(derive_ratchet_key(raw), null) },
    )

    private fun state_row(key: ByteArray, aad: ByteArray?): JsonObject {
        val sealed = gcm_seal(key, ratchet_test_state().toByteArray(Charsets.UTF_8), aad)
        return json_object(
            "id" to "row-a",
            "conversation_id" to encode_b64(RATCHET_TEST_CONVERSATION.toByteArray(Charsets.UTF_8)),
            "encrypted_state" to sealed.ciphertext,
            "state_nonce" to sealed.nonce,
            "state_version" to 4,
        )
    }

    private fun vault(prior: List<ByteArray>, legacy: List<ByteArray>, listed: List<ByteArray>): JSONObject {
        val legacy_entries = JSONArray()
        legacy.forEach { legacy_entries.put(JSONObject().put("k", encode_b64(it)).put("added_at", "x")) }
        return JSONObject()
            .put("data_kek", encode_b64(data_key))
            .put("data_kek_random", true)
            .put(
                "storage_rekey",
                JSONObject().put("state", STORAGE_REKEY_PENDING).put("prior_keys", JSONArray(prior.map(::encode_b64))),
            )
            .put("legacy_keks", legacy_entries)
            .put("server_known_kek_ids", JSONArray(listed.map { server_known_kek_id(it) }))
    }

    private suspend fun reseal(
        server: ResealApi,
        vault: JSONObject,
        extra_old_keys: List<ByteArray> = emptyList(),
    ): ResealRunResult = run_storage_reseal(
        view = VaultKeyView.of(vault),
        api = server,
        store = MemoryProgressStore(),
        finish = { StorageRekeyFinish.DONE },
        sleep = {},
        steps = listOf(ratchet_states_step),
        extra_old_keys = extra_old_keys,
        owner_id = RATCHET_TEST_OWNER,
    )

    private fun assert_row_is_left_alone(name: String, vault: JSONObject, extra_old_keys: List<ByteArray> = emptyList()) =
        runBlocking {
            val server = RatchetRowServer(row_formats.getValue(name)(listed_key))
            val before = server.row

            val result = reseal(server, vault, extra_old_keys)

            assertTrue(name, server.posted.isEmpty())
            assertEquals(name, before, server.row)
            assertEquals(name, 1, result.counts.unreadable)
        }

    @Test
    fun a_synced_row_under_a_listed_prior_key_is_left_alone() =
        assert_row_is_left_alone("synced", vault(listOf(listed_key, trusted_key), emptyList(), listOf(listed_key)))

    @Test
    fun a_synced_row_under_a_listed_legacy_key_is_left_alone() =
        assert_row_is_left_alone("synced", vault(listOf(trusted_key), listOf(listed_key), listOf(listed_key)))

    @Test
    fun a_bound_row_under_a_listed_key_is_left_alone() {
        assert_row_is_left_alone("bound", vault(listOf(listed_key), emptyList(), listOf(listed_key)))
        assert_row_is_left_alone("bound", vault(emptyList(), listOf(listed_key), listOf(listed_key)))
    }

    @Test
    fun a_raw_row_under_a_listed_key_is_left_alone() {
        assert_row_is_left_alone("raw", vault(listOf(listed_key), emptyList(), listOf(listed_key)))
        assert_row_is_left_alone("raw", vault(emptyList(), listOf(listed_key), listOf(listed_key)))
    }

    @Test
    fun a_derived_row_under_a_listed_key_is_left_alone() {
        assert_row_is_left_alone("derived", vault(listOf(listed_key), emptyList(), listOf(listed_key)))
        assert_row_is_left_alone("derived", vault(emptyList(), listOf(listed_key), listOf(listed_key)))
    }

    @Test
    fun a_row_under_a_listed_local_key_is_left_alone() {
        for (name in row_formats.keys) {
            assert_row_is_left_alone(
                name,
                vault(listOf(trusted_key), emptyList(), listOf(listed_key)),
                extra_old_keys = listOf(listed_key.copyOf()),
            )
        }
    }

    @Test
    fun a_row_under_an_unlisted_earlier_key_is_still_resealed() = runBlocking {
        val vaults = listOf(
            vault(listOf(listed_key, trusted_key), emptyList(), listOf(listed_key)),
            vault(listOf(listed_key), listOf(trusted_key), listOf(listed_key)),
        )
        for (vault in vaults) {
            for ((name, make_row) in row_formats) {
                val server = RatchetRowServer(make_row(trusted_key))

                val result = reseal(server, vault)

                assertEquals(name, ResealRunStatus.DONE, result.status)
                assertEquals(name, 1, server.posted.size)
                assertEquals(name, 0, result.counts.unreadable)
            }
        }
    }

    @Test
    fun a_listed_key_still_opens_other_stored_items() {
        val keys = build_reseal_keys(VaultKeyView.of(vault(listOf(listed_key), emptyList(), listOf(listed_key))))!!
        val sealed = gcm_seal(listed_key, "stored".toByteArray(), null)

        assertArrayEquals("stored".toByteArray(), open_under_old(keys, sealed.ciphertext, sealed.nonce))
        assertTrue(keys.old_ratchet.isEmpty())
        keys.dispose()
    }

    private class CopyServer(val id: String, key: ByteArray) : ResealApi {
        var row: JsonObject = gcm_seal(derive_escrow_key(key), "copy".toByteArray(), escrow_aad_modes(id).first()).let {
            json_object("message_id" to id, "encrypted_plaintext" to it.ciphertext, "plaintext_nonce" to it.nonce)
        }
        val posted = mutableListOf<JsonObject>()

        override suspend fun get(path: String): ApiReply =
            ApiReply(200, json_object("entries" to JsonArray(listOf(row)), "next_cursor" to JsonNull))

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posted.add(body as JsonObject)
            row = body
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(404)

        fun opens_under(key: ByteArray): Boolean = opens_under_any(
            listOf(derive_escrow_key(key)),
            decode_b64(row.str("encrypted_plaintext"))!!,
            decode_b64(row.str("plaintext_nonce"))!!,
            escrow_aad_modes(id),
        )
    }

    private suspend fun reseal_copies(server: ResealApi, view: VaultKeyView, extra: List<ByteArray> = emptyList()) =
        run_storage_reseal(
            view = view,
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            sleep = {},
            steps = listOf(escrow_step),
            extra_old_keys = extra,
            owner_id = RATCHET_TEST_OWNER,
        )

    private fun listed_views(): List<VaultKeyView> = listOf(
        VaultKeyView.of(vault(listOf(listed_key, trusted_key), emptyList(), listOf(listed_key))),
        VaultKeyView.of(vault(listOf(trusted_key), listOf(listed_key), listOf(listed_key))),
        VaultKeyView.of(vault(listOf(listed_key, trusted_key), emptyList(), emptyList()))
            .copy(retired_key_hashes = listOf(StorageWriteKey.retired_key_hash(listed_key))),
    )

    @Test
    fun a_bound_copy_under_a_listed_key_is_left_alone() = runBlocking {
        for (view in listed_views()) {
            val server = CopyServer("v3:m1", listed_key)
            val before = server.row

            val result = reseal_copies(server, view)

            assertEquals(ResealRunStatus.DONE, result.status)
            assertTrue(server.posted.isEmpty())
            assertEquals(before, server.row)
            assertTrue(server.opens_under(listed_key))
            assertEquals(0, result.counts.unreadable)
        }
    }

    @Test
    fun an_unbound_copy_under_a_listed_key_is_still_resealed() = runBlocking {
        for (view in listed_views()) {
            val server = CopyServer("m1", listed_key)

            reseal_copies(server, view)

            assertEquals(1, server.posted.size)
            assertTrue(server.opens_under(data_key))
        }
    }

    @Test
    fun a_bound_copy_under_an_unlisted_earlier_key_is_still_resealed() = runBlocking {
        for (view in listed_views()) {
            val server = CopyServer("v3:m1", trusted_key)

            reseal_copies(server, view)

            assertEquals(1, server.posted.size)
            assertTrue(server.opens_under(data_key))
        }
    }

    @Test
    fun a_row_under_a_retired_key_needs_that_key_to_be_given() = runBlocking {
        val view = VaultKeyView.of(vault(listOf(listed_key, trusted_key), emptyList(), emptyList()))
            .copy(retired_key_hashes = listOf(StorageWriteKey.retired_key_hash(listed_key)))
        for (given in listOf(false, true)) {
            val server = RatchetRowServer(row_formats.getValue("synced")(listed_key))
            run_storage_reseal(
                view = view,
                api = server,
                store = MemoryProgressStore(),
                finish = { StorageRekeyFinish.DONE },
                sleep = {},
                steps = listOf(ratchet_states_step),
                extra_old_keys = if (given) listOf(listed_key.copyOf()) else emptyList(),
                owner_id = RATCHET_TEST_OWNER,
            )
            assertEquals(if (given) 1 else 0, server.posted.size)
        }
    }

    @Test
    fun a_vault_view_carries_the_retired_hashes() {
        val hash = StorageWriteKey.retired_key_hash(listed_key)
        val source = vault(listOf(listed_key), emptyList(), emptyList()).put(RETIRED_STORAGE_KEYS_FIELD, JSONArray(listOf(hash)))

        assertEquals(listOf(hash), VaultKeyView.of(source).retired_key_hashes)
    }

    @Test
    fun an_id_is_the_digest_of_the_label_a_separator_and_the_key() {
        val input = "aster-server-known-kek-v1".toByteArray() + byteArrayOf(0) + listed_key
        val expected = encode_b64(MessageDigest.getInstance("SHA-256").digest(input))

        assertEquals(expected, server_known_kek_id(listed_key))
        assertNull(server_known_kek_id(ByteArray(16)))
    }

    @Test
    fun merged_ids_keep_order_and_the_newest_entries() {
        assertEquals(listOf("a", "b", "c"), merge_server_known_ids(listOf("a", "b"), listOf("b", "c")))
        val full = (1..MAX_SERVER_KNOWN_KEK_IDS).map { "id$it" }
        assertEquals(full.drop(1) + "new", merge_server_known_ids(full, listOf("new")))
    }

    @Test
    fun recording_the_same_ids_twice_changes_nothing() {
        val vault = JSONObject()

        assertTrue(record_server_known_ids(vault, listOf("a", "b")))
        assertFalse(record_server_known_ids(vault, listOf("b")))
        assertEquals(listOf("a", "b"), server_known_kek_ids(vault))
    }

    @Test
    fun both_proof_versions_are_listed_for_every_salt() {
        val salts = listOf(ByteArray(16) { 1 }, ByteArray(0), ByteArray(16) { 2 }, ByteArray(16) { 1 })
        val first = ByteArray(32) { 1 }
        val second = ByteArray(32) { 2 }

        val ids = login_proof_ids(ByteArray(4), salts) { _, salt -> ByteArray(32) { salt[0] } }

        val expected = listOf(first, LoginProof.derive_v2(first), second, LoginProof.derive_v2(second))
        assertEquals(expected.map { server_known_kek_id(it) }, ids)
    }

    @Test
    fun the_session_proof_is_listed_without_a_salt() {
        val store = SessionKeyStore(null)
        store.put(listed_key.copyOf())

        assertEquals(listOf(server_known_kek_id(listed_key)), session_login_proof_ids(store, ByteArray(4)))
        assertArrayEquals(listed_key, store.get())
    }

    @Test
    fun a_vault_write_keeps_ids_from_both_copies() {
        val server = JSONObject().put("server_known_kek_ids", JSONArray(listOf("a", "b")))
        val next = JSONObject().put("server_known_kek_ids", JSONArray(listOf("b", "c")))

        preserve_vault_fields(server, next, LocalStorageKeys.NONE, false, "x")

        assertEquals(listOf("a", "b", "c"), server_known_kek_ids(next))
    }

    @Test
    fun published_ids_reach_the_saved_vault_once() = runBlocking {
        val server = SavedVault(vault(listOf(trusted_key), emptyList(), listOf(trusted_key)))
        val updater = VaultUpdater(server, PlainCodec(), { "user-1" }, Mutex(), { _, _ -> })
        val id = server_known_kek_id(listed_key)!!

        publish_server_known_ids(updater, listOf(id))
        publish_server_known_ids(updater, listOf(id))

        assertEquals(1, server.puts)
        assertEquals(listOf(server_known_kek_id(trusted_key), id), server_known_kek_ids(server.vault))
        assertNotNull(server.vault.optJSONObject("storage_rekey"))
    }

    private class PlainCodec : StorageVaultCodec {
        override fun decrypt(encrypted_vault: String, vault_nonce: String): JSONObject? =
            decode_b64(encrypted_vault)?.let { JSONObject(String(it, Charsets.UTF_8)) }

        override fun encrypt(vault: JSONObject): SealedVault =
            SealedVault(encode_b64(vault.toString().toByteArray(Charsets.UTF_8)), "bm9uY2U=")

        override fun password_keys(vault: JSONObject): List<ByteArray> = emptyList()

        override fun generate_key(): ByteArray = ByteArray(32)

        override fun fingerprints(vault: JSONObject): List<String> = emptyList()
    }

    private class SavedVault(var vault: JSONObject) : ResealApi {
        var puts = 0

        private fun sealed(): String = encode_b64(vault.toString().toByteArray(Charsets.UTF_8))

        private fun digest(sealed: String): String =
            MessageDigest.getInstance("SHA-256").digest(sealed.toByteArray()).joinToString("") { "%02x".format(it) }

        override suspend fun get(path: String): ApiReply {
            val sealed = sealed()
            return ApiReply(
                200,
                json_object("encrypted_vault" to sealed, "vault_nonce" to "bm9uY2U=", "vault_sha256" to digest(sealed)),
            )
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply = ApiReply(404)

        override suspend fun put(path: String, body: JsonElement): ApiReply {
            puts += 1
            vault = JSONObject(String(decode_b64((body as JsonObject).str("encrypted_vault"))!!, Charsets.UTF_8))
            return ApiReply(200, json_object("ok" to true))
        }
    }

    @Test
    fun an_id_waits_while_its_key_is_still_kept() {
        val id = server_known_kek_id(listed_key)!!
        val vaults = listOf(
            vault(listOf(listed_key), emptyList(), emptyList()),
            vault(emptyList(), listOf(listed_key), emptyList()),
        )
        for (source in vaults) {
            assertTrue(record_server_known_ids(source, listOf(id)))

            assertFalse(id in server_known_kek_ids(source))
            assertTrue(id in VaultKeyView.of(source).server_known_kek_ids)
            assertFalse(record_server_known_ids(source, listOf(id)))
        }
    }

    @Test
    fun an_id_whose_key_is_not_kept_is_listed_at_once() {
        val id = server_known_kek_id(listed_key)!!
        val source = vault(listOf(trusted_key), emptyList(), emptyList())

        assertTrue(record_server_known_ids(source, listOf(id)))

        assertEquals(listOf(id), server_known_kek_ids(source))
    }

    @Test
    fun a_row_under_a_key_with_a_waiting_id_is_left_alone() {
        for (name in row_formats.keys) {
            val source = vault(listOf(trusted_key), listOf(listed_key), emptyList())
            record_server_known_ids(source, listOf(server_known_kek_id(listed_key)!!))

            assertTrue(server_known_kek_ids(source).isEmpty())
            assert_row_is_left_alone(name, source)
        }
    }

    @Test
    fun a_list_longer_than_the_limit_settles_after_one_write() {
        val ids = (1..MAX_SERVER_KNOWN_KEK_IDS + 6).map { "id$it" }
        val source = JSONObject()

        assertTrue(record_server_known_ids(source, ids))
        assertFalse(record_server_known_ids(source, ids))
        assertEquals(ids.takeLast(MAX_SERVER_KNOWN_KEK_IDS), server_known_kek_ids(source))
    }

    @Test
    fun a_password_change_leaves_the_outgoing_ids_waiting() {
        val outgoing = mapOf(1 to listed_key, 2 to trusted_key)
        val ids = outgoing.values.map { server_known_kek_id(it)!! }
        val source = vault(emptyList(), emptyList(), emptyList()).put("kdf_version", 2)

        retain_password_storage_keys(source, byteArrayOf(5), ::encode_b64, { _, version -> outgoing.getValue(version ?: 1).copyOf() })
        record_server_known_ids(source, ids)

        assertEquals(2, source.getJSONArray("legacy_keks").length())
        assertTrue(server_known_kek_ids(source).isEmpty())
        assertTrue(VaultKeyView.of(source).server_known_kek_ids.containsAll(ids))
    }
}
