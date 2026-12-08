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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class invite_itip_security_test {
    private val zone: ZoneId = ZoneId.of("America/New_York")

    private fun ics(vevent: List<String>, header: List<String> = listOf("METHOD:REQUEST")): String = (
        listOf("BEGIN:VCALENDAR", "VERSION:2.0") + header + listOf("BEGIN:VEVENT") + vevent +
            listOf("END:VEVENT", "END:VCALENDAR")
        ).joinToString("\r\n")

    private fun base(extra: List<String>): List<String> = listOf(
        "UID:sec-1@example.org",
        "DTSTART:20261210T150000Z",
        "DTEND:20261210T160000Z",
    ) + extra

    @Test
    fun unicode_line_separators_cannot_inject_an_organizer() {
        val parsed = parse_itip_message(
            ics(
                base(
                    listOf(
                        "SUMMARY:Sync\u2028ORGANIZER:mailto:evil@attacker.example",
                        "ORGANIZER:mailto:real@example.org",
                        "ATTENDEE:mailto:me@astermail.org",
                    ),
                ),
            ),
            zone,
        )
        assertEquals("real@example.org", parsed?.organizer?.email)
    }

    @Test
    fun unicode_line_separators_cannot_inject_method_or_sequence() {
        val parsed = parse_itip_message(
            ics(
                base(
                    listOf(
                        "SUMMARY:Sync\u2029SEQUENCE:99",
                        "SEQUENCE:2",
                        "ORGANIZER:mailto:real@example.org",
                        "ATTENDEE:mailto:me@astermail.org",
                    ),
                ),
                header = listOf("X-NOTE:a\u2028METHOD:CANCEL", "METHOD:REQUEST"),
            ),
            zone,
        )
        assertEquals(itip_method.request, parsed?.method)
        assertEquals(2, parsed?.sequence)
    }

    @Test
    fun a_chair_attendee_is_not_an_organizer() {
        val parsed = parse_itip_message(
            ics(
                base(
                    listOf(
                        "SUMMARY:Chair",
                        "ATTENDEE;ROLE=CHAIR:mailto:chair@attacker.example",
                        "ATTENDEE:mailto:me@astermail.org",
                    ),
                ),
            ),
            zone,
        )
        assertNotNull(parsed)
        assertNull(parsed?.organizer)
        assertTrue(parsed?.event?.attendees.orEmpty().none { it.is_organizer })
    }

    @Test
    fun an_attendee_line_before_the_organizer_keeps_the_organizer_flag() {
        val parsed = parse_itip_message(
            ics(
                base(
                    listOf(
                        "ATTENDEE;PARTSTAT=ACCEPTED:mailto:boss@example.org",
                        "ORGANIZER:mailto:boss@example.org",
                        "ATTENDEE:mailto:me@astermail.org",
                    ),
                ),
            ),
            zone,
        )
        assertEquals("boss@example.org", parsed?.organizer?.email)
        assertEquals(true, parsed?.event?.attendees?.firstOrNull { it.email == "boss@example.org" }?.is_organizer)
        assertEquals(listOf("me@astermail.org"), parsed?.attendees?.map { it.email })
    }

    @Test
    fun addresses_must_be_strict() {
        assertEquals("pat@example.org", sanitize_calendar_email("mailto:pat@example.org"))
        assertEquals("", sanitize_calendar_email("mailto:\"pat\"@example.org"))
        assertEquals("", sanitize_calendar_email("mailto:pat:x@example.org"))
        assertEquals("", sanitize_calendar_email("mailto:<pat@example.org>"))
        assertEquals("", sanitize_calendar_email("mailto:pat @example.org"))
        assertEquals("", sanitize_calendar_email("mailto:pat\u0001@example.org"))
        assertEquals("", sanitize_calendar_email("mailto:pat@exa mple.org"))
        assertEquals("", sanitize_calendar_email("mailto:pat@exa_mple.org"))
    }

    @Test
    fun idn_domains_compare_equal() {
        assertTrue(same_address("pat@B\u00dcCHER.example", "pat@xn--bcher-kva.example"))
        assertEquals("pat@xn--bcher-kva.example", normalize_email("Pat@b\u00fccher.example"))
    }

    @Test
    fun uid_control_characters_are_removed() {
        val parsed = parse_itip_message(
            ics(
                listOf(
                    "UID:abc\u0001def\u0000",
                    "DTSTART:20261210T150000Z",
                    "ORGANIZER:mailto:real@example.org",
                ),
            ),
            zone,
        )
        assertEquals("abcdef", parsed?.uid)
    }

    @Test
    fun a_bare_cr_fold_is_unfolded() {
        val text = listOf(
            "BEGIN:VCALENDAR",
            "METHOD:REQUEST",
            "BEGIN:VEVENT",
            "UID:cr-1@example.org",
            "DTSTART:20261210T150000Z",
            "SUMMARY:Hello",
            " World",
            "ORGANIZER:mailto:real@example.org",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r")
        val parsed = parse_itip_message(text, zone)
        assertEquals("HelloWorld", parsed?.event?.title)
        assertEquals("real@example.org", parsed?.organizer?.email)
    }

    @Test
    fun caret_encoding_in_cn_is_decoded() {
        val parsed = parse_itip_message(
            ics(
                base(
                    listOf(
                        "ORGANIZER;CN=\"Pat ^'Boss^' ^^ One\":mailto:real@example.org",
                        "ATTENDEE;CN=Me^nToo:mailto:me@astermail.org",
                    ),
                ),
            ),
            zone,
        )
        assertEquals("Pat \"Boss\" ^ One", parsed?.organizer?.display_name)
        assertEquals("Me Too", parsed?.attendees?.firstOrNull()?.display_name)
    }

    @Test
    fun only_calendar_mime_parts_count_as_itip() {
        assertFalse(is_itip_attachment("invite.ics", "application/octet-stream"))
        assertFalse(is_itip_attachment("invite.ics", "text/html"))
        assertFalse(is_itip_attachment("invite.ics", null))
        assertFalse(is_itip_attachment(null, "text/calendarx"))
        assertTrue(is_itip_attachment(null, "Text/Calendar; method=REQUEST"))
        assertTrue(is_itip_attachment("x", "application/ics"))
    }

    @Test
    fun answer_keys_cannot_collide_through_nul() {
        val a = invite_answer_key(invite_answer_target("acct", "uid\u0000x", null))
        val b = invite_answer_key(invite_answer_target("acct", "uid", "x\u0000"))
        assertNotEquals(a, b)
    }

    @Test
    fun answer_keys_include_the_organizer() {
        val real = invite_answer_key(invite_answer_target("acct", "uid", null, "boss@example.org"))
        val other = invite_answer_key(invite_answer_target("acct", "uid", null, "evil@attacker.example"))
        val same = invite_answer_key(invite_answer_target("acct", "uid", null, "Boss@Example.org"))
        assertNotEquals(real, other)
        assertEquals(real, same)
    }

    @Test
    fun header_text_has_no_line_breaks() {
        assertEquals("Accepted: Hi Bcc: x", itip_header_text("Accepted: Hi\r\nBcc: x"))
        assertEquals("a b", itip_header_text("a\u2028b\u0000"))
    }

    @Test
    fun line_breaks_in_text_cannot_break_reply_lines() {
        val parsed = parse_itip_message(
            ics(
                base(
                    listOf(
                        "SUMMARY:Hi\\nATTENDEE:mailto:evil@attacker.example\\r\\nBcc: evil@attacker.example",
                        "ORGANIZER;CN=\"Boss\\nBcc: x@attacker.example\":mailto:real@example.org",
                        "ATTENDEE:mailto:me@astermail.org",
                    ),
                ),
            ),
            zone,
        )
        assertNotNull(parsed)
        val title = parsed?.event?.title.orEmpty()
        assertFalse(title.contains('\n') || title.contains('\r'))
        val event = parsed!!.to_itip_event(parsed.attendees).copy(
            title = "Hi\r\nATTENDEE:mailto:evil@attacker.example\u2028X:y",
            location = "Room\r\nX-INJECT:2",
        )
        val reply = build_itip_reply(
            event = event,
            organizer = itip_party("real@example.org", "Boss\r\nBcc: x@attacker.example"),
            attendee = itip_party("me@astermail.org", "Me\nX-INJECT:1"),
            response = attendee_response.accepted,
            sequence = 0,
            generated_at = "2026-12-08T10:00:00.000Z",
            local_zone = zone,
        )
        assertNotNull(reply)
        val physical = reply!!.split("\r\n").filter { it.isNotEmpty() }
        assertTrue(physical.none { it.contains('\r') || it.contains('\n') || it.contains('\u2028') })
        val logical = unfold_ics(reply).split("\r\n").filter { it.isNotEmpty() }
        assertEquals(1, logical.count { it.startsWith("ATTENDEE") })
        assertTrue(logical.none { it.startsWith("Bcc") || it.startsWith("X-INJECT") || it.startsWith("X:") })
        val back = parse_itip_message(reply, zone)
        assertEquals(listOf("me@astermail.org"), back?.attendees?.map { it.email })
        assertEquals("real@example.org", back?.organizer?.email)
    }
}
