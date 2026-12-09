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

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.ui.mail.avatar_identity
import org.astermail.android.ui.mail.inbox_item_to_email
import org.astermail.android.ui.mail.inbox_row_preview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StuckRowFallbackTest {

    private val loading = "Loading..."
    private val unavailable = "Message unavailable"
    private val encrypted = "Encrypted"

    private fun row(
        id: String,
        sender_name: String = "Lena",
        sender_email: String = "lena@example.com",
        subject: String = "Quarterly report",
        preview: String = "Numbers attached",
        missing: Boolean = false,
        settling: Boolean = false,
    ) = InboxItem(
        id = id,
        thread_token = "t-$id",
        thread_message_count = 1,
        sender_name = sender_name,
        sender_email = sender_email,
        subject = subject,
        preview = preview,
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

    private fun loading_row(id: String) =
        row(id, sender_name = loading, sender_email = "", subject = loading, preview = "", missing = true)

    private fun settling_row(id: String) =
        row(id, sender_name = loading, sender_email = "", subject = loading, preview = "", settling = true)

    private suspend fun run_rounds(rounds: Int, body: suspend (wait: suspend (Long) -> Unit) -> Unit) {
        val waits = AtomicInteger()
        try {
            body { if (waits.incrementAndGet() > rounds) throw CancellationException("left folder") }
        } catch (left: CancellationException) {
        }
    }

    @Test
    fun an_envelope_that_never_arrives_falls_back_while_its_neighbors_and_the_next_page_load() = runTest {
        val dead = "feb26"
        val page_one = listOf(loading_row(dead)) + (1..5).map { loading_row("p1_$it") }
        val page_two = (1..5).map { loading_row("p2_$it") }
        var items = page_one
        val asked = mutableListOf<List<String>>()
        run_rounds(6) { wait ->
            refill_until_settled(
                missing = { prioritize_missing_rows(items, emptyList()) },
                refill = { rows ->
                    asked.add(rows.map { it.id })
                    if (asked.size == 1) items = items + page_two
                    rows.filter { it.id != dead }.associate { it.id to row(it.id) }
                },
                apply = { refilled -> items = replace_refilled_items(items, refilled) },
                wait = wait,
                give_up = { ids -> items = mark_rows_unavailable(items, ids, encrypted, unavailable) },
            )
        }
        val by_id = items.associateBy { it.id }
        (page_one + page_two).filter { it.id != dead }.forEach { neighbor ->
            assertFalse(neighbor.id, by_id.getValue(neighbor.id).is_envelope_missing)
            assertEquals("Lena", by_id.getValue(neighbor.id).sender_name)
        }
        val stuck = by_id.getValue(dead)
        assertEquals(unavailable, stuck.subject)
        assertNotEquals(loading, stuck.sender_name)
        assertTrue(stuck.is_envelope_missing)
        assertTrue(asked.count { dead in it } >= envelope_refill_give_up_rounds)
        assertTrue(asked[1].containsAll(page_two.map { it.id }))
    }

    @Test
    fun a_row_that_gave_up_still_turns_into_the_message_when_the_envelope_finally_arrives() = runTest {
        var items = listOf(loading_row("a"))
        val calls = AtomicInteger()
        run_rounds(8) { wait ->
            refill_until_settled(
                missing = { prioritize_missing_rows(items, emptyList()) },
                refill = { rows ->
                    if (calls.incrementAndGet() <= envelope_refill_give_up_rounds) {
                        emptyMap()
                    } else {
                        rows.associate { it.id to row(it.id) }
                    }
                },
                apply = { refilled -> items = replace_refilled_items(items, refilled) },
                wait = wait,
                give_up = { ids -> items = mark_rows_unavailable(items, ids, encrypted, unavailable) },
            )
        }
        assertEquals("Lena", items.single().sender_name)
        assertFalse(items.single().is_envelope_missing)
    }

    @Test
    fun a_settling_row_falls_back_but_stays_eligible_for_the_next_settle() {
        val items = listOf(settling_row("s"), row("ok"))
        val marked = mark_rows_unavailable(items, envelope_pending_ids(items), encrypted, unavailable)
        assertEquals(unavailable, marked[0].subject)
        assertEquals(encrypted, marked[0].sender_name)
        assertTrue(is_envelope_pending_row(marked[0]))
        assertEquals(items[1], marked[1])
        val settled = replace_settled_items(marked, mapOf("s" to row("s")))
        assertEquals("Lena", settled[0].sender_name)
    }

    @Test
    fun a_page_with_an_unservable_envelope_asks_once_so_the_next_page_is_not_held() = runTest {
        val calls = AtomicInteger()
        val started = testScheduler.currentTime
        val found = fetch_missing_envelopes(
            listOf("dead", "live"),
            { ids ->
                calls.incrementAndGet()
                ids.filter { it != "dead" }.map { MailItem(id = it, encrypted_envelope = "env", envelope_nonce = "n") }
            },
            attempts = envelope_inline_backfill_attempts,
            budget_ms = envelope_inline_budget_ms,
            now_ms = { testScheduler.currentTime },
        )
        assertEquals(setOf("live"), found.keys)
        assertEquals(1, calls.get())
        assertTrue(testScheduler.currentTime - started < 1_000L)
    }

    @Test
    fun rows_the_server_could_not_serve_skip_the_inline_wait_and_keep_their_place_for_the_refill() = runTest {
        val asked = mutableListOf<String>()
        val page = listOf(
            MailItem(id = "blob", item_type = "received", envelope_nonce = "n", payload_unavailable = true),
            MailItem(id = "late", item_type = "received", envelope_nonce = "n"),
            MailItem(id = "ready", item_type = "received", encrypted_envelope = "env", envelope_nonce = "n"),
        )
        val filled = backfill_missing_envelopes(
            page,
            { ids ->
                asked += ids
                ids.map { MailItem(id = it, encrypted_envelope = "env-$it", envelope_nonce = "n2", ephemeral_key = "eph-$it") }
            },
            attempts = envelope_inline_backfill_attempts,
            budget_ms = envelope_inline_budget_ms,
            skip_server_unavailable = true,
        )
        assertEquals(listOf("late"), asked)
        assertTrue(needs_envelope_backfill(filled.first { it.id == "blob" }))
        assertEquals(listOf("blob"), envelope_backfill_ids(filled))
        val refilled = refill_missing_envelopes_with_fallback(filled, { ids ->
            ids.map { MailItem(id = it, encrypted_envelope = "env-$it", envelope_nonce = "n2", ephemeral_key = "eph-$it") }
        }, { null })
        val blob = refilled.first { it.id == "blob" }
        assertEquals("env-blob", blob.encrypted_envelope)
        assertEquals("eph-blob", blob.ephemeral_key)
        assertEquals(null, blob.payload_unavailable)
    }

    @Test
    fun a_refill_round_with_an_unservable_row_finishes_in_one_round_trip() = runTest {
        val batch_calls = AtomicInteger()
        val rows = (0 until envelope_backfill_chunk_size).map { MailItem(id = "m$it", item_type = "received", envelope_nonce = "n") }
        val started = testScheduler.currentTime
        val filled = refill_missing_envelopes_with_fallback(
            rows,
            { ids ->
                batch_calls.incrementAndGet()
                delay(250L)
                ids.filter { it != "m7" }.map { MailItem(id = it, encrypted_envelope = "env-$it", envelope_nonce = "n") }
            },
            { delay(250L); null },
        )
        assertEquals(listOf("m7"), envelope_backfill_ids(filled))
        assertEquals(1, batch_calls.get())
        assertTrue(testScheduler.currentTime - started <= 500L)
    }

    @Test
    fun single_envelope_refetches_run_side_by_side() = runTest {
        val ids = (1..8).map { "m$it" }
        val started = testScheduler.currentTime
        val found = refetch_missing_singly(ids, { id ->
            delay(1_000L)
            MailItem(id = id, encrypted_envelope = "env-$id", envelope_nonce = "n")
        })
        assertEquals(ids.toSet(), found.keys)
        assertTrue(testScheduler.currentTime - started <= 2_000L)
    }

    @Test
    fun a_previously_decrypted_row_replaces_a_loading_row_without_the_network() {
        val indexed = mapOf("a" to row("a", sender_name = "Ravi"), "b" to row("b", missing = true))
        val found = index_rows_for_placeholders(listOf(loading_row("a"), loading_row("b"), loading_row("c")), indexed)
        assertEquals(setOf("a"), found.keys)
        val replaced = replace_refilled_items(listOf(loading_row("a")), found).single()
        assertEquals("Ravi", replaced.sender_name)
        assertFalse(replaced.is_envelope_missing)
    }

    @Test
    fun a_loading_row_never_shows_loading_as_its_preview_or_avatar_letter() {
        val pending = loading_row("x")
        assertEquals("", inbox_row_preview(pending))
        val email = inbox_item_to_email(pending)
        assertTrue(email.is_placeholder)
        assertEquals("" to "", avatar_identity(email, email.sender_name, email.sender_email))
        val real = row("y", preview = "")
        assertEquals("Quarterly report", inbox_row_preview(real))
        val real_email = inbox_item_to_email(real)
        assertEquals("Lena" to "lena@example.com", avatar_identity(real_email, real_email.sender_name, real_email.sender_email))
    }
}
