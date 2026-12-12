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

import org.astermail.android.api.mail.MailItem
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxRowReadStateTest {

    private fun row(
        item_type: String? = "received",
        server_is_read: Boolean? = true,
        meta_is_read: Boolean? = null,
        is_trashed: Boolean = false,
        thread_unread_count: Int? = null,
        grouped: Boolean = true,
    ): Boolean = inbox_row_is_read(
        item_type = item_type,
        server_is_read = server_is_read,
        meta_is_read = meta_is_read,
        is_trashed = is_trashed,
        thread_unread_count = thread_unread_count,
        grouped = grouped,
    )

    @Test
    fun grouped_thread_with_an_unread_older_message_shows_unread() {
        assertFalse(row(server_is_read = true, thread_unread_count = 1))
    }

    @Test
    fun grouped_thread_whose_newest_inbox_message_is_unread_shows_unread() {
        assertFalse(row(server_is_read = false, thread_unread_count = 1))
    }

    @Test
    fun grouped_thread_with_no_unread_messages_shows_read() {
        assertTrue(row(server_is_read = true, thread_unread_count = 0))
    }

    @Test
    fun thread_ending_in_own_reply_with_an_unread_message_shows_unread() {
        assertFalse(row(item_type = "sent", server_is_read = true, thread_unread_count = 1))
    }

    @Test
    fun own_sent_messages_without_unread_replies_stay_read() {
        assertTrue(row(item_type = "sent", server_is_read = false, thread_unread_count = 0))
        assertTrue(row(item_type = "draft", server_is_read = false, thread_unread_count = null))
    }

    @Test
    fun ungrouped_list_keeps_each_message_read_state() {
        assertTrue(row(server_is_read = true, thread_unread_count = 3, grouped = false))
        assertFalse(row(server_is_read = false, thread_unread_count = 3, grouped = false))
    }

    @Test
    fun single_unread_message_shows_unread() {
        assertFalse(row(server_is_read = false, thread_unread_count = null))
        assertFalse(row(server_is_read = null, meta_is_read = false, thread_unread_count = null))
    }

    @Test
    fun trashed_rows_stay_read() {
        assertTrue(row(server_is_read = false, is_trashed = true, thread_unread_count = 1))
    }

    @Test
    fun list_response_carries_the_thread_unread_count() {
        val json = Json { ignoreUnknownKeys = true }
        val item = json.decodeFromString(
            MailItem.serializer(),
            """{"id":"a","thread_token":"t","thread_message_count":2,"thread_unread_count":1,"is_read":true}""",
        )
        assertTrue(item.thread_unread_count == 1)
    }
}
