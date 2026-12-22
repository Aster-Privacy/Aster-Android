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

package org.astermail.android.export

import org.astermail.android.mail.DecryptedEnvelope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportMessageFormatTest {
    private fun envelope(
        subject: String = "Hello",
        body: String = "Body",
        from_name: String = "Ann",
        from_email: String = "ann@example.com",
        to: List<Pair<String, String>> = listOf("Bob" to "bob@example.com"),
        sent_at: String? = "2026-12-01T10:00:00Z",
    ) = DecryptedEnvelope(
        subject = subject,
        body_text = body,
        body_html = null,
        from_name = from_name,
        from_email = from_email,
        to = to,
        cc = emptyList(),
        sent_at = sent_at,
    )

    private fun header_lines(message: String): List<String> = message.substringBefore("\n\n").split("\n")

    @Test
    fun control_characters_in_a_header_become_spaces() {
        assertEquals("a b c d", clean_header_value("a\r\nb\tc\u2028d"))
        assertEquals("Prix du caf\u00e9 \u20ac5", clean_header_value("Prix du caf\u00e9 \u20ac5"))
    }

    @Test
    fun every_header_value_stays_on_one_line() {
        val message = envelope(
            subject = "Hi\r\nX-Added: 1",
            from_name = "Ann\nX-Added: 2",
            from_email = "ann@example.com\nX-Added: 3",
            to = listOf("Bob\rX-Added: 4" to "bob@example.com\r\nX-Added: 5"),
            sent_at = "2026-12-01\nX-Added: 6",
        )
        for (text in listOf(format_eml("m1", null, message), format_mbox("m1", null, message))) {
            val headers = header_lines(text)
            assertFalse(headers.any { it.startsWith("X-Added") })
            assertFalse(headers.any { '\r' in it })
            assertEquals(1, headers.count { it.startsWith("Subject: ") })
            assertEquals(1, headers.count { it.startsWith("From: ") })
        }
    }

    @Test
    fun names_are_quoted_and_escaped() {
        assertEquals(
            "\"Ann \\\"AJ\\\" \\\\ Lee\" <ann@example.com>",
            format_export_address("Ann \"AJ\" \\ Lee", "ann@example.com"),
        )
        assertEquals("ann@example.com", format_export_address("", "ann@example.com"))
    }

    @Test
    fun mbox_body_lines_that_look_like_separators_are_escaped() {
        assertEquals(
            ">From me\nHi\n>From you\n>>From them\nFromage\n From here",
            escape_mbox_body("From me\nHi\nFrom you\n>From them\nFromage\n From here"),
        )
        val message = format_mbox("m1", null, envelope(body = "Hi\n\nFrom here on"))
        assertEquals(1, message.lines().count { it.startsWith("From ") })
    }

    @Test
    fun eml_body_is_kept_as_written() {
        val message = format_eml("m1", null, envelope(body = "From me\nHi"))
        assertTrue(message.endsWith("\n\nFrom me\nHi\n"))
    }

    @Test
    fun an_ordinary_message_keeps_its_headers() {
        assertEquals(
            listOf(
                "From ann@example.com 2026-12-01T10:00:00Z",
                "From: \"Ann\" <ann@example.com>",
                "To: \"Bob\" <bob@example.com>",
                "Subject: Hello",
                "Date: 2026-12-01T10:00:00Z",
                "Message-ID: <m1@astermail.org>",
                "Content-Type: text/plain; charset=utf-8",
            ),
            header_lines(format_mbox("m1", null, envelope())),
        )
    }
}
