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

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.astermail.android.crypto.StorageWriteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeKeyRowsTest {

    private val data_key = ByteArray(32) { 7 }
    private val earlier_key = ByteArray(32) { (it + 40).toByte() }
    private val other_key = ByteArray(32) { (it + 90).toByte() }
    private val materials = listOf(" Undefined ")
    private var retired = 0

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

    private fun probe_keys(): List<ByteArray> {
        val keys = StorageWriteKey.placeholder_probe_keys(materials)
        assertTrue(keys.size > StorageWriteKey.public_mail_kek_raws().size)
        return keys
    }

    private fun view(): VaultKeyView = ratchet_test_view(data_key).copy(legacy_keks = listOf(encode_b64(earlier_key)))

    private suspend fun verify(api: ResealApi, step: ResealStep): ResealRunResult = run_public_constant_verify(
        view = view(),
        api = api,
        store = MemoryProgressStore(),
        use_pending = { false },
        use_seq = { 0L },
        clear_use = {},
        retire = {
            retired += 1
            true
        },
        sleep = {},
        identity_materials = { materials },
        steps = listOf(step),
        owner_id = RATCHET_TEST_OWNER,
    )

    private class CopyServer(private val id: String, key: ByteArray) : ResealApi {
        var row: JsonObject = gcm_seal(derive_escrow_key(key), "copy".toByteArray(), escrow_aad_modes(id).first()).let {
            json_object("message_id" to id, "encrypted_plaintext" to it.ciphertext, "plaintext_nonce" to it.nonce)
        }
        val posted = mutableListOf<String>()

        override suspend fun get(path: String): ApiReply =
            ApiReply(200, json_object("entries" to JsonArray(listOf(row)), "next_cursor" to JsonNull))

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posted.add(path)
            row = body as JsonObject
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

    @Test
    fun only_earlier_keys_reseal_ratchet_states_and_bound_copies() {
        val keys = build_reseal_keys(view(), include_constants = true, constant_materials = materials)!!
        val probes = probe_keys()

        assertEquals(1 + probes.size, keys.old_aes.size)
        assertEquals(1 + probes.size, keys.old_escrow.size)
        assertSame(keys.old_aes.first(), keys.old_ratchet_raw.single())
        assertSame(keys.old_escrow.first(), keys.old_bound_escrow.single())
        assertEquals(1, keys.old_ratchet.size)
        assertEquals(1, keys.old_ratchet_sync.size)
        assertEquals(probes.size, keys.probe_ratchet.size)
        assertEquals(probes.size, keys.probe_ratchet_sync.size)
        keys.dispose()
        assertTrue((keys.probe_ratchet + keys.probe_ratchet_sync).all { key -> key.all { it == 0.toByte() } })
    }

    @Test
    fun a_bound_copy_under_a_probe_key_stays_as_stored_and_the_pass_completes() = runBlocking {
        for ((index, probe) in probe_keys().withIndex()) {
            val server = CopyServer("v3:m1", probe)
            val before = server.row

            val result = verify(server, escrow_step)

            assertEquals(ResealRunStatus.DONE, result.status)
            assertTrue(server.posted.isEmpty())
            assertEquals(before, server.row)
            assertEquals(0, result.counts.unreadable)
            assertEquals(index + 1, retired)
        }
    }

    @Test
    fun an_unbound_copy_under_a_probe_key_is_still_resealed() = runBlocking {
        for ((index, probe) in probe_keys().withIndex()) {
            val server = CopyServer("m1", probe)

            verify(server, escrow_step)

            assertEquals(listOf(ESCROW_UPSERT_PATH), server.posted)
            assertTrue(server.opens_under(data_key))
            assertEquals(index + 1, retired)
        }
    }

    @Test
    fun a_bound_copy_under_an_earlier_key_is_still_resealed() = runBlocking {
        val server = CopyServer("v3:m1", earlier_key)

        verify(server, escrow_step)

        assertEquals(listOf(ESCROW_UPSERT_PATH), server.posted)
        assertTrue(server.opens_under(data_key))
        assertEquals(1, retired)
    }

    @Test
    fun a_ratchet_state_under_a_probe_key_stays_as_stored_and_the_pass_completes() = runBlocking {
        var runs = 0
        for ((name, make_row) in row_formats) {
            for (probe in probe_keys()) {
                val server = RatchetRowServer(make_row(probe))
                val before = server.row

                val result = verify(server, ratchet_states_step)

                runs += 1
                assertEquals(name, ResealRunStatus.DONE, result.status)
                assertTrue(name, server.posted.isEmpty())
                assertEquals(name, before, server.row)
                assertEquals(name, 1, result.counts.current)
                assertEquals(name, 0, result.counts.unreadable)
                assertEquals(name, runs, retired)
            }
        }
    }

    @Test
    fun a_ratchet_state_under_an_earlier_key_is_still_resealed() = runBlocking {
        for ((name, make_row) in row_formats) {
            val server = RatchetRowServer(make_row(earlier_key))

            val result = verify(server, ratchet_states_step)

            assertEquals(name, 1, server.posted.size)
            assertEquals(name, 1, result.counts.resealed)
        }
        val synced = RatchetRowServer(ratchet_sync_row(earlier_key))
        verify(synced, ratchet_states_step)
        assertNotNull(open_ratchet_sync_row(synced.row, data_key))
    }

    @Test
    fun a_ratchet_state_no_key_opens_keeps_the_pass_open() = runBlocking {
        for ((name, make_row) in row_formats) {
            val server = RatchetRowServer(make_row(other_key))

            val result = verify(server, ratchet_states_step)

            assertEquals(name, PUBLIC_CONSTANT_VERIFY_BLOCKED, result.reason)
            assertEquals(name, 1, result.counts.unreadable)
            assertTrue(name, server.posted.isEmpty())
        }
        assertEquals(0, retired)
    }

    @Test
    fun a_ratchet_state_under_a_shared_key_does_not_hold_an_earlier_key() = runBlocking {
        var runs = 0
        for ((name, make_row) in row_formats) {
            for (shared in StorageWriteKey.public_mail_kek_raws()) {
                val server = RatchetRowServer(make_row(shared))
                val before = server.row

                run_legacy_key_sweep(
                    set_aside = { true },
                    view = ratchet_test_view(data_key),
                    api = server,
                    store = MemoryProgressStore(),
                    held_moves = MemoryProgressStore(),
                    legacy_keys = listOf(earlier_key.copyOf()),
                    held_old_keys = emptyList(),
                    retire = {
                        retired += 1
                        true
                    },
                    sleep = {},
                    steps = listOf(ratchet_states_step),
                    owner_id = RATCHET_TEST_OWNER,
                )

                runs += 1
                assertEquals(name, before, server.row)
                assertEquals(name, runs, retired)
            }
        }
    }
}
