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

package org.astermail.android.ui.mail

import org.astermail.android.security.SenderTrustContact
import org.astermail.android.security.SenderTrustContext
import org.astermail.android.security.SenderTrustMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SavedRecipientNamesTest {

    private val context = SenderTrustContext(
        contacts = listOf(SenderTrustContact("Aster Support", listOf("hello@astermail.org"))),
    )

    private fun email(names: List<String>, addresses: List<String>) = Email(
        id = "1",
        thread_id = "1",
        sender_name = "Me",
        sender_email = "me@astermail.org",
        subject = "Plans",
        preview = "",
        received_at = 0L,
        is_read = true,
        is_starred = false,
        has_attachment = false,
        is_encrypted = true,
        trackers_blocked = 0,
        outgoing_recipients = names,
        outgoing_addresses = addresses,
        outgoing_avatar = names.first() to addresses.first(),
    )

    @Test
    fun a_saved_recipient_shows_the_contact_name_and_others_the_full_address() {
        val shown = email(
            listOf("Hello", "info@example.com"),
            listOf("Hello@astermail.org", "info@example.com"),
        ).with_saved_recipients(context)

        assertEquals(listOf("Aster Support", "info@example.com"), shown.outgoing_recipients)
        assertEquals("Aster Support" to "Hello@astermail.org", shown.outgoing_avatar)
    }

    @Test
    fun a_row_without_saved_recipients_is_left_alone() {
        val row = email(listOf("Dana"), listOf("dana@example.com"))

        assertSame(row, row.with_saved_recipients(context))
    }

    @Test
    fun addresses_stay_in_step_with_the_names() {
        val to = listOf("Me" to "ME@astermail.org", "" to "sam@example.com", "Dana" to "dana@example.com")

        assertEquals(listOf("sam@example.com", "Dana"), envelope_recipient_names(to, "me@astermail.org"))
        assertEquals(
            listOf("sam@example.com", "dana@example.com"),
            envelope_recipient_addresses(to, "me@astermail.org"),
        )
    }

    @Test
    fun rows_listed_by_address_only_use_the_address() {
        assertEquals(
            listOf("Aster Support", "Dana"),
            saved_recipient_names(listOf("hello@astermail.org", "Dana"), emptyList(), context),
        )
    }

    @Test
    fun the_opened_message_uses_the_same_names() {
        assertEquals(
            "Aster Support, dana@example.com",
            header_recipient_summary(
                to_label = "hello@astermail.org, dana@example.com",
                to_addresses = listOf("hello@astermail.org", "dana@example.com"),
                cc_addresses = listOf("HELLO@astermail.org "),
                context = context,
            ),
        )
    }

    @Test
    fun a_sent_conversation_uses_the_saved_name_or_the_full_address() {
        val me = conversation_sender("Adam", "adam@example.com", is_own = true)
        val checked = SenderTrustMessage(
            sender_name = "Hello",
            sender_email = "hello@astermail.org",
            is_external = false,
        )
        val saved = conversation_sender("Hello", "hello@astermail.org", is_own = false, message = checked)
        val failed = saved.copy(
            message = checked.copy(is_external = true, dmarc_result = "fail", sender_aligned = false),
        )
        val unnamed = conversation_sender("", "sam@example.com", is_own = false)

        assertEquals("me, Aster", sent_conversation_title(listOf(me, saved), "me", context))
        assertEquals("me, sam@example.com", sent_conversation_title(listOf(me, unnamed), "me", context))
        assertEquals("me, Hello", sent_conversation_title(listOf(me, failed), "me", context))
        assertEquals("me, Hello", sent_conversation_title(listOf(me, saved, failed), "me", context))
    }

    @Test
    fun every_checked_sender_in_a_conversation_row_uses_the_saved_name() {
        val checked = SenderTrustMessage(
            sender_name = "Hello",
            sender_email = "hello@astermail.org",
            is_external = false,
        )
        val failed = checked.copy(is_external = true, dmarc_result = "fail", sender_aligned = false)

        fun shown(checks: List<SenderTrustMessage>) = vetted_participants(
            participants = listOf("Dana" to "dana@example.com", "Hello" to "hello@astermail.org"),
            newest_name = "Dana",
            newest_email = "dana@example.com",
            single_sender = false,
            newest_vetted = true,
            sender_checks = checks,
            context = context,
        ).last().first

        assertEquals("Aster Support", shown(listOf(checked)))
        assertEquals("Hello", shown(listOf(checked, failed)))
        assertEquals("Hello", shown(emptyList()))
    }
}
