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

package org.astermail.android.compose

import org.astermail.android.ui.compose.build_reply_all_recipients
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyAllRecipientsTest {

    @Test
    fun keeps_every_to_and_cc_recipient() {
        val result = build_reply_all_recipients(
            reply_target = "sender@example.com",
            to_addresses = listOf("me@astermail.org", "dana@example.com", "eli@example.com"),
            cc_addresses = listOf("alice@example.com", "bob@example.com"),
            own_addresses = listOf("me@astermail.org"),
        )
        assertEquals(listOf("sender@example.com", "dana@example.com", "eli@example.com"), result.to)
        assertEquals(listOf("alice@example.com", "bob@example.com"), result.cc)
    }

    @Test
    fun excludes_aliases_and_case_variants_of_own_addresses() {
        val result = build_reply_all_recipients(
            reply_target = "sender@example.com",
            to_addresses = listOf("Me@AsterMail.org", "dana@example.com"),
            cc_addresses = listOf("alias@aster.cx", "first.last@astermail.org", "alice@example.com"),
            own_addresses = listOf("me@astermail.org", "alias@aster.cx", "firstlast@astermail.org"),
        )
        assertEquals(listOf("sender@example.com", "dana@example.com"), result.to)
        assertEquals(listOf("alice@example.com"), result.cc)
    }

    @Test
    fun reply_all_on_an_alias_reaches_the_sender_and_three_others() {
        val result = build_reply_all_recipients(
            reply_target = "ana@example.com",
            to_addresses = listOf("shop@aster.cx", "ben@example.com"),
            cc_addresses = listOf("cal@example.com", "dea@example.net"),
            own_addresses = listOf("me@astermail.org", "SHOP@aster.cx"),
        )
        assertEquals(listOf("ana@example.com", "ben@example.com"), result.to)
        assertEquals(listOf("cal@example.com", "dea@example.net"), result.cc)
    }

    @Test
    fun dedupes_case_insensitively_across_to_and_cc() {
        val result = build_reply_all_recipients(
            reply_target = "Sender@Example.com",
            to_addresses = listOf("sender@example.com", "Dana@example.com"),
            cc_addresses = listOf("dana@EXAMPLE.com", "alice@example.com", "Alice@example.com"),
            own_addresses = listOf("me@astermail.org"),
        )
        assertEquals(listOf("Sender@Example.com", "Dana@example.com"), result.to)
        assertEquals(listOf("alice@example.com"), result.cc)
    }
    @Test
    fun keeps_a_different_person_whose_custom_domain_address_differs_only_by_dots() {
        val result = build_reply_all_recipients(
            reply_target = "sender@example.com",
            to_addresses = listOf("jo.smith@customdomain.com", "josmith@customdomain.com"),
            cc_addresses = listOf("j.o.smith@customdomain.com"),
            own_addresses = listOf("jo.smith@customdomain.com"),
        )
        assertEquals(listOf("sender@example.com", "josmith@customdomain.com"), result.to)
        assertEquals(listOf("j.o.smith@customdomain.com"), result.cc)
    }

    @Test
    fun still_drops_your_aster_address_written_with_or_without_dots() {
        val result = build_reply_all_recipients(
            reply_target = "sender@example.com",
            to_addresses = listOf("jo.smith@astermail.org", "dana@example.com"),
            cc_addresses = listOf("JOSMITH@aster.cx", "j.o.smith@aster.cx"),
            own_addresses = listOf("josmith@astermail.org", "jo.smith@aster.cx"),
        )
        assertEquals(listOf("sender@example.com", "dana@example.com"), result.to)
        assertEquals(emptyList<String>(), result.cc)
    }
}
