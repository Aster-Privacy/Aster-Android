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

package org.astermail.android.compose

import android.app.Application
import android.net.Uri
import android.text.SpannableStringBuilder
import org.astermail.android.ui.compose.AttachmentItem
import org.astermail.android.ui.compose.draft_files
import org.astermail.android.ui.compose.editable_draft_body
import org.astermail.android.ui.compose.formatted_body_from
import org.astermail.android.ui.compose.horizontal_rule_span
import org.astermail.android.ui.compose.replace_changed_text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class draft_formatting_test {

    private fun saved_again(stored: String): String {
        val opened = editable_draft_body(stored, 0)
        return formatted_body_from(SpannableStringBuilder(opened), opened.toString())
    }

    @Test
    fun a_reopened_draft_keeps_bold_links_and_lists() {
        val saved = saved_again(
            "<b>Hello</b> <a href=\"https://example.com\">site</a>" +
                "<ul><li dir=\"auto\">one</li><li dir=\"auto\">two</li></ul>after",
        )

        assertTrue(saved, saved.contains("<b>Hello</b>"))
        assertTrue(saved, saved.contains("<a href=\"https://example.com\">site</a>"))
        assertTrue(saved, saved.contains("<ul><li dir=\"auto\">one</li><li dir=\"auto\">two</li></ul>after"))
    }

    @Test
    fun opening_and_saving_twice_changes_nothing_more() {
        val once = saved_again("<i>a</i><br><br>b<ul><li>one</li></ul><hr>c")

        assertEquals(once, saved_again(once))
        assertTrue(once, once.contains("<hr>c"))
    }

    @Test
    fun text_typed_after_a_reopened_rule_is_saved() {
        val opened = SpannableStringBuilder(editable_draft_body("a<hr>", 0))

        assertEquals(1, opened.getSpans(0, opened.length, horizontal_rule_span::class.java).size)
        assertEquals("a<hr>", formatted_body_from(opened, opened.toString()))

        opened.append("Thanks")

        assertEquals("a<hr>Thanks", formatted_body_from(opened, opened.toString()))
    }

    @Test
    fun text_added_after_a_reopened_quote_stays_outside_it() {
        val opened = SpannableStringBuilder(editable_draft_body("a<blockquote>b</blockquote>", 0))

        replace_changed_text(opened, opened.toString() + "\n\nHello")

        val saved = formatted_body_from(opened, opened.toString())
        assertTrue(saved, saved.startsWith("a<blockquote"))
        assertTrue(saved, saved.endsWith(">b</blockquote><br>Hello"))
    }

    @Test
    fun a_plain_draft_stays_plain() {
        assertEquals("one\ntwo", saved_again("one\ntwo"))
        assertEquals("one\ntwo", saved_again("one<br>two<br>"))
    }

    @Test
    fun a_picture_in_the_text_is_saved_with_the_draft_files() {
        val file = AttachmentItem(Uri.parse("content://files/1"), "notes.pdf", 10, "application/pdf")
        val picture = AttachmentItem(Uri.parse("content://files/2"), "photo.png", 20, "image/png")

        assertEquals(listOf(file, picture), draft_files(listOf(file), listOf(picture)))
    }
}
