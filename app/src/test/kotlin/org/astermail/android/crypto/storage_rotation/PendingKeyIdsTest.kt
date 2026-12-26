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
import org.astermail.android.auth.STORAGE_REKEY_DONE
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingKeyIdsTest {

    private val data_key = ByteArray(32) { 7 }
    private val kept_key = ByteArray(32) { (it + 20).toByte() }
    private val other_key = ByteArray(32) { (it + 60).toByte() }
    private val kept_id = server_known_kek_id(kept_key)!!
    private var sweeps = 0

    private fun vault(state: String = STORAGE_REKEY_DONE): JSONObject = JSONObject()
        .put("data_kek", encode_b64(data_key))
        .put("data_kek_random", true)
        .put("storage_rekey", JSONObject().put("state", state).put("prior_keys", JSONArray()))
        .put("legacy_keks", JSONArray().put(JSONObject().put("k", encode_b64(kept_key)).put("added_at", "x")))

    private fun waiting_vault(state: String = STORAGE_REKEY_DONE): JSONObject =
        vault(state).also { record_server_known_ids(it, listOf(kept_id)) }

    private suspend fun run_rows(
        source: JSONObject,
        api: ResealApi,
        steps: List<ResealStep>,
        sweep: Boolean,
        store: ProgressStore = MemoryProgressStore(),
        keys: List<ByteArray> = emptyList(),
        is_cancelled: () -> Boolean = { false },
    ): ResealRunResult = run_storage_reseal(
        view = VaultKeyView.of(source),
        api = api,
        store = store,
        finish = { StorageRekeyFinish.DONE },
        sleep = {},
        is_cancelled = is_cancelled,
        steps = steps,
        extra_old_keys = keys,
        sweep = sweep,
        tally = sweep,
        blocking = if (sweep) ::pending_blocked_rows else ::blocked_rows,
        owner_id = RATCHET_TEST_OWNER,
    )

    private suspend fun settle(
        source: JSONObject,
        api: ResealApi,
        steps: List<ResealStep>,
        reseal: ResealRunResult = ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts()),
        attempts: ProgressStore = MemoryProgressStore(),
        now_ms: Long = 1_000L,
    ): Set<String> = settle_pending_ids(
        VaultKeyView.of(source),
        pending_storage_keys(source),
        reseal,
        attempts,
        now_ms,
    ) { keys ->
        sweeps += 1
        run_rows(source, api, steps, sweep = true, keys = keys)
    }

    private class CopyServer(id: String, key: ByteArray) : ResealApi {
        var row: JsonObject = gcm_seal(derive_escrow_key(key), "copy".toByteArray(), escrow_aad_modes(id).first()).let {
            json_object("message_id" to id, "encrypted_plaintext" to it.ciphertext, "plaintext_nonce" to it.nonce)
        }

        override suspend fun get(path: String): ApiReply =
            ApiReply(200, json_object("entries" to JsonArray(listOf(row)), "next_cursor" to JsonNull))

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            row = body as JsonObject
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(404)
    }

    @Test
    fun an_id_is_listed_after_its_copies_are_moved() = runBlocking {
        val source = waiting_vault()
        val server = CopyServer("m1", kept_key)

        val resealed = settle(source, server, listOf(escrow_step))

        assertEquals(setOf(kept_id), resealed)
        assertTrue(record_server_known_ids(source, listOf(kept_id), resealed))
        assertEquals(listOf(kept_id), server_known_kek_ids(source))
        assertTrue(pending_kek_ids(source).isEmpty())
        assertFalse(source.has("pending_kek_ids"))
        assertFalse(record_server_known_ids(source, listOf(kept_id)))
    }

    @Test
    fun a_full_run_lists_the_id_without_another_pass() = runBlocking {
        val source = waiting_vault(STORAGE_REKEY_PENDING)
        val server = CopyServer("m1", kept_key)
        val reseal = run_rows(source, server, listOf(escrow_step), sweep = false)

        assertEquals(setOf(kept_id), settle(source, server, listOf(escrow_step), reseal))
        assertEquals(0, sweeps)
    }

    @Test
    fun a_bound_copy_left_under_the_key_keeps_the_id_waiting() = runBlocking {
        for (state in listOf(STORAGE_REKEY_DONE, STORAGE_REKEY_PENDING)) {
            val source = waiting_vault(state)
            val server = CopyServer("v3:m1", kept_key)
            val before = server.row
            val reseal = run_rows(source, server, listOf(escrow_step), sweep = false)

            assertTrue(settle(source, server, listOf(escrow_step), reseal).isEmpty())
            assertEquals(before, server.row)
        }
    }

    @Test
    fun a_ratchet_row_left_under_the_key_keeps_the_id_waiting() = runBlocking {
        val derived = gcm_seal(derive_ratchet_key(kept_key), ratchet_test_state().toByteArray(Charsets.UTF_8), null)
        val raw = gcm_seal(kept_key, ratchet_test_state().toByteArray(Charsets.UTF_8), null)
        val synced = ratchet_sync_row(kept_key)
        val rows = listOf(synced) + listOf(derived, raw).map {
            synced.plus_fields("encrypted_state" to it.ciphertext, "state_nonce" to it.nonce)
        }
        for (row in rows) {
            for (state in listOf(STORAGE_REKEY_DONE, STORAGE_REKEY_PENDING)) {
                val source = waiting_vault(state)
                val server = RatchetRowServer(row)
                val reseal = run_rows(source, server, listOf(ratchet_states_step), sweep = false)

                assertTrue(settle(source, server, listOf(ratchet_states_step), reseal).isEmpty())
                assertTrue(server.posted.isEmpty())
            }
        }
    }

    @Test
    fun a_row_under_another_key_does_not_hold_the_id_back() = runBlocking {
        val source = waiting_vault()

        val resealed = settle(source, RatchetRowServer(ratchet_sync_row(other_key)), listOf(ratchet_states_step))

        assertEquals(setOf(kept_id), resealed)
    }

    @Test
    fun a_failed_or_stopped_pass_lists_nothing_and_runs_again() = runBlocking {
        val source = waiting_vault()
        val attempts = MemoryProgressStore()
        for (status in listOf(ResealRunStatus.INTERRUPTED, ResealRunStatus.DEFERRED, ResealRunStatus.FAILED, ResealRunStatus.SUPERSEDED)) {
            val resealed = settle_pending_ids(
                VaultKeyView.of(source),
                pending_storage_keys(source),
                ResealRunResult(ResealRunStatus.NOT_NEEDED, StepCounts()),
                attempts,
                1_000L,
            ) { ResealRunResult(status, StepCounts()) }

            assertTrue(resealed.isEmpty())
        }

        val server = CopyServer("m1", kept_key)
        assertEquals(setOf(kept_id), settle(source, server, listOf(escrow_step), attempts = attempts))
    }

    @Test
    fun a_resumed_pass_remembers_rows_left_before_the_stop() = runBlocking {
        val source = waiting_vault()
        val store = MemoryProgressStore()
        val keys = pending_storage_keys(source)
        var stop = false
        val stopping_step = object : ResealStep {
            override val name = "stopping"
            override suspend fun run(ctx: ResealContext): StepResult = if (stop) StepResult.INTERRUPTED else StepResult.DONE
        }
        val steps = listOf(escrow_step, stopping_step)
        val server = CopyServer("v3:m1", kept_key)
        stop = true
        assertEquals(ResealRunStatus.INTERRUPTED, run_rows(source, server, steps, true, store, keys).status)
        stop = false

        val result = run_rows(source, server, steps, true, store, keys)

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(1, result.blocked_total)
    }

    @Test
    fun a_pass_that_leaves_rows_waits_before_the_next_one() = runBlocking {
        val source = waiting_vault()
        val attempts = MemoryProgressStore()
        val server = CopyServer("v3:m1", kept_key)
        val steps = listOf(escrow_step)

        settle(source, server, steps, attempts = attempts, now_ms = 1_000L)
        settle(source, server, steps, attempts = attempts, now_ms = 1_000L + PENDING_ID_SWEEP_WAIT_MS - 1)
        assertEquals(1, sweeps)

        server.row = CopyServer("v3:m1", data_key).row
        val later = settle(source, server, steps, attempts = attempts, now_ms = 1_000L + PENDING_ID_SWEEP_WAIT_MS)

        assertEquals(2, sweeps)
        assertEquals(setOf(kept_id), later)
    }

    @Test
    fun only_kept_keys_with_a_waiting_id_are_checked() {
        val source = waiting_vault()

        assertArrayEquals(kept_key, pending_storage_keys(source).single())
        assertTrue(pending_storage_keys(source, listOf(kept_key)).isEmpty())
        assertTrue(pending_storage_keys(vault()).isEmpty())
    }

    @Test
    fun a_vault_write_keeps_waiting_ids_until_they_are_listed() {
        val next = JSONObject()
        merge_kek_id_fields(waiting_vault(), next)
        assertEquals(listOf(kept_id), pending_kek_ids(next))

        next.remove("pending_kek_ids")
        next.put("server_known_kek_ids", JSONArray(listOf(kept_id)))
        merge_kek_id_fields(waiting_vault(), next)
        assertTrue(pending_kek_ids(next).isEmpty())
        assertEquals(listOf(kept_id), server_known_kek_ids(next))
    }

    @Test
    fun a_saved_vault_lists_the_id_only_while_the_same_key_is_in_use() = runBlocking {
        val same = SavedVault(waiting_vault())
        publish_server_known_ids(updater(same), listOf(kept_id), setOf(kept_id), encode_b64(data_key))
        assertEquals(listOf(kept_id), server_known_kek_ids(same.vault))

        val changed = SavedVault(waiting_vault())
        publish_server_known_ids(updater(changed), listOf(kept_id), setOf(kept_id), encode_b64(other_key))
        assertTrue(server_known_kek_ids(changed.vault).isEmpty())

        val unfinished = SavedVault(waiting_vault(STORAGE_REKEY_PENDING))
        publish_server_known_ids(updater(unfinished), listOf(kept_id), setOf(kept_id), encode_b64(data_key))
        assertTrue(server_known_kek_ids(unfinished.vault).isEmpty())
        assertEquals(listOf(kept_id), pending_kek_ids(unfinished.vault))
    }

    private fun updater(server: ResealApi) = VaultUpdater(server, PlainCodec(), { "user-1" }, Mutex(), { _, _ -> })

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
}
