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

import io.mockk.mockk
import org.astermail.android.api.mail.MailItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SpamMessageScopeTest {

    private fun item(id: String) = InboxItem(
        id = id,
        thread_token = "t",
        thread_message_count = 3,
        sender_name = "a",
        sender_email = "a@b.c",
        subject = "s",
        preview = "p",
        timestamp = "2026-08-01T00:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = false,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = id),
    )

    private fun message(id: String) = ThreadMessageDecrypted(
        id = id,
        sender_name = "",
        sender_email = "",
        to_label = "me",
        timestamp = "2026-08-01T00:00:00Z",
        body_text = "",
        body_html = null,
        is_encrypted = false,
        is_read = true,
        raw_item = mockk(relaxed = true),
    )

    private fun thread(vararg ids: String) = ThreadUiState(
        item = item("a"),
        messages = ids.map { message(it) },
    )

    @Test
    fun removes_only_the_reported_message() {
        val next = thread_without_messages(thread("a", "b", "c"), listOf("b"))

        assertEquals(listOf("a", "c"), next.messages.map { it.id })
    }

    @Test
    fun leaves_state_untouched_when_the_message_is_not_in_the_thread() {
        val state = thread("a", "b")

        assertSame(state, thread_without_messages(state, listOf("z")))
    }

    @Test
    fun undo_puts_the_message_back_in_its_original_place() {
        val before = thread("a", "b", "c")
        val after = thread_without_messages(before, listOf("b"))

        val restored = thread_with_messages_restored(after, before, listOf("b"))

        assertEquals(listOf("a", "b", "c"), restored.messages.map { it.id })
    }

    @Test
    fun undo_keeps_messages_that_arrived_after_the_report() {
        val before = thread("a", "b")
        val after = thread_without_messages(before, listOf("a"))
        val with_new = after.copy(messages = after.messages + message("n"))

        val restored = thread_with_messages_restored(with_new, before, listOf("a"))

        assertEquals(listOf("a", "b", "n"), restored.messages.map { it.id })
    }

    @Test
    fun undo_ignores_a_different_open_thread() {
        val before = thread("a", "b")
        val other = ThreadUiState(item = item("x"), messages = listOf(message("x")))

        assertSame(other, thread_with_messages_restored(other, before, listOf("a")))
    }

    @Test
    fun view_stays_open_when_other_messages_remain() {
        val flags = listOf("a" to false, "b" to false)

        assertTrue(others_remain_after_message_action("a", message_scope = true, thread_trash_flags = flags))
    }

    @Test
    fun view_closes_when_the_last_message_is_reported() {
        val flags = listOf("a" to false, "b" to true)

        assertFalse(others_remain_after_message_action("a", message_scope = true, thread_trash_flags = flags))
    }

    @Test
    fun thread_scope_always_closes_the_view() {
        val flags = listOf("a" to false, "b" to false)

        assertFalse(others_remain_after_message_action("a", message_scope = false, thread_trash_flags = flags))
    }
}
