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

package org.astermail.android.mail.invite

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class invite_itip_quoted_param_test {
    private val zone: ZoneId = ZoneId.of("America/New_York")

    private fun request(organizer_line: String): String = listOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "METHOD:REQUEST",
        "BEGIN:VEVENT",
        "UID:quoted-1@example.org",
        "SEQUENCE:0",
        "DTSTART:20261210T150000Z",
        "DTEND:20261210T160000Z",
        "SUMMARY:Review",
        organizer_line,
        "ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION:mailto:me@astermail.org",
        "END:VEVENT",
        "END:VCALENDAR",
    ).joinToString("\r\n")

    @Test
    fun a_colon_inside_a_quoted_cn_does_not_change_the_organizer() {
        val parsed = parse_itip_message(
            request("ORGANIZER;CN=\"x:mailto:other@evil.example\":mailto:real@example.org"),
            zone,
        )
        assertNotNull(parsed)
        assertEquals("real@example.org", parsed?.organizer?.email)
        assertEquals("x:mailto:other@evil.example", parsed?.organizer?.display_name)
        assertEquals(listOf("me@astermail.org"), parsed?.attendees?.map { it.email })
    }

    @Test
    fun a_quoted_cn_with_a_colon_keeps_the_display_name() {
        val parsed = parse_itip_message(request("ORGANIZER;CN=\"Bôss: Pat\":mailto:boss@example.org"), zone)
        assertEquals("boss@example.org", parsed?.organizer?.email)
        assertEquals("Bôss: Pat", parsed?.organizer?.display_name)
        assertEquals(1, parsed?.attendees?.size)
    }
}
