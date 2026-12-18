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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsubscribeQuotedContentTest {

    private val newsletter_link = "<a href=\"https://news.example.com/unsubscribe?id=7\">Unsubscribe</a>"

    private val attribution = "On Tue, Dec 1, 2026 at 9:00 AM News &lt;news@example.com&gt; wrote:"

    @Test
    fun link_inside_blockquote_is_ignored() {
        val html = "<p>Thanks, see below.</p><div>$attribution</div><blockquote>$newsletter_link</blockquote>"
        assertFalse(detect_unsubscribe_info(html_content = html).has_unsubscribe)
    }

    @Test
    fun link_inside_plain_blockquote_without_attribution_is_ignored() {
        val html = "<p>Thanks.</p><blockquote><p>Weekly news</p>$newsletter_link</blockquote>"
        assertFalse(detect_unsubscribe_info(html_content = html).has_unsubscribe)
    }

    @Test
    fun link_inside_aster_quote_classes_is_ignored() {
        val attr = "<p>Thanks.</p><div class=\"aster_quote_attr\">$newsletter_link</div>"
        val forwarded = "<p>FYI</p><div class=\"aster-forwarded-content\"><p>News</p>$newsletter_link</div>"
        val aster_quote = "<p>Thanks.</p><div class=\"aster_quote\">$newsletter_link</div>"
        assertFalse(detect_unsubscribe_info(html_content = attr).has_unsubscribe)
        assertFalse(detect_unsubscribe_info(html_content = forwarded).has_unsubscribe)
        assertFalse(detect_unsubscribe_info(html_content = aster_quote).has_unsubscribe)
    }

    @Test
    fun link_after_reply_attribution_in_html_is_ignored() {
        val html = "<div>Sounds good.</div><div>$attribution</div><div>$newsletter_link</div>"
        assertFalse(detect_unsubscribe_info(html_content = html).has_unsubscribe)
    }

    @Test
    fun link_in_quoted_text_lines_is_ignored() {
        val text = "Thanks, see below.\n\nOn Tue, Dec 1, 2026 at 9:00 AM News <news@example.com> wrote:\n" +
            "> Weekly news\n> To stop: https://news.example.com/unsubscribe?id=7\n"
        assertFalse(detect_unsubscribe_info(text_content = text).has_unsubscribe)
    }

    @Test
    fun link_after_inline_reply_attribution_in_text_is_ignored() {
        val text = "Thanks. On Tue, Dec 1, 2026 at 9:00 AM News <news@example.com> wrote: " +
            "To stop: https://news.example.com/unsubscribe?id=7"
        assertFalse(detect_unsubscribe_info(text_content = text).has_unsubscribe)
    }

    @Test
    fun own_link_outside_quote_is_still_found() {
        val html = "<blockquote>A reader said hello.</blockquote><p>Footer</p>$newsletter_link"
        assertEquals("https://news.example.com/unsubscribe?id=7", detect_unsubscribe_info(html_content = html).unsubscribe_link)
    }

    @Test
    fun list_unsubscribe_header_is_still_trusted_on_quoted_reply() {
        val html = "<p>Thanks.</p><blockquote>$newsletter_link</blockquote>"
        val info = detect_unsubscribe_info(
            html_content = html,
            list_unsubscribe = "<https://list.example.com/u/1>",
        )
        assertTrue(info.has_unsubscribe)
        assertEquals("https://list.example.com/u/1", info.unsubscribe_link)
    }
}
