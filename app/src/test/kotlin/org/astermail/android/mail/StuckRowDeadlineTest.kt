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
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StuckRowDeadlineTest {

    private val loading = "Loading..."
    private val unavailable = "Message unavailable"
    private val encrypted = "Encrypted"
    private val failed_title = "Message couldn't be decrypted"

    private fun row(
        id: String,
        sender_name: String = "Lena",
        subject: String = "Quarterly report",
        missing: Boolean = false,
        settling: Boolean = false,
    ) = InboxItem(
        id = id,
        thread_token = "t-$id",
        thread_message_count = 1,
        sender_name = sender_name,
        sender_email = if (missing || settling) "" else "lena@example.com",
        subject = subject,
        preview = "",
        timestamp = "2026-02-08T00:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = id, item_type = "received", metadata = MailItemMetadata()),
        is_undecryptable = settling,
        is_decrypt_pending = missing || settling,
        is_envelope_missing = missing,
        is_envelope_settling = settling,
    )

    private fun settling_row(id: String) = row(id, sender_name = loading, subject = loading, settling = true)

    private fun missing_row(id: String) = row(id, sender_name = loading, subject = loading, missing = true)

    private fun step(items: List<InboxItem>, deadlines: StuckRowDeadlines, now: Long) =
        settle_stuck_row_labels(items, deadlines, now, encrypted, unavailable)

    @Test
    fun a_pending_row_gives_up_on_time_while_new_pending_rows_keep_arriving() {
        val deadlines = StuckRowDeadlines()
        var items = listOf(settling_row("stuck"))
        var now = 0L
        repeat(6) { round ->
            items = step(items + settling_row("new_$round"), deadlines, now)
            now += 10_000L
        }
        val by_id = items.associateBy { it.id }
        assertEquals(unavailable, by_id.getValue("stuck").subject)
        assertEquals(encrypted, by_id.getValue("stuck").sender_name)
        assertEquals(loading, by_id.getValue("new_5").subject)
    }

    @Test
    fun a_row_rebuilt_as_loading_after_it_gave_up_shows_unavailable_at_once() {
        val deadlines = StuckRowDeadlines()
        step(listOf(settling_row("a")), deadlines, 0L)
        assertEquals(unavailable, step(listOf(settling_row("a")), deadlines, stuck_row_give_up_ms).single().subject)
        val reloaded = step(listOf(settling_row("a")), deadlines, stuck_row_give_up_ms + 500L).single()
        assertEquals(unavailable, reloaded.subject)
        assertTrue(is_envelope_pending_row(reloaded))
    }

    @Test
    fun a_missing_envelope_row_and_a_cached_failure_row_both_give_up() {
        val cached = folder_cache_mark_placeholders(
            listOf(row("cached", sender_name = encrypted, subject = failed_title)),
            placeholder_sender = encrypted,
            placeholder_subject = failed_title,
            loading_text = loading,
        )
        val deadlines = StuckRowDeadlines()
        val items = cached + missing_row("missing") + row("ok")
        assertEquals(items, step(items, deadlines, 0L))
        val later = step(items, deadlines, stuck_row_give_up_ms).associateBy { it.id }
        assertEquals(unavailable, later.getValue("cached").subject)
        assertEquals(unavailable, later.getValue("missing").subject)
        assertEquals("Quarterly report", later.getValue("ok").subject)
    }

    @Test
    fun a_row_that_settles_is_forgotten_so_a_later_pending_spell_waits_again() {
        val deadlines = StuckRowDeadlines()
        step(listOf(settling_row("a")), deadlines, 0L)
        step(listOf(row("a")), deadlines, 20_000L)
        assertEquals(loading, step(listOf(settling_row("a")), deadlines, 60_000L).single().subject)
        assertEquals(unavailable, step(listOf(settling_row("a")), deadlines, 60_000L + stuck_row_give_up_ms).single().subject)
    }

    @Test
    fun a_row_that_gave_up_still_shows_the_message_when_it_finally_settles() {
        val deadlines = StuckRowDeadlines()
        step(listOf(settling_row("a")), deadlines, 0L)
        val gave_up = step(listOf(settling_row("a")), deadlines, stuck_row_give_up_ms)
        val settled = step(replace_settled_items(gave_up, mapOf("a" to row("a"))), deadlines, stuck_row_give_up_ms + 1L)
        assertEquals("Lena", settled.single().sender_name)
        assertEquals(loading, step(listOf(settling_row("a")), deadlines, stuck_row_give_up_ms + 2L).single().subject)
    }

    @Test
    fun the_next_deadline_counts_down_and_stops_once_every_row_gave_up() {
        val deadlines = StuckRowDeadlines()
        val items = listOf(settling_row("a"))
        step(items, deadlines, 0L)
        assertEquals(stuck_row_give_up_ms - 5_000L, deadlines.next_deadline_in(items, 5_000L))
        step(items, deadlines, stuck_row_give_up_ms)
        assertNull(deadlines.next_deadline_in(items, stuck_row_give_up_ms))
        assertNull(deadlines.next_deadline_in(listOf(row("b")), 0L))
    }

    @Test
    fun an_account_switch_clears_every_deadline() {
        val deadlines = StuckRowDeadlines()
        step(listOf(settling_row("a")), deadlines, 0L)
        deadlines.reset()
        assertEquals(loading, step(listOf(settling_row("a")), deadlines, stuck_row_give_up_ms).single().subject)
    }

    @Test
    fun the_clock_moves_with_the_wait_even_when_the_wall_clock_does_not() = runTest {
        val clock = DelayAwareClock { 1_000L }
        clock.sleep(stuck_row_give_up_ms)
        assertEquals(1_000L + stuck_row_give_up_ms, clock.now())
    }
}
