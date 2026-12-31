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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.astermail.android.api.ApiError
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageKeyRetentionTest {

    private val current_raw = ByteArray(32) { 41 }
    private val prior_raw = ByteArray(32) { 42 }
    private val legacy_raw = ByteArray(32) { 43 }
    private val current_kek = encode_b64(current_raw)
    private val prior_kek = encode_b64(prior_raw)
    private val legacy_kek = encode_b64(legacy_raw)

    private fun rotated_vault(): JSONObject = JSONObject()
        .put("identity_key", "identity")
        .put("data_kek", current_kek)
        .put("data_kek_random", true)
        .put("storage_rekey", JSONObject().put("state", "pending").put("prior_keys", JSONArray().put(prior_kek)))
        .put("legacy_keks", JSONArray().put(JSONObject().put("k", legacy_kek).put("added_at", "x")))

    @Test
    fun retention_ids_match_the_shared_vectors() {
        assertEquals("GvBHwGOtmA7h68hcMxJfrz1rQUcMSuSy/PT0B5cNncc=", storage_key_retention_id(ByteArray(32)))
        assertEquals(
            "VPcIuEL6bDPAedto8q2VwmVNDTJdnIznvQpz1MBTVnE=",
            storage_key_retention_id(ByteArray(32) { it.toByte() }),
        )
    }

    @Test
    fun collected_ids_name_only_the_current_random_key() {
        val ids = collect_storage_key_ids(rotated_vault())!!
        assertEquals(storage_key_retention_id(current_raw), ids.current)
        assertTrue(ids.retained.isEmpty())
    }

    @Test
    fun a_replaced_random_key_is_reported_as_retained() {
        val replaced = JSONObject().put("data_kek", prior_kek).put("data_kek_random", true)
        val ids = collect_storage_key_ids(rotated_vault(), replaced)!!
        assertEquals(listOf(storage_key_retention_id(prior_raw)), ids.retained)
    }

    @Test
    fun a_replaced_key_the_vault_no_longer_holds_is_not_reported() {
        val dropped = encode_b64(ByteArray(32) { 44 })
        val replaced = JSONObject().put("data_kek", dropped).put("data_kek_random", true)
        assertTrue(collect_storage_key_ids(rotated_vault(), replaced)!!.retained.isEmpty())
    }

    @Test
    fun a_replaced_key_that_is_not_random_is_not_reported() {
        val replaced = JSONObject().put("data_kek", prior_kek)
        assertTrue(collect_storage_key_ids(rotated_vault(), replaced)!!.retained.isEmpty())
    }

    @Test
    fun a_current_key_that_is_not_random_sends_no_ids() {
        assertNull(collect_storage_key_ids(JSONObject().put("data_kek", current_kek)))
    }

    @Test
    fun a_vault_without_a_storage_key_sends_no_ids() {
        assertNull(collect_storage_key_ids(JSONObject().put("identity_key", "identity")))
        assertNull(collect_storage_key_ids(JSONObject().put("data_kek", encode_b64(ByteArray(16)))))
    }

    @Test
    fun only_a_retention_conflict_is_retried() = runBlocking {
        var calls = 0
        val result = retry_after_storage_key_conflict {
            calls += 1
            if (calls < 2) throw ApiError.Conflict("refused", STORAGE_KEY_RETENTION_CODE)
            "written"
        }
        assertEquals("written", result)
        assertEquals(2, calls)

        var other_calls = 0
        val thrown = runCatching {
            retry_after_storage_key_conflict<String> {
                other_calls += 1
                throw ApiError.Conflict("changed", VAULT_CHANGED_CODE)
            }
        }.exceptionOrNull()
        assertTrue(thrown is ApiError.Conflict)
        assertEquals(1, other_calls)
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

    private class GuardedServer(initial: JSONObject) : ResealApi {
        var vault: JSONObject = initial
        var recorded: String? = null
        var refusals = 0
        var puts = 0
        val sent_ids = mutableListOf<JsonObject?>()

        fun sealed(): String = encode_b64(vault.toString().toByteArray(Charsets.UTF_8))

        fun digest(sealed: String): String =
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
            val obj = body as JsonObject
            val ids = obj["storage_key_ids"] as? JsonObject
            sent_ids.add(ids)
            val listed = ids?.let { listOfNotNull(it.str("current")) + it.strings("retained") }.orEmpty()
            val must_keep = recorded
            if (must_keep != null && must_keep !in listed) {
                refusals += 1
                return ApiReply(409, null, STORAGE_KEY_RETENTION_CODE)
            }
            if (obj.str("expected_vault_sha256") != digest(sealed())) return ApiReply(409, null, VAULT_CHANGED_CODE)
            puts += 1
            vault = JSONObject(String(decode_b64(obj.str("encrypted_vault"))!!, Charsets.UTF_8))
            return ApiReply(200, json_object("ok" to true))
        }
    }

    @Test
    fun a_vault_write_sends_the_storage_key_ids_the_server_checks() = runBlocking {
        val server = GuardedServer(rotated_vault())
        server.recorded = storage_key_retention_id(current_raw)
        val updater = VaultUpdater(
            api = server,
            codec = Codec(),
            user_id = { "user-1" },
            lock = Mutex(),
            on_vault_changed = { _, _ -> },
            now = { "2026-12-08T00:00:00Z" },
            local_keys = { LocalStorageKeys.NONE },
        )

        val outcome = updater.update { draft ->
            draft.vault.put("recovery_codes", JSONArray().put("new"))
            VaultEdit.CHANGED
        }

        assertTrue(outcome is VaultUpdateOutcome.Written)
        assertEquals(0, server.refusals)
        assertEquals(1, server.puts)
        assertEquals(storage_key_retention_id(current_raw), server.sent_ids.last()!!.str("current"))
        assertEquals(current_kek, server.vault.getString("data_kek"))
    }

    @Test
    fun a_stale_local_vault_cannot_drop_the_rotated_storage_key() = runBlocking {
        val stale = JSONObject().put("identity_key", "identity").put("data_kek", legacy_kek)
        val server = GuardedServer(stale)
        server.recorded = storage_key_retention_id(legacy_raw)
        var raced = false
        val updater = VaultUpdater(
            api = server,
            codec = Codec(),
            user_id = { "user-1" },
            lock = Mutex(),
            on_vault_changed = { _, _ -> },
            now = { "2026-12-08T00:00:00Z" },
            local_keys = { LocalStorageKeys.NONE },
        )

        val outcome = updater.update { draft ->
            if (!raced) {
                raced = true
                server.vault = rotated_vault()
                server.recorded = storage_key_retention_id(current_raw)
            }
            draft.vault.put("recovery_codes", JSONArray().put("new"))
            VaultEdit.CHANGED
        }

        assertTrue(outcome is VaultUpdateOutcome.Written)
        assertEquals(current_kek, server.vault.getString("data_kek"))
        val kept = server.vault.getJSONArray("legacy_keks")
        assertTrue((0 until kept.length()).any { kept.getJSONObject(it).getString("k") == legacy_kek })
    }
}
