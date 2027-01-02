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

package org.astermail.android.mail

import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.auth.CodeRestoreResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedDataTest {
    private class MemorySightings : LockedItemSightings {
        val items = mutableMapOf<String, MutableSet<String>>()
        override fun count(account_id: String): Int = items[account_id]?.size ?: 0
        override fun note(account_id: String, item_id: String) {
            items.getOrPut(account_id) { mutableSetOf() }.add(item_id)
        }
        override fun opened(account_id: String, item_id: String) {
            items[account_id]?.remove(item_id)
        }
        override fun clear(account_id: String) {
            items.remove(account_id)
        }
    }

    private class MemoryCounts(initial: Map<String, Int> = emptyMap()) : LockedSentMailCounts {
        val values = initial.toMutableMap()
        override fun read(account_id: String): Int = values[account_id] ?: 0
        override fun write(account_id: String, count: Int) {
            values[account_id] = count
        }
    }

    private class Calls {
        var restore = 0
        var conversion = 0
        var reseal = 0
        var changed = 0
        var code_restore = 0
        var repair = 0
        var reseal_old: String? = null
        var imported_reseal = 0
        var imported_forgotten = 0
    }

    private fun service(
        calls: Calls = Calls(),
        counts: LockedSentMailCounts = MemoryCounts(),
        ids: List<String>? = emptyList(),
        current: String? = "current pass",
        restore: suspend (String) -> Int = { 0 },
        no_room: Boolean = false,
        conversion: suspend (String, String) -> AccountDataConversionSummary? = { _, _ -> null },
        reseal: SentMailResealSummary = SentMailResealSummary(),
        restore_with_code: suspend (String) -> CodeRestoreResult = { CodeRestoreResult() },
        pgp_locked: Boolean = false,
        repair: suspend (String) -> Int = { 0 },
        imported_locked: suspend (String) -> Boolean? = { false },
        imported_reseal: SentMailResealSummary = SentMailResealSummary(),
        sightings: LockedItemSightings = NoLockedItemSightings,
    ) = LockedDataService(
        list_inactive_key_set_ids = { ids },
        locked_counts = counts,
        current_passphrase = { current?.toByteArray(Charsets.UTF_8) },
        restore_inactive_key_sets = {
            calls.restore++
            CodeRestoreResult(restored = restore(it), no_room = no_room)
        },
        recover_with_conversion = { account_id, password ->
            calls.conversion++
            conversion(account_id, password)
        },
        reseal_sent_mail = { old, _ ->
            calls.reseal++
            calls.reseal_old = String(old, Charsets.UTF_8)
            reseal
        },
        on_changed = { calls.changed++ },
        restore_inactive_key_sets_with_code = {
            calls.code_restore++
            restore_with_code(it)
        },
        vault_pgp_keys_locked = { pgp_locked },
        repair_vault_pgp_keys = {
            calls.repair++
            repair(it)
        },
        imported_attachments_locked = imported_locked,
        forget_imported_probe = { calls.imported_forgotten++ },
        reseal_imported_attachments = { _, _ ->
            calls.imported_reseal++
            imported_reseal
        },
        sightings = sightings,
    )

    @Test
    fun signature_sorts_ids_and_drops_empty_ones() {
        assertEquals("a,b,c|", locked_data_signature(listOf("c", "", "a", "b"), 0))
    }

    @Test
    fun signature_marks_locked_sent_mail() {
        assertEquals("a|sent", locked_data_signature(listOf("a"), 3))
        assertEquals("|sent", locked_data_signature(emptyList(), 1))
        assertEquals("|", locked_data_signature(emptyList(), 0))
    }

    @Test
    fun status_counts_sets_and_clamps_negative_sent_mail() {
        val status = locked_data_status(listOf("b", "", "a"), -4)

        assertEquals(2, status.inactive_key_sets)
        assertEquals(0, status.locked_sent_mail)
        assertEquals("a,b|", status.signature)
    }

    @Test
    fun has_locked_data_needs_a_set_or_locked_sent_mail() {
        assertFalse(has_locked_data(null))
        assertFalse(has_locked_data(locked_data_status(emptyList(), 0)))
        assertTrue(has_locked_data(locked_data_status(listOf("a"), 0)))
        assertTrue(has_locked_data(locked_data_status(emptyList(), 2)))
    }

    @Test
    fun banner_shows_only_when_unlocked_loaded_locked_and_not_dismissed() {
        val status = locked_data_status(listOf("a"), 1)

        assertTrue(should_show_locked_data_banner(status, true, true, ""))
        assertFalse(should_show_locked_data_banner(status, false, true, ""))
        assertFalse(should_show_locked_data_banner(status, true, false, ""))
        assertFalse(should_show_locked_data_banner(null, true, true, ""))
        assertFalse(should_show_locked_data_banner(locked_data_status(emptyList(), 0), true, true, ""))
        assertFalse(should_show_locked_data_banner(status, true, true, "a|sent"))
    }

    @Test
    fun banner_returns_when_new_locked_data_changes_the_signature() {
        val status = locked_data_status(listOf("a", "b"), 1)

        assertTrue(should_show_locked_data_banner(status, true, true, "a|sent"))
    }

    @Test
    fun outcome_maps_any_recovery_to_success() {
        assertEquals(
            LockedDataRecoveryOutcome.SUCCESS,
            locked_data_recovery_outcome(LockedDataRecovery(restored_key_sets = 1, failed = true)),
        )
        assertEquals(
            LockedDataRecoveryOutcome.SUCCESS,
            locked_data_recovery_outcome(LockedDataRecovery(recovered_sent_mail = 2)),
        )
        assertEquals(LockedDataRecoveryOutcome.FAILED, locked_data_recovery_outcome(LockedDataRecovery(failed = true)))
        assertEquals(LockedDataRecoveryOutcome.NO_MATCH, locked_data_recovery_outcome(LockedDataRecovery()))
    }

    @Test
    fun status_reads_server_sets_and_the_local_count() = runTest {
        val status = service(ids = listOf("b", "a"), counts = MemoryCounts(mapOf("acct" to 4))).status("acct")

        assertEquals(LockedDataStatus(2, 4, "a,b|sent"), status)
    }

    @Test
    fun status_is_unknown_when_the_server_call_fails() = runTest {
        assertNull(service(ids = null).status("acct"))
        assertNull(service().status(""))
    }

    @Test
    fun the_current_password_recovers_no_sent_mail() = runTest {
        val calls = Calls()

        val result = service(calls = calls).recover_locked_data("acct", "current pass")

        assertEquals(LockedDataRecovery(0, 0, false), result)
        assertEquals(1, calls.restore)
        assertEquals(0, calls.conversion)
        assertEquals(0, calls.reseal)
        assertEquals(1, calls.changed)
    }

    @Test
    fun sent_mail_still_recovers_when_the_key_restore_throws() = runTest {
        val calls = Calls()

        val result = service(
            calls = calls,
            restore = { error("network") },
            conversion = { _, _ -> AccountDataConversionSummary(converted = 5) },
        ).recover_locked_data("acct", "old pass")

        assertEquals(LockedDataRecovery(0, 5, true), result)
        assertEquals(1, calls.conversion)
        assertEquals(LockedDataRecoveryOutcome.SUCCESS, locked_data_recovery_outcome(result))
    }

    @Test
    fun conversion_failures_are_reported() = runTest {
        val result = service(
            restore = { 2 },
            conversion = { _, _ -> AccountDataConversionSummary(converted = 1, failed = 1) },
        ).recover_locked_data("acct", "old pass")

        assertEquals(LockedDataRecovery(2, 1, true), result)
    }

    @Test
    fun falls_back_to_the_reseal_and_stores_what_is_still_locked() = runTest {
        val calls = Calls()
        val counts = MemoryCounts(mapOf("acct" to 9))

        val result = service(
            calls = calls,
            counts = counts,
            reseal = SentMailResealSummary(checked = 9, rewritten = 7, unreadable = 2),
        ).recover_locked_data("acct", "old pass")

        assertEquals(LockedDataRecovery(0, 7, false), result)
        assertEquals(1, calls.reseal)
        assertEquals("old pass", calls.reseal_old)
        assertEquals(2, counts.read("acct"))
    }

    @Test
    fun a_reseal_that_could_not_check_everything_keeps_the_earlier_count() = runTest {
        val counts = MemoryCounts(mapOf("acct" to 3))
        suspend fun recover(reseal: SentMailResealSummary) =
            service(counts = counts, reseal = reseal).recover_locked_data("acct", "old pass")

        recover(SentMailResealSummary(checked = 2, unreadable = 1, failed = 1))
        assertEquals(3, counts.read("acct"))
        recover(SentMailResealSummary(checked = 6, unreadable = 5, failed = 1))
        assertEquals(5, counts.read("acct"))
        recover(SentMailResealSummary(checked = 6))
        assertEquals(0, counts.read("acct"))
    }

    @Test
    fun a_missing_session_passphrase_is_a_failure() = runTest {
        val calls = Calls()

        val result = service(calls = calls, current = null, restore = { 1 }).recover_locked_data("acct", "old pass")

        assertEquals(LockedDataRecovery(1, 0, true), result)
        assertEquals(0, calls.conversion)
        assertEquals(0, calls.reseal)
    }

    @Test
    fun a_wrong_password_is_no_match() = runTest {
        val result = service(
            conversion = { _, _ -> AccountDataConversionSummary(checked = 3, unreadable = 3) },
        ).recover_locked_data("acct", "wrong pass")

        assertEquals(LockedDataRecoveryOutcome.NO_MATCH, locked_data_recovery_outcome(result))
    }

    @Test
    fun an_empty_password_does_nothing() = runTest {
        val calls = Calls()

        assertEquals(LockedDataRecovery(), service(calls = calls).recover_locked_data("acct", ""))
        assertEquals(0, calls.restore)
        assertEquals(0, calls.changed)
    }

    @Test
    fun a_code_that_restores_every_set_is_a_success() = runTest {
        val calls = Calls()
        var seen = ""

        val result = service(
            calls = calls,
            restore_with_code = {
                seen = it
                CodeRestoreResult(restored = 2)
            },
        ).recover_locked_data_with_code("acct", "ASTER-AAAA-BBBB-CCCC-DDDD")

        assertEquals(LockedDataRecovery(restored_key_sets = 2), result)
        assertEquals("ASTER-AAAA-BBBB-CCCC-DDDD", seen)
        assertEquals(1, calls.code_restore)
        assertEquals(0, calls.restore)
        assertEquals(0, calls.conversion)
        assertEquals(1, calls.changed)
        assertEquals(LockedDataRecoveryOutcome.SUCCESS, locked_data_code_recovery_outcome(result))
    }

    @Test
    fun a_restore_without_room_for_every_key_says_so() = runTest {
        val with_password = service(restore = { 1 }, no_room = true).recover_locked_data("acct", "old pass")
        val with_code = service(
            restore_with_code = { CodeRestoreResult(restored = 1, incomplete = 1, no_room = true) },
        ).recover_locked_data_with_code("acct", "code")

        assertEquals(LockedDataRecoveryOutcome.NO_ROOM, locked_data_recovery_outcome(with_password))
        assertEquals(LockedDataRecoveryOutcome.NO_ROOM, locked_data_code_recovery_outcome(with_code))
    }

    @Test
    fun a_code_that_restores_part_of_a_set_is_partial() = runTest {
        val result = service(
            restore_with_code = { CodeRestoreResult(restored = 2, incomplete = 1) },
        ).recover_locked_data_with_code("acct", "code")

        assertEquals(LockedDataRecovery(restored_key_sets = 2, incomplete = 1), result)
        assertEquals(LockedDataRecoveryOutcome.PARTIAL, locked_data_code_recovery_outcome(result))
    }

    @Test
    fun a_code_restore_that_cannot_be_saved_is_a_failure() = runTest {
        val result = service(
            restore_with_code = { CodeRestoreResult(restored = 0, incomplete = 1) },
        ).recover_locked_data_with_code("acct", "code")

        assertTrue(result.failed)
        assertEquals(LockedDataRecoveryOutcome.FAILED, locked_data_code_recovery_outcome(result))
    }

    @Test
    fun a_code_that_matches_nothing_is_a_code_no_match() = runTest {
        val calls = Calls()

        val result = service(calls = calls).recover_locked_data_with_code("acct", "code")

        assertEquals(LockedDataRecovery(), result)
        assertEquals(1, calls.changed)
        assertEquals(LockedDataRecoveryOutcome.CODE_NO_MATCH, locked_data_code_recovery_outcome(result))
        assertEquals(LockedDataRecoveryOutcome.NO_MATCH, locked_data_recovery_outcome(result))
    }

    @Test
    fun too_many_code_attempts_are_reported_as_rate_limited() = runTest {
        val result = service(
            restore_with_code = { throw ApiError.RateLimited() },
        ).recover_locked_data_with_code("acct", "code")

        assertTrue(result.rate_limited)
        assertFalse(result.failed)
        assertEquals(LockedDataRecoveryOutcome.RATE_LIMITED, locked_data_code_recovery_outcome(result))
    }

    @Test
    fun a_code_restore_that_throws_is_a_failure() = runTest {
        val calls = Calls()

        val result = service(
            calls = calls,
            restore_with_code = { error("network") },
        ).recover_locked_data_with_code("acct", "code")

        assertEquals(LockedDataRecovery(failed = true), result)
        assertEquals(1, calls.changed)
        assertEquals(LockedDataRecoveryOutcome.FAILED, locked_data_code_recovery_outcome(result))
    }

    @Test
    fun a_blank_code_does_nothing() = runTest {
        val calls = Calls()

        assertEquals(LockedDataRecovery(), service(calls = calls).recover_locked_data_with_code("acct", "  "))
        assertEquals(LockedDataRecovery(), service(calls = calls).recover_locked_data_with_code("", "code"))
        assertEquals(0, calls.code_restore)
        assertEquals(0, calls.changed)
    }

    @Test
    fun rate_limiting_outranks_every_other_outcome() {
        assertEquals(
            LockedDataRecoveryOutcome.RATE_LIMITED,
            locked_data_recovery_outcome(
                LockedDataRecovery(restored_key_sets = 1, failed = true, incomplete = 1, rate_limited = true),
            ),
        )
    }

    @Test
    fun a_partial_restore_outranks_a_failure() {
        assertEquals(
            LockedDataRecoveryOutcome.PARTIAL,
            locked_data_recovery_outcome(LockedDataRecovery(restored_key_sets = 1, failed = true, incomplete = 2)),
        )
    }

    @Test
    fun message_is_locked_by_reset_only_when_sealed_to_missing_keys_and_archived_keys_exist() {
        val archived = locked_data_status(listOf("set_1"), 0)
        assertTrue(message_locked_by_reset(true, archived))
        assertFalse(message_locked_by_reset(false, archived))
        assertFalse(message_locked_by_reset(true, locked_data_status(emptyList(), 3)))
        assertFalse(message_locked_by_reset(true, null))
    }

    @Test
    fun locked_pgp_keys_alone_count_as_locked_data_and_change_the_signature() {
        val status = locked_data_status(emptyList(), 0, locked_pgp_keys = true)

        assertTrue(has_locked_data(status))
        assertEquals("||keys", status.signature)
        assertTrue(should_show_locked_data_banner(status, true, true, "|"))
    }

    @Test
    fun status_reports_locked_pgp_keys_even_when_the_key_set_list_fails() = runTest {
        val status = service(ids = null, pgp_locked = true).status("acct")

        assertTrue(status!!.locked_pgp_keys)
        assertNull(service(ids = null).status("acct"))
    }

    @Test
    fun recovery_repairs_stranded_pgp_keys_and_reports_success() = runTest {
        val calls = Calls()
        val result = service(calls = calls, pgp_locked = true, repair = { if (it == "old pass") 2 else 0 })
            .recover_locked_data("acct", "old pass")

        assertEquals(1, calls.repair)
        assertEquals(1, calls.restore)
        assertEquals(2, result.restored_key_sets)
        assertFalse(result.failed)
        assertEquals(LockedDataRecoveryOutcome.SUCCESS, locked_data_recovery_outcome(result))
    }

    @Test
    fun a_failing_repair_still_runs_the_other_recovery_steps() = runTest {
        val calls = Calls()
        val result = service(calls = calls, restore = { 1 }, repair = { error("boom") })
            .recover_locked_data("acct", "old pass")

        assertEquals(1, calls.restore)
        assertEquals(1, result.restored_key_sets)
        assertTrue(result.failed)
    }

    @Test
    fun locked_imported_attachments_alone_show_the_settings_recover_data_row() {
        val status = locked_data_status(emptyList(), 0, locked_imported_attachments = true)

        assertTrue(has_locked_data(status))
        assertEquals("||imported", status.signature)
        assertTrue(should_show_recover_data_row(status, vault_unlocked = true))
        assertFalse(should_show_recover_data_row(status, vault_unlocked = false))
        assertFalse(should_show_recover_data_row(locked_data_status(emptyList(), 0), vault_unlocked = true))
        assertTrue(should_show_locked_data_banner(status, true, true, "|"))
    }

    @Test
    fun status_reports_locked_imported_attachments_even_when_the_key_set_list_fails() = runTest {
        val status = service(ids = null, imported_locked = { it == "acct" }).status("acct")

        assertTrue(status!!.locked_imported_attachments)
        assertFalse(service().status("acct")!!.locked_imported_attachments)
    }

    @Test
    fun recovery_reseals_imported_attachments_the_conversion_left_locked() = runTest {
        val calls = Calls()

        val result = service(
            calls = calls,
            conversion = { _, _ -> AccountDataConversionSummary(converted = 2) },
            imported_locked = { true },
            imported_reseal = SentMailResealSummary(rewritten = 40),
        ).recover_locked_data("acct", "old pass")

        assertEquals(LockedDataRecovery(0, 42, false), result)
        assertEquals(1, calls.imported_reseal)
        assertTrue(calls.imported_forgotten >= 2)
        assertEquals(LockedDataRecoveryOutcome.SUCCESS, locked_data_recovery_outcome(result))
    }

    @Test
    fun recovery_skips_the_imported_reseal_when_nothing_is_locked() = runTest {
        val calls = Calls()

        service(
            calls = calls,
            conversion = { _, _ -> AccountDataConversionSummary(converted = 2) },
        ).recover_locked_data("acct", "old pass")

        assertEquals(0, calls.imported_reseal)
    }

    @Test
    fun a_locked_imported_message_seen_on_this_device_shows_the_settings_recover_data_row() = runTest {
        val sightings = MemorySightings()
        sightings.note("acct", locked_message_sighting_id("imported-1"))

        val status = service(ids = null, sightings = sightings).status("acct")

        assertEquals(1, status!!.locked_items)
        assertEquals("||seen", status.signature)
        assertTrue(should_show_recover_data_row(status, vault_unlocked = true))
        assertNull(service(ids = null).status("acct"))
    }

    @Test
    fun an_unreadable_item_alone_does_not_show_the_inbox_banner() {
        val status = locked_data_status(emptyList(), 0, locked_items = 1)

        assertTrue(should_show_recover_data_row(status, vault_unlocked = true))
        assertFalse(should_show_locked_data_banner(status, true, true, ""))
        assertTrue(should_show_locked_data_banner(locked_data_status(listOf("set_1"), 0, locked_items = 1), true, true, ""))
    }

    @Test
    fun only_messages_sealed_to_missing_keys_are_noted_as_locked() {
        assertTrue(should_note_locked_message(is_undecryptable = true, is_sealed_to_missing_keys = true))
        assertFalse(should_note_locked_message(is_undecryptable = true, is_sealed_to_missing_keys = false))
        assertFalse(should_note_locked_message(is_undecryptable = false, is_sealed_to_missing_keys = true))
    }

    @Test
    fun opening_the_item_later_hides_the_row_again() = runTest {
        val sightings = MemorySightings()
        sightings.note("acct", locked_attachment_sighting_id("att-1"))
        sightings.opened("acct", locked_attachment_sighting_id("att-1"))

        assertFalse(has_locked_data(service(sightings = sightings).status("acct")))
    }

    @Test
    fun recovery_that_restores_keys_forgets_items_seen_on_this_device() = runTest {
        val sightings = MemorySightings()
        sightings.note("acct", locked_message_sighting_id("imported-1"))

        service(sightings = sightings).recover_locked_data("acct", "old pass")
        assertEquals(1, sightings.count("acct"))

        service(restore = { 1 }, sightings = sightings).recover_locked_data("acct", "old pass")
        assertEquals(0, sightings.count("acct"))
    }

    @Test
    fun sightings_expire_after_thirty_days_and_skip_unreadable_entries() {
        val now = LOCKED_ITEM_SIGHTING_TTL_MS * 2
        val fresh = fresh_locked_item_sightings(
            setOf("message:a@${now - 1000}", "message:b@${now - LOCKED_ITEM_SIGHTING_TTL_MS}", "broken", "message:c@x"),
            now,
        )

        assertEquals(setOf("message:a"), fresh.keys)
    }

    @Test
    fun sightings_keep_the_newest_entries_up_to_the_cap() {
        var sightings = emptyMap<String, Long>()
        for (index in 0 until MAX_LOCKED_ITEM_SIGHTINGS + 5) {
            sightings = with_locked_item_sighting(sightings, "message:$index", index.toLong())
        }

        assertEquals(MAX_LOCKED_ITEM_SIGHTINGS, sightings.size)
        assertFalse(sightings.containsKey("message:0"))
        assertTrue(sightings.containsKey("message:${MAX_LOCKED_ITEM_SIGHTINGS + 4}"))
        assertTrue(with_locked_item_sighting(sightings, "", 0L) === sightings)
    }

    @Test
    fun imported_probe_finds_a_locked_row_past_the_first_page() = runTest {
        val pages = mapOf<String?, ImportedProbePage<Boolean>>(
            null to ImportedProbePage(List(100) { false }, "page-2"),
            "page-2" to ImportedProbePage(listOf(false, true), null),
        )

        assertEquals(true, any_imported_row_locked(fetch_page = { pages.getValue(it) }, is_locked = { it }))
    }

    @Test
    fun imported_probe_stops_after_the_row_limit_and_on_errors() = runTest {
        var fetched = 0
        val endless = any_imported_row_locked(
            fetch_page = { after ->
                fetched++
                ImportedProbePage(List(100) { false }, (after?.toInt() ?: 0).plus(1).toString())
            },
            is_locked = { it },
        )

        assertEquals(false, endless)
        assertEquals(IMPORTED_PROBE_MAX_ROWS / 100, fetched)
        assertNull(any_imported_row_locked<Boolean>(fetch_page = { error("offline") }, is_locked = { it }))
    }

    @Test
    fun unknown_imported_status_is_not_shown_as_locked() = runTest {
        assertFalse(service(imported_locked = { null }).status("account-1")!!.locked_imported_attachments)
        assertTrue(service(imported_locked = { true }).status("account-1")!!.locked_imported_attachments)
    }
}
