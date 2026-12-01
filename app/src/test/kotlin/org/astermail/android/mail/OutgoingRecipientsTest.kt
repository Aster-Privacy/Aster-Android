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

import org.astermail.android.ui.mail.envelope_recipient_names
import org.astermail.android.ui.mail.outgoing_row_recipients
import org.junit.Assert.assertEquals
import org.junit.Test

class OutgoingRecipientsTest {

    @Test
    fun names_prefer_display_name_then_address() {
        val names = envelope_recipient_names(
            listOf("Dana Lee" to "dana@example.com", "" to "sam@example.com"),
            "me@astermail.org",
        )
        assertEquals(listOf("Dana Lee", "sam@example.com"), names)
    }

    @Test
    fun names_drop_own_address_and_duplicates() {
        val names = envelope_recipient_names(
            listOf("Me" to "ME@astermail.org", "Dana" to "dana@example.com", "Dana" to "dana@example.com"),
            "me@astermail.org",
        )
        assertEquals(listOf("Dana"), names)
    }

    @Test
    fun sent_item_shows_envelope_names() {
        val shown = outgoing_row_recipients("sent", listOf("Dana"), listOf("dana@example.com"), "me@astermail.org")
        assertEquals(listOf("Dana"), shown)
    }

    @Test
    fun sent_item_without_names_falls_back_to_addresses_without_self() {
        val shown = outgoing_row_recipients(
            "sent",
            emptyList(),
            listOf("me@astermail.org", "dana@example.com"),
            "me@astermail.org",
        )
        assertEquals(listOf("dana@example.com"), shown)
    }

    @Test
    fun received_item_never_shows_recipients() {
        val shown = outgoing_row_recipients("received", listOf("Dana"), listOf("dana@example.com"), "me@astermail.org")
        assertEquals(emptyList<String>(), shown)
    }

    @Test
    fun scheduled_and_draft_items_show_recipients() {
        assertEquals(listOf("Dana"), outgoing_row_recipients("scheduled", listOf("Dana"), emptyList(), null))
        assertEquals(listOf("Dana"), outgoing_row_recipients("draft", listOf("Dana"), emptyList(), null))
    }
}
