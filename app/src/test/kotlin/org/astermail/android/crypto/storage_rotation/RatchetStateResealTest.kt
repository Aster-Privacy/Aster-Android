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
import kotlinx.serialization.json.JsonObject
import org.astermail.android.auth.STORAGE_REKEY_DONE
import org.astermail.android.mail.ratchet.RatchetDhKeyPair
import org.astermail.android.mail.ratchet.RatchetState
import org.astermail.android.mail.ratchet.RatchetStateContainer
import org.astermail.android.mail.ratchet.RatchetStateHeader
import org.astermail.android.mail.ratchet.RatchetStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal const val RATCHET_TEST_OWNER = "account-a"
internal const val RATCHET_TEST_CONVERSATION = "conversation-a"
internal const val RATCHET_TEST_SYNC_VERSION = 3L

internal class RatchetRowServer(
    row: JsonObject,
    private val always_conflict: Boolean = false,
    private val always_reject: Boolean = false,
) : ResealApi {
    var row: JsonObject = row
        private set
    val calls = ArrayList<String>()
    val posted = ArrayList<JsonObject>()

    override suspend fun get(path: String): ApiReply {
        calls.add(path)
        return ApiReply(200, JsonArray(listOf(row)))
    }

    override suspend fun post(path: String, body: JsonElement): ApiReply {
        calls.add(path)
        val items = ((body as JsonObject)["ratchet_states"] as JsonArray).map { it as JsonObject }
        posted.addAll(items)
        if (always_reject) return ApiReply(400)
        if (always_conflict) {
            val conflict = json_object("id" to row.str("id"), "state_version" to 9)
            return ApiReply(
                200,
                json_object(
                    "skipped_ids" to JsonArray(listOfNotNull(row["id"])),
                    "ratchet_conflicts" to JsonArray(listOf(conflict)),
                ),
            )
        }
        val item = items.single()
        row = row.plus_fields(
            "encrypted_state" to item.str("encrypted_state"),
            "state_nonce" to item.str("state_nonce"),
            "state_version" to 5,
        )
        return ApiReply(200, json_object("ok" to true))
    }

    override suspend fun put(path: String, body: JsonElement): ApiReply = throw IllegalStateException("unexpected put")
}

internal fun ratchet_test_state(): String {
    val state = RatchetState(
        conversation_id = RATCHET_TEST_CONVERSATION,
        dh_keypair = RatchetDhKeyPair("public", "private"),
        root_key = "root",
    )
    return RatchetStateContainer.encode(RATCHET_TEST_CONVERSATION, state, RATCHET_TEST_SYNC_VERSION)
}

internal fun ratchet_sync_row(raw_key: ByteArray, header_version: Long = RATCHET_TEST_SYNC_VERSION): JsonObject {
    val header = RatchetStateContainer.encode_header(RatchetStateHeader(0L, header_version))
    val aad = RatchetStateContainer.sync_aad(RATCHET_TEST_OWNER, RATCHET_TEST_CONVERSATION, header)
    val sealed = gcm_seal(
        RatchetStateStore.sync_state_key_from_master(raw_key),
        ratchet_test_state().toByteArray(Charsets.UTF_8),
        aad,
    )
    return json_object(
        "id" to "row-a",
        "conversation_id" to encode_b64(RATCHET_TEST_CONVERSATION.toByteArray(Charsets.UTF_8)),
        "encrypted_state" to encode_b64(header + decode_b64(sealed.ciphertext)!!),
        "state_nonce" to sealed.nonce,
        "state_version" to 4,
    )
}

internal fun open_ratchet_sync_row(row: JsonObject, raw_key: ByteArray): String? {
    val payload = RatchetStateContainer.split_payload(decode_b64(row.str("encrypted_state"))!!) ?: return null
    val aad = RatchetStateContainer.sync_aad(RATCHET_TEST_OWNER, RATCHET_TEST_CONVERSATION, payload.header_bytes)
    val key = RatchetStateStore.sync_state_key_from_master(raw_key)
    return gcm_open(key, payload.ciphertext, decode_b64(row.str("state_nonce"))!!, aad)?.toString(Charsets.UTF_8)
}

internal fun ratchet_test_view(data_key: ByteArray): VaultKeyView = VaultKeyView(
    data_kek = encode_b64(data_key),
    data_kek_random = true,
    storage_rekey_state = STORAGE_REKEY_DONE,
    prior_keys = emptyList(),
    legacy_keks = emptyList(),
)

