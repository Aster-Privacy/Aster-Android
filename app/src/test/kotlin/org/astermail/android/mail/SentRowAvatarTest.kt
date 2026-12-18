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

package org.astermail.android.mail

import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.ui.mail.avatar_identity
import org.astermail.android.ui.mail.group_by_thread
import org.astermail.android.ui.mail.inbox_item_to_email
import org.astermail.android.ui.mail.outgoing_row_avatar
import org.astermail.android.ui.mail.thread_avatar_participants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SentRowAvatarTest {

    private fun item(
        id: String,
        item_type: String,
        names: List<String> = listOf("Dana Recipient"),
        addresses: List<String> = listOf("dana@example.com"),
        timestamp: String = "2026-02-08T00:00:00Z",
    ) = InboxItem(
        id = id,
        thread_token = "thread",
        thread_message_count = 1,
        sender_name = "Me",
        sender_email = "me@astermail.org",
        subject = "Plans",
        preview = "See you",
        timestamp = timestamp,
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = id, item_type = item_type, metadata = MailItemMetadata()),
        to_addresses = addresses,
        recipient_names = names,
    )

    @Test
    fun sent_row_avatar_shows_the_first_recipient_not_the_sender() {
        val email = inbox_item_to_email(item("a", "sent"))
        assertEquals(
            "Dana Recipient" to "dana@example.com",
            avatar_identity(email, email.sender_name, email.sender_email),
        )
    }

    @Test
    fun sent_row_addressed_to_self_and_others_shows_the_other_recipient() {
        val email = inbox_item_to_email(
            item("a", "sent", addresses = listOf("me@astermail.org", "dana@example.com")),
        )
        assertEquals(
            "Dana Recipient" to "dana@example.com",
            avatar_identity(email, email.sender_name, email.sender_email),
        )
    }

    @Test
    fun draft_and_scheduled_rows_show_the_first_recipient() {
        listOf("draft", "scheduled").forEach { type ->
            val email = inbox_item_to_email(item("a", type))
            assertEquals(
                "Dana Recipient" to "dana@example.com",
                avatar_identity(email, email.sender_name, email.sender_email),
            )
        }
    }

    @Test
    fun received_row_avatar_keeps_the_sender() {
        val email = inbox_item_to_email(item("a", "received"))
        assertEquals(
            "Me" to "me@astermail.org",
            avatar_identity(email, email.sender_name, email.sender_email),
        )
    }

    @Test
    fun conversation_row_led_by_a_sent_message_shows_the_recipient() {
        val received = inbox_item_to_email(
            item("r", "received", timestamp = "2026-02-07T00:00:00Z").copy(
                sender_name = "Dana Recipient",
                sender_email = "dana@example.com",
            ),
        )
        val sent = inbox_item_to_email(item("s", "sent", timestamp = "2026-02-08T00:00:00Z"))
        val row = group_by_thread(listOf(sent, received)).single()
        assertEquals(
            listOf("Dana Recipient" to "dana@example.com"),
            thread_avatar_participants(row.newest, row.participants),
        )
    }

    @Test
    fun recipient_avatar_skips_own_address_and_uses_address_without_name() {
        assertEquals(
            "dana@example.com" to "dana@example.com",
            outgoing_row_avatar("sent", emptyList(), listOf("me@astermail.org", "<dana@example.com>"), "me@astermail.org"),
        )
        assertNull(outgoing_row_avatar("received", listOf("Dana"), listOf("dana@example.com"), null))
        assertNull(outgoing_row_avatar("sent", emptyList(), emptyList(), null))
    }
}
