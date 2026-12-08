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

import org.junit.Assert.assertEquals
import org.junit.Test

class HeaderRecipientSummaryTest {

    @Test
    fun includes_cc_recipients_after_to() {
        val summary = header_recipient_summary(
            to_label = "me@astermail.org",
            to_addresses = listOf("me@astermail.org"),
            cc_addresses = listOf("bea@example.com", "cal@example.com"),
        )
        assertEquals("me@astermail.org, bea@example.com, cal@example.com", summary)
    }

    @Test
    fun shows_all_four_addresses_of_a_message_received_on_an_alias() {
        val summary = header_recipient_summary(
            to_label = "shop@aster.cx, Ben Ode",
            to_addresses = listOf("shop@aster.cx", "ben@example.com"),
            cc_addresses = listOf("cal@example.com", "dea@example.net"),
        )
        assertEquals("shop@aster.cx, Ben Ode, cal@example.com, dea@example.net", summary)
    }

    @Test
    fun skips_cc_entries_already_in_to() {
        val summary = header_recipient_summary(
            to_label = "me@astermail.org, Bea@example.com",
            to_addresses = listOf("me@astermail.org", "Bea@example.com"),
            cc_addresses = listOf("bea@example.com", "cal@example.com", "dee@example.net"),
        )
        assertEquals("me@astermail.org, Bea@example.com, cal@example.com, dee@example.net", summary)
    }

    @Test
    fun falls_back_to_addresses_when_label_is_blank() {
        val summary = header_recipient_summary(
            to_label = "",
            to_addresses = listOf("a@example.com", "b@example.com"),
            cc_addresses = listOf("c@example.com"),
        )
        assertEquals("a@example.com, b@example.com, c@example.com", summary)
    }

    @Test
    fun keeps_to_label_without_cc() {
        assertEquals("me", header_recipient_summary("me", emptyList(), emptyList()))
    }
}