class RatchetStateResealTest {

    private val data_key = ByteArray(32) { 7 }
    private val legacy_key = ByteArray(32) { (it + 40).toByte() }
    private val unknown_key = ByteArray(32) { (it + 90).toByte() }
    private var retired = 0

    private suspend fun sweep(
        api: ResealApi,
        store: ProgressStore = MemoryProgressStore(),
        held_old_keys: List<ByteArray> = emptyList(),
    ): ResealRunResult = run_legacy_key_sweep(
        set_aside = { true },
        view = ratchet_test_view(data_key),
        api = api,
        store = store,
        held_moves = MemoryProgressStore(),
        legacy_keys = listOf(legacy_key.copyOf()),
        held_old_keys = held_old_keys,
        retire = {
            retired += 1
            true
        },
        sleep = {},
        steps = listOf(ratchet_states_step),
        owner_id = RATCHET_TEST_OWNER,
    )

    @Test
    fun an_unsettled_ratchet_row_keeps_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val before = server.row

        val result = sweep(server)

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(1, result.counts.unreadable)
        assertEquals(0, retired)
        assertEquals(before, server.row)
    }

    @Test
    fun a_row_whose_header_disagrees_with_its_state_is_left_alone_and_keeps_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key, header_version = RATCHET_TEST_SYNC_VERSION + 1))

        sweep(server)

        assertTrue(server.posted.isEmpty())
        assertEquals(0, retired)
    }

    @Test
    fun a_synced_ratchet_row_is_resealed_before_the_old_key_is_retired() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))

        val result = sweep(server)

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(1, server.posted.size)
        assertEquals("4", server.posted.single()["expected_version"].toString())
        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, data_key))
        assertEquals(1, retired)
    }

    @Test
    fun a_version_conflict_keeps_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_conflict = true)

        val result = sweep(server)

        assertEquals(ResealRunStatus.INTERRUPTED, result.status)
        assertEquals(LEGACY_KEY_SWEEP_BLOCKED, result.reason)
        assertEquals(1, result.counts.conflicts)
        assertEquals(0, retired)
        assertNotNull(open_ratchet_sync_row(server.row, legacy_key))
    }

    @Test
    fun a_fully_settled_run_retires_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(data_key))

        val result = sweep(server)

        assertEquals(ResealRunStatus.DONE, result.status)
        assertTrue(server.posted.isEmpty())
        assertEquals(1, retired)
    }

    @Test
    fun a_row_under_a_key_that_stays_readable_does_not_hold_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))

        val result = sweep(server, held_old_keys = listOf(unknown_key.copyOf()))

        assertEquals(1, result.counts.current)
        assertEquals(1, retired)
    }

    @Test
    fun saved_progress_from_an_earlier_version_checks_the_rows_again() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val earlier = ResealProgress(storage_key_id(data_key))
        earlier.steps["ratchet_states"] = StepProgress(done = true)

        sweep(server, store = MemoryProgressStore(earlier))

        assertEquals(1, server.posted.size)
        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, data_key))
        assertEquals(1, retired)
    }

    @Test
    fun a_reply_that_is_not_a_list_keeps_the_old_key() = runBlocking {
        val server = object : ResealApi {
            override suspend fun get(path: String): ApiReply = ApiReply(200, json_object("states" to JsonArray(emptyList())))
            override suspend fun post(path: String, body: JsonElement): ApiReply = ApiReply(404)
            override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(404)
        }

        val result = sweep(server)

        assertEquals(ResealRunStatus.INTERRUPTED, result.status)
        assertEquals(0, retired)
    }

    @Test
    fun a_rejected_row_is_counted_when_the_run_stops_right_after_it() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true)
        val store = MemoryProgressStore()

        val result = run_storage_reseal(
            view = ratchet_test_view(data_key),
            api = server,
            store = store,
            finish = { StorageRekeyFinish.DONE },
            sleep = {},
            is_cancelled = { server.posted.isNotEmpty() },
            steps = listOf(ratchet_states_step),
            extra_old_keys = listOf(legacy_key.copyOf()),
            sweep = true,
            tally = true,
            blocking = ::sweep_blocked_rows,
            owner_id = RATCHET_TEST_OWNER,
        )

        assertEquals(ResealRunStatus.INTERRUPTED, result.status)
        assertEquals(1, result.counts.rejected)
        assertEquals(1, result.counts.rejected_ratchet)
        assertEquals(0, store.snapshot()?.blocked)
    }
}
