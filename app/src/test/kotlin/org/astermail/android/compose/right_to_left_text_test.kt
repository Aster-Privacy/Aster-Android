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

import android.app.Application
import android.text.Layout
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.ui.compose.RichBodyEditText
import org.astermail.android.ui.compose.assemble_body_with_signature
import org.astermail.android.ui.compose.build_forward_editor_document
import org.astermail.android.ui.compose.clean_forward_editor_html
import org.astermail.android.ui.compose.draft_html_with_signature
import org.astermail.android.ui.compose.editable_draft_body
import org.astermail.android.ui.compose.sanitize_quoted_original
import org.astermail.android.ui.compose.wrap_forward_block
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class right_to_left_text_test {

    private val arabic = "مرحبا بكم في الاجتماع."
    private val hebrew = "שלום לכולם."
    private val english = "See you on Monday."
    private val mixed = "الموعد مع Aster Mail غدا."
    private val typed = listOf(arabic, english, hebrew, mixed).joinToString("\n")

    private fun send(quote: String) = assemble_body_with_signature(
        body = typed,
        is_rich = false,
        plain_signature = "",
        html_signature = "",
        signature_id = null,
        quote_html = quote,
        place_below = false,
    )

    @Test
    fun the_editor_gives_each_line_the_direction_of_its_own_text() {
        val editor = RichBodyEditText(ApplicationProvider.getApplicationContext<Application>())
        editor.setText(typed)
        editor.measure(
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST),
        )
        editor.layout(0, 0, editor.measuredWidth, editor.measuredHeight)
        val layout: Layout = editor.layout

        assertEquals(
            listOf(Layout.DIR_RIGHT_TO_LEFT, Layout.DIR_LEFT_TO_RIGHT, Layout.DIR_RIGHT_TO_LEFT, Layout.DIR_RIGHT_TO_LEFT),
            (0 until layout.lineCount).map { layout.getParagraphDirection(it) },
        )
    }

    @Test
    fun new_mail_replies_and_forwards_send_each_typed_line_with_its_own_direction() {
        val lines = listOf(arabic, english, hebrew, mixed).joinToString("") { "<div dir=\"auto\">$it</div>" }
        assertEquals(lines, send(""))
        val quote = wrap_forward_block("<div class=\"aster_forward_body\">$english</div>")
        assertEquals(lines + quote, send(quote))
    }

    @Test
    fun a_saved_draft_reopens_with_the_same_lines() {
        val stored = draft_html_with_signature(typed, false, "Sam")
        val reopened = editable_draft_body(stored, 0).toString()

        assertEquals(listOf(arabic, english, hebrew, mixed, "", "Sam"), reopened.split("\n"))
        assertEquals(typed, editable_draft_body(typed, 0).toString())
    }

    @Test
    fun quoting_keeps_the_direction_the_original_declared() {
        val original = "<div dir=\"rtl\">$arabic</div><p dir=\"auto\" style=\"unicode-bidi:plaintext\">$mixed</p>"
        val quoted = sanitize_quoted_original(original)

        assertTrue(quoted, quoted.contains("dir=\"rtl\""))
        assertTrue(quoted, quoted.contains("dir=\"auto\""))
        assertTrue(quoted, quoted.contains("unicode-bidi"))
    }

    @Test
    fun edited_quoted_text_is_sent_with_a_direction_on_each_paragraph() {
        val edited = "<div class=\"q\">$arabic</div><p dir=\"rtl\">$hebrew</p><ul><li>$mixed</li></ul>"

        assertEquals(
            "<div dir=\"auto\" class=\"q\">$arabic</div><p dir=\"rtl\">$hebrew</p><ul><li dir=\"auto\">$mixed</li></ul>",
            clean_forward_editor_html(edited),
        )
    }

    @Test
    fun typing_inside_quoted_text_follows_each_paragraph() {
        val document = build_forward_editor_document("<div>$arabic</div>", "n", false, null)

        assertTrue(document.contains("unicode-bidi:plaintext"))
    }
}
