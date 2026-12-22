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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.ThreadMessageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadRowRetentionTest {

    private fun loaded(id: String, body: String = "Body $id") = ThreadMessageDecrypted(
        id = id,
        sender_name = "Sender $id",
        sender_email = "$id@example.com",
        to_label = "me",
        timestamp = "2026-10-02T08:00:00Z",
        body_text = body,
        body_html = null,
        is_encrypted = true,
        is_read = true,
        raw_item = ThreadMessageItem(id = id, encrypted_envelope = "envelope"),
        subject = "Subject",
    )

    private fun unavailable(id: String) = loaded(id, "").copy(
        sender_name = "",
        sender_email = "",
        subject = "",
        raw_item = ThreadMessageItem(id = id, encrypted_envelope = ""),
        is_body_pending = true,
    )

    private fun item(id: String, sender: String, missing: Boolean) = InboxItem(
        id = id,
        thread_token = "token",
        thread_message_count = 2,
        sender_name = sender,
        sender_email = "",
        subject = sender,
        preview = "",
        timestamp = "2026-10-02T08:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        tag_tokens = emptyList(),
        routing_token = null,
        is_envelope_missing = missing,
        raw_item = org.astermail.android.api.mail.MailItem(id = id),
    )

    @Test
    fun a_reload_keeps_loaded_rows_when_the_response_has_no_content() {
        val shown = listOf(loaded("a"), loaded("b"))

        val result = retain_loaded_rows(shown, listOf(unavailable("a"), unavailable("b")))

        assertEquals(shown, result)
    }

    @Test
    fun an_end_to_end_row_is_not_replaced_by_other_content_without_that_proof() {
        val shown = loaded("a", "Original").copy(e2e_verified = true, is_read = false)
        val incoming = loaded("a", "Different").copy(subject = "Other")

        val result = retain_loaded_rows(listOf(shown), listOf(incoming)).single()

        assertEquals("Original", result.body_text)
        assertEquals("Subject", result.subject)
        assertTrue(result.e2e_verified)
        assertTrue(result.is_read)
    }

    @Test
    fun an_end_to_end_row_follows_a_new_result_for_the_same_content() {
        val shown = loaded("a", "Original").copy(e2e_verified = true)
        val incoming = loaded("a", "Original")

        assertFalse(retain_loaded_rows(listOf(shown), listOf(incoming)).single().e2e_verified)
    }

    @Test
    fun an_opened_end_to_end_message_wins_over_other_content_in_the_thread() {
        val opened = loaded("a", "Original").copy(e2e_verified = true)

        assertEquals(listOf(opened), include_opened_message(listOf(loaded("a", "Different")), opened))
    }

    @Test
    fun the_header_subject_comes_from_the_message_that_is_shown() {
        val messages = listOf(loaded("a"), loaded("b").copy(subject = "Shown"))

        assertEquals("Shown", opened_message_subject(messages, "b"))
        assertEquals(null, opened_message_subject(listOf(unavailable("b")), "b"))
        assertEquals(null, opened_message_subject(listOf(loaded("b").copy(is_pgp_placeholder = true)), "b"))
    }

    @Test
    fun a_loaded_row_with_an_empty_body_is_kept() {
        val shown = listOf(loaded("a", ""))

        assertEquals(shown, retain_loaded_rows(shown, listOf(unavailable("a"))))
    }

    @Test
    fun a_placeholder_keeps_its_sender_when_the_response_has_no_content() {
        val seed = loaded("a", "").copy(is_body_pending = true)

        val result = retain_loaded_rows(listOf(seed), listOf(unavailable("a"))).single()

        assertEquals("Sender a", result.sender_name)
        assertEquals("Subject", result.subject)
        assertTrue(result.is_content_unavailable())
    }

    @Test
    fun a_complete_response_replaces_the_shown_rows() {
        val fresh = listOf(loaded("a", "Edited"))

        assertEquals(fresh, retain_loaded_rows(listOf(loaded("a")), fresh))
    }

    @Test
    fun revalidation_keeps_a_loaded_row_with_an_empty_body() {
        val current = listOf(loaded("a", ""), loaded("b"))

        assertEquals(null, merge_revalidated_thread(current, listOf(unavailable("a"), loaded("b")), "b", false))
    }

    @Test
    fun the_loaded_header_survives_an_item_without_content() {
        val result = retain_loaded_item(item("a", "Sender", false), item("a", "Loading", true))

        assertEquals("Sender", result.subject)
        assertFalse(result.is_envelope_missing)
    }

    @Test
    fun an_incomplete_thread_is_not_cached() {
        assertFalse(is_complete_thread_response(item("a", "Sender", false), listOf(loaded("a"), unavailable("b"))))
        assertTrue(is_complete_thread_response(item("a", "Sender", false), listOf(loaded("a"))))
    }

    @Test
    fun an_unavailable_row_is_not_marked_as_indexed() {
        val rows = body_index_thread_rows(listOf(loaded("a"), unavailable("b")), listOf("a", "b"), { emptyList() }, now = 7L)

        assertEquals(listOf("a"), rows.map { it.message_id })
    }

    @Test
    fun rows_without_content_are_retried_on_a_schedule() = runTest {
        val attempts = mutableListOf<Long>()

        retry_unavailable_thread_rows(pending = { setOf("a") }, attempt = { attempts += currentTime })

        assertEquals(listOf(3_000L, 13_000L, 43_000L), attempts)
    }

    @Test
    fun retries_stop_once_every_row_has_content() = runTest {
        var attempts = 0

        retry_unavailable_thread_rows(
            pending = { if (attempts == 0) setOf("a") else emptySet() },
            attempt = { attempts++ },
        )

        assertEquals(1, attempts)
    }
}
