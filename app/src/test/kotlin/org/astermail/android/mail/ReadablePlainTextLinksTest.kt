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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadablePlainTextLinksTest {
    private val verify_html =
        "<html><body><p>Confirm your account.</p>" +
            "<p><a href=\"https://example.com/verify?t=abc&amp;u=1\">Verify email</a></p></body></html>"

    private val verify_url = "https://example.com/verify?t=abc&u=1"

    @Test
    fun html_only_message_keeps_the_link_address_in_plain_text() {
        val stripped = html_to_plain_text(verify_html)
        val shown = readable_plain_body(stripped, null, verify_html)
        assertTrue(shown.contains("Verify email"))
        assertTrue(shown.contains(verify_url))
    }

    @Test
    fun real_text_part_with_the_links_is_kept_as_is() {
        val text_part = "Confirm your account.\n\nVerify email: $verify_url"
        assertEquals(text_part, readable_plain_body(text_part, null, verify_html))
    }

    @Test
    fun link_text_that_already_shows_the_address_is_not_repeated() {
        val html = "<a href=\"https://example.com/a\">https://example.com/a</a>"
        assertEquals("https://example.com/a", html_to_readable_plain_text(html))
    }

    @Test
    fun non_web_links_are_not_appended() {
        val html = "<a href=\"mailto:help@example.com\">Contact</a> <a href=\"javascript:x()\">Run</a>"
        val shown = html_to_readable_plain_text(html)
        assertFalse(shown.contains("mailto:"))
        assertFalse(shown.contains("javascript:"))
    }

    @Test
    fun image_link_gets_its_address() {
        val html = "<a href='https://example.com/go'><img src=\"x.png\"></a>"
        assertTrue(html_to_readable_plain_text(html).contains("https://example.com/go"))
    }

    @Test
    fun message_without_html_uses_the_text_body() {
        assertEquals("hello", readable_plain_body("hello", null, null))
        assertEquals("fallback", readable_plain_body("", "fallback", ""))
    }
}
