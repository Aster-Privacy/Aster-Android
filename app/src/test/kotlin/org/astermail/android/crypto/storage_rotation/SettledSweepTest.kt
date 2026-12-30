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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettledSweepTest {

    private val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    private val data_key = ByteArray(32) { 7 }
    private val legacy_key = ByteArray(32) { (it + 40).toByte() }
    private val unknown_key = ByteArray(32) { (it + 90).toByte() }
    private var retired = 0
    private var now = 1_000_000L
    private val set_aside_keys = mutableListOf<String>()
    private var set_aside_works = true
    private val blocked_record = MemoryProgressStore()

    private suspend fun sweep(
        api: ResealApi,
        settled_sweep: ProgressStore,
        legacy_keys: List<ByteArray> = listOf(legacy_key.copyOf()),
        extra_old_keys: List<ByteArray> = emptyList(),
        steps: List<ResealStep> = listOf(ratchet_states_step),
        key_in_use: Boolean = true,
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
        blocked_sweep = blocked_record,
        key_in_use = key_in_use,
        set_aside = { keys ->
            if (set_aside_works) set_aside_keys.addAll(keys.map(::encode_b64))
            set_aside_works
        },
        now_ms = { now },
    )

    @Test
    fun a_second_run_within_a_day_does_no_work_and_keeps_reporting() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val settled = MemoryProgressStore()
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, sweep(server, settled).reason)
        val calls = server.calls.size

        now += BLOCKED_SWEEP_RETRY_MS - 1
        val second = sweep(server, settled)

        assertEquals(ResealRunStatus.NOT_NEEDED, second.status)
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, second.reason)
        assertEquals(calls, server.calls.size)
        assertEquals(0, retired)
    }

    @Test
    fun a_blocked_row_is_not_recorded_as_settled_and_is_tried_again_the_next_day() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true)
        val settled = MemoryProgressStore()

        val first = sweep(server, settled)

        assertEquals(1, first.counts.rejected)
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, first.reason)
        assertEquals(null, settled.snapshot())
        val calls = server.calls.size

        now += BLOCKED_SWEEP_RETRY_MS
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, sweep(server, settled).reason)

        assertTrue(server.calls.size > calls)
        assertEquals(0, retired)
    }

    @Test
    fun an_unreadable_row_keeps_the_old_key() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val settled = MemoryProgressStore()
        sweep(server, settled)

        now += WEEK_MS - 1
        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, sweep(server, settled).reason)

        assertEquals(0, retired)
        assertTrue(set_aside_keys.isEmpty())
    }

    @Test
    fun a_row_that_stops_opening_keeps_the_old_key() = runBlocking {
        val settled = MemoryProgressStore()
        sweep(RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true), settled)

        now += WEEK_MS
        sweep(RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true), settled)
        now += BLOCKED_SWEEP_RETRY_MS
        val later = sweep(RatchetRowServer(ratchet_sync_row(unknown_key)), settled)

        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, later.reason)
        assertEquals(0, retired)
        assertTrue(set_aside_keys.isEmpty())
    }

    @Test
    fun an_unreadable_row_keeps_the_old_key_however_long_it_stays() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val settled = MemoryProgressStore()
        sweep(server, settled)

        now += WEEK_MS * 8
        val last = sweep(server, settled)

        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, last.reason)
        assertTrue(set_aside_keys.isEmpty())
        assertEquals(0, retired)
        assertEquals(null, settled.snapshot())
    }

    @Test
    fun a_refused_row_the_old_key_opens_keeps_that_key_after_the_waiting_period() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true)
        val settled = MemoryProgressStore()
        sweep(server, settled)

        now += WEEK_MS * 4
        val last = sweep(server, settled)

        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, last.reason)
        assertEquals(0, retired)
        assertTrue(set_aside_keys.isEmpty())
        assertEquals(null, settled.snapshot())
        val calls = server.calls.size

        now += BLOCKED_SWEEP_RETRY_MS - 1
        assertEquals(ResealRunStatus.NOT_NEEDED, sweep(server, settled).status)
        assertEquals(calls, server.calls.size)
    }

    @Test
    fun the_old_key_is_not_retired_when_it_cannot_be_kept() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val settled = MemoryProgressStore()
        set_aside_works = false

        val last = sweep(server, settled)

        assertEquals(LEGACY_KEY_RETIRE_PENDING, last.reason)
        assertEquals(0, retired)
        assertEquals(null, settled.snapshot())
    }

    @Test
    fun a_retired_key_is_kept_in_the_vault_first() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))

        sweep(server, MemoryProgressStore())

        assertEquals(listOf(encode_b64(legacy_key)), set_aside_keys)
        assertEquals(1, retired)
    }

    private var other_runs = 0

    private fun other_rows(count: (StepCounts) -> Unit): List<ResealStep> = listOf(
        object : ResealStep {
            override val name: String = "other_rows"
            override suspend fun run(ctx: ResealContext): StepResult {
                other_runs += 1
                count(ctx.counts)
                return StepResult.DONE
            }
        },
        ratchet_states_step,
    )

    private val unreadable_only = other_rows { it.unreadable += 1 }

    @Test
    fun an_unreadable_row_of_another_step_keeps_the_key_and_waits_a_day() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val settled = MemoryProgressStore()

        val first = sweep(server, settled, steps = unreadable_only)

        assertEquals(ResealRunStatus.DONE, first.status)
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, first.reason)
        assertEquals(null, settled.snapshot())
        assertTrue(set_aside_keys.isEmpty())
        assertEquals(0, retired)
        val calls = server.calls.size
        val runs = other_runs

        now += BLOCKED_SWEEP_RETRY_MS - 1
        val second = sweep(server, settled, steps = unreadable_only)

        assertEquals(ResealRunStatus.NOT_NEEDED, second.status)
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, second.reason)
        assertEquals(calls, server.calls.size)
        assertEquals(runs, other_runs)

        now += 1
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, sweep(server, settled, steps = unreadable_only).reason)
        assertEquals(runs + 1, other_runs)
    }

    @Test
    fun an_unreadable_row_is_tried_at_once_when_the_keys_change() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val settled = MemoryProgressStore()
        sweep(server, settled, steps = unreadable_only)

        sweep(server, settled, extra_old_keys = listOf(unknown_key.copyOf()), steps = unreadable_only)
        assertEquals(2, other_runs)

        sweep(server, settled, legacy_keys = listOf(unknown_key.copyOf()), steps = unreadable_only)
        assertEquals(3, other_runs)
    }

    @Test
    fun an_unreadable_row_of_another_step_keeps_the_key_however_long_it_stays() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val settled = MemoryProgressStore()
        sweep(server, settled, steps = unreadable_only)

        now += WEEK_MS * 8
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, sweep(server, settled, steps = unreadable_only).reason)

        assertEquals(0, retired)
        assertTrue(set_aside_keys.isEmpty())
        assertEquals(null, settled.snapshot())
    }

    @Test
    fun an_unreadable_row_beside_an_unsettled_chat_is_never_recorded_as_settled() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(unknown_key))
        val settled = MemoryProgressStore()

        val result = sweep(server, settled, steps = unreadable_only, key_in_use = false)

        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, result.reason)
        assertEquals(null, settled.snapshot())
        assertEquals(0, retired)
    }

    @Test
    fun an_unreadable_row_beside_a_refused_row_is_retried_without_waiting() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val settled = MemoryProgressStore()
        val mixed = other_rows {
            it.unreadable += 1
            it.rejected += 1
        }

        val first = sweep(server, settled, steps = mixed)
        assertEquals(ResealRunStatus.INTERRUPTED, first.status)
        assertEquals(LEGACY_KEY_SWEEP_BLOCKED, first.reason)

        sweep(server, settled, steps = mixed)

        assertEquals(2, other_runs)
        assertEquals(0, retired)
    }

    @Test
    fun pending_key_ids_are_settled_beside_an_unreadable_row() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key))
        val result = sweep(server, MemoryProgressStore(), steps = unreadable_only)

        val settled_ids = settle_pending_ids(
            view = ratchet_test_view(data_key),
            pending_keys = listOf(unknown_key.copyOf()),
            reseal = result,
            attempts = MemoryProgressStore(),
        ) { ResealRunResult(ResealRunStatus.DONE, StepCounts()) }

        assertEquals(setOfNotNull(server_known_kek_id(unknown_key)), settled_ids)
        assertTrue(settled_ids.isNotEmpty())
    }

    @Test
    fun an_unreadable_row_does_not_raise_the_saved_chats_notice() {
        StorageKeyPendingNotice.reset()

        StorageKeyPendingNotice.observe_sweep(
            ResealRunResult(ResealRunStatus.DONE, StepCounts(), LEGACY_KEY_ROWS_UNREADABLE),
        )

        assertTrue(!StorageKeyPendingNotice.saved_chats_pending.value)
        StorageKeyPendingNotice.reset()
    }

    @Test
    fun an_unreadable_row_raises_the_saved_items_notice_once_for_each_key_set() {
        val shown = MemoryProgressStore()
        val unreadable = ResealRunResult(ResealRunStatus.DONE, StepCounts(), LEGACY_KEY_ROWS_UNREADABLE)
        fun raised(key_set: String): Boolean {
            StorageKeyPendingNotice.reset()
            StorageKeyPendingNotice.observe_sweep(unreadable, "user", key_set, items_shown = shown)
            val raised_now = StorageKeyPendingNotice.saved_items_pending.value
            if (raised_now) StorageKeyPendingNotice.consume_saved_items()
            return raised_now
        }

        assertTrue(raised("first"))
        assertTrue(!raised("first"))
        assertTrue(raised("second"))
        StorageKeyPendingNotice.reset()
    }

    @Test
    fun a_notice_that_was_never_shown_is_raised_again() {
        val chats = MemoryProgressStore()
        val items = MemoryProgressStore()
        val unsettled = ResealRunResult(ResealRunStatus.DONE, StepCounts(), LEGACY_KEY_ROWS_UNSETTLED)
        val unreadable = ResealRunResult(ResealRunStatus.DONE, StepCounts(), LEGACY_KEY_ROWS_UNREADABLE)

        repeat(2) {
            StorageKeyPendingNotice.reset()
            StorageKeyPendingNotice.observe_sweep(unreadable, "user", "keys", chats, items)
            StorageKeyPendingNotice.observe_sweep(unsettled, "user", "keys", chats, items)
            assertTrue(StorageKeyPendingNotice.saved_chats_pending.value)
            assertTrue(StorageKeyPendingNotice.saved_items_pending.value)
        }
        StorageKeyPendingNotice.reset()
    }

    @Test
    fun a_refused_row_raises_the_saved_items_notice_after_a_day() {
        StorageKeyPendingNotice.reset()
        val shown = MemoryProgressStore()
        val blocked = ResealRunResult(ResealRunStatus.INTERRUPTED, StepCounts(), LEGACY_KEY_SWEEP_BLOCKED)
        fun raised(at: Long): Boolean {
            StorageKeyPendingNotice.observe_sweep(blocked, "user", "keys", items_shown = shown, now_ms = at)
            return StorageKeyPendingNotice.saved_items_pending.value
        }

        assertTrue(!raised(now))
        assertTrue(!raised(now + BLOCKED_SWEEP_RETRY_MS - 1))
        assertTrue(raised(now + BLOCKED_SWEEP_RETRY_MS))
        StorageKeyPendingNotice.reset()
    }

    @Test
    fun a_refused_row_is_not_recorded_as_settled_after_the_key_is_retired() = runBlocking {
        val server = RatchetRowServer(ratchet_sync_row(legacy_key), always_reject = true)
        val settled = MemoryProgressStore()

        val result = sweep(server, settled, key_in_use = false)

        assertEquals(LEGACY_KEY_ROWS_UNSETTLED, result.reason)
        assertEquals(null, settled.snapshot())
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
        assertEquals(
            LEGACY_KEY_ROWS_UNSETTLED,
            sweep(server, settled, legacy_keys = repeat_keys, key_in_use = false).reason,
        )

        val later = repeat_sweep_keys(store, settled)
        assertEquals(repeat_keys.map(::encode_b64), later.map(::encode_b64))
        sweep(
            server,
            settled,
            legacy_keys = later,
            extra_old_keys = listOf(unknown_key.copyOf()),
            key_in_use = false,
        )

        assertEquals(ratchet_test_state(), open_ratchet_sync_row(server.row, data_key))
        assertTrue(repeat_sweep_keys(store, settled).isEmpty())
    }

    @Test
    fun a_vault_write_keeps_set_aside_keys_from_both_sides() {
        fun vault(value: String) = JSONObject().put(
            SET_ASIDE_STORAGE_KEKS_FIELD,
            JSONArray().put(JSONObject().put("k", value)),
        )

        val merged = preserve_vault_fields(vault("server_key"), vault("next_key"), LocalStorageKeys.NONE, false, "now")

        val entries = merged.getJSONArray(SET_ASIDE_STORAGE_KEKS_FIELD)
        assertEquals(
            listOf("next_key", "server_key"),
            (0 until entries.length()).map { entries.getJSONObject(it).getString("k") },
        )
    }

    @Test
    fun the_saved_chats_notice_is_raised_once_and_cleared_on_reset() {
        StorageKeyPendingNotice.reset()
        val unsettled = ResealRunResult(ResealRunStatus.DONE, StepCounts(), LEGACY_KEY_ROWS_UNSETTLED)

        StorageKeyPendingNotice.observe_sweep(unsettled)
        assertTrue(StorageKeyPendingNotice.saved_chats_pending.value)
        StorageKeyPendingNotice.consume_saved_chats()
        StorageKeyPendingNotice.observe_sweep(unsettled)
        assertTrue(!StorageKeyPendingNotice.saved_chats_pending.value)

        StorageKeyPendingNotice.reset()
        StorageKeyPendingNotice.observe_sweep(unsettled)
        assertTrue(StorageKeyPendingNotice.saved_chats_pending.value)
        StorageKeyPendingNotice.reset()
    }

    @Test
    fun the_saved_chats_notice_is_shown_once_for_each_key_set() {
        val shown = MemoryProgressStore()
        val unsettled = ResealRunResult(ResealRunStatus.DONE, StepCounts(), LEGACY_KEY_ROWS_UNSETTLED)
        fun raised(key_set: String): Boolean {
            StorageKeyPendingNotice.reset()
            StorageKeyPendingNotice.observe_sweep(unsettled, "user", key_set, shown)
            val raised_now = StorageKeyPendingNotice.saved_chats_pending.value
            if (raised_now) StorageKeyPendingNotice.consume_saved_chats()
            return raised_now
        }

        assertTrue(raised("first"))
        assertTrue(!raised("first"))
        assertTrue(raised("second"))
        StorageKeyPendingNotice.reset()
    }
}
