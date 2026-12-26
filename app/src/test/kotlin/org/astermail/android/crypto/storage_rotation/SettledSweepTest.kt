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
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettledSweepTest {

    private val data_key = ByteArray(32) { 7 }
    private val legacy_key = ByteArray(32) { (it + 40).toByte() }
    private val unknown_key = ByteArray(32) { (it + 90).toByte() }
    private var retired = 0

    private suspend fun sweep(
        api: ResealApi,
        settled_sweep: ProgressStore,
        legacy_keys: List<ByteArray> = listOf(legacy_key.copyOf()),
        extra_old_keys: List<ByteArray> = emptyList(),
        steps: List<ResealStep> = listOf(ratchet_states_step),
    ): ResealRunResult = run_legacy_key_sweep(
        view = ratchet_test_view(data_key),
        api = api,
        store = MemoryProgressStore(),
        held_moves = MemoryProgressStore(),
        legacy_keys = legacy_keys,
        extra_old_keys = extra_old_keys,
        retire = {
            retired += 1
            true
        },
        sleep = {},
        steps = steps,
        owner_id = RATCHET_TEST_OWNER,
        settled_sweep = settled_sweep,
    )

    @Test
    fun a_second_run_does_no_work() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val settled = MemoryProgressStore()
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, sweep(server, settled).reason)
        val calls = server.calls.size

        val second = sweep(server, settled)

        assertEquals(ResealRunStatus.NOT_NEEDED, second.status)
        assertEquals(calls, server.calls.size)
        assertEquals(0, retired)
    }

    @Test
    fun a_newly_found_key_settles_the_row_and_retires_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val settled = MemoryProgressStore()
        sweep(server, settled)

        val second = sweep(server, settled, extra_old_keys = listOf(unknown_key.copyOf()))

        assertEquals(ResealRunStatus.DONE, second.status)
        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, data_key))
        assertEquals(1, retired)
    }

    @Test
    fun a_conflicted_run_is_not_recorded_as_settled() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_conflict = true)
        val settled = MemoryProgressStore()

        sweep(server, settled)

        assertEquals(null, settled.snapshot())
        assertEquals(0, retired)
    }

    @Test
    fun a_rejected_row_settles_without_retiring_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true)
        val settled = MemoryProgressStore()

        val first = sweep(server, settled)

        assertEquals(1, first.counts.rejected)
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, first.reason)
        assertNotNull(settled.snapshot())
        assertEquals(0, retired)
        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, legacy_key))
        val calls = server.calls.size

        assertEquals(ResealRunStatus.NOT_NEEDED, sweep(server, settled).status)
        assertEquals(calls, server.calls.size)
        assertEquals(0, retired)
    }

    @Test
    fun a_rejected_row_of_another_step_still_blocks_the_sweep() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true)
        val settled = MemoryProgressStore()
        val rejecting_step = object : ResealStep {
            override val name: String = "other_rows"
            override suspend fun run(ctx: ResealContext): StepResult {
                ctx.counts.rejected += 1
                return StepResult.DONE
            }
        }

        val result = sweep(server, settled, steps = listOf(rejecting_step, ratchet_states_step))

        assertEquals(LEGACY_KEY_SWEEP_BLOCKED, result.reason)
        assertEquals(null, settled.snapshot())
        assertEquals(0, retired)
    }

    @Test
    fun an_account_retired_by_an_earlier_version_runs_again_once() = runBlocking {
        val store = SessionKeyStore(null)
        store.put_passphrase("correct horse battery staple".toByteArray(Charsets.UTF_8))
        store.put_data_kek(data_key.copyOf())
        val swept = StorageWriteKey.sweep_keys(store)!!
        assertTrue(StorageWriteKey.retire_legacy_keys(store, swept))
        assertTrue(StorageWriteKey.sweep_keys(store)!!.isEmpty())
        val settled = MemoryProgressStore()

        val repeat_keys = repeat_sweep_keys(store, settled)
        assertEquals(swept.map(::encode_b64), repeat_keys.map(::encode_b64))
        val server = RatchetRowServer(ratchet_sync_row(repeat_keys.first()))
        val result = sweep(server, settled, legacy_keys = repeat_keys)

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, data_key))
        assertNotNull(settled.snapshot())
        assertTrue(repeat_sweep_keys(store, settled).isEmpty())
        assertTrue(store.legacy_storage_keys_retired())
    }

    @Test
    fun an_unsettled_row_still_runs_again_after_the_key_is_retired() = runBlocking {
        val store = SessionKeyStore(null)
        store.put_passphrase("correct horse battery staple".toByteArray(Charsets.UTF_8))
        store.put_data_kek(data_key.copyOf())
        assertTrue(StorageWriteKey.retire_legacy_keys(store, StorageWriteKey.sweep_keys(store)!!))
        val settled = MemoryProgressStore()
        val repeat_keys = repeat_sweep_keys(store, settled)
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, sweep(server, settled, legacy_keys = repeat_keys).reason)

        val later = repeat_sweep_keys(store, settled)
        assertEquals(repeat_keys.map(::encode_b64), later.map(::encode_b64))
        sweep(server, settled, legacy_keys = later, extra_old_keys = listOf(unknown_key.copyOf()))

        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, data_key))
        assertTrue(repeat_sweep_keys(store, settled).isEmpty())
    }
}
