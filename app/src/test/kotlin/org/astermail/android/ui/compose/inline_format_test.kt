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

package org.astermail.android.ui.compose

import android.app.Application
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.ActionMode
import android.view.MenuItem
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class inline_format_test {

    private fun styled(style: Int, text: Spanned): List<Pair<Int, Int>> =
        text.getSpans(0, text.length, StyleSpan::class.java)
            .filter { it.style == style }
            .map { text.getSpanStart(it) to text.getSpanEnd(it) }
            .sortedBy { it.first }

    @Test
    fun turning_bold_off_for_one_word_keeps_italics_and_the_rest_of_the_bold_text() {
        val text = SpannableStringBuilder("one two three four five")
        text.setSpan(StyleSpan(Typeface.BOLD), 0, 20, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(StyleSpan(Typeface.ITALIC), 0, 20, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        remove_inline_span(text, 5, 9) { StyleSpan(Typeface.BOLD) }

        assertEquals(listOf(0 to 5, 9 to 20), styled(Typeface.BOLD, text))
        assertEquals(listOf(0 to 20), styled(Typeface.ITALIC, text))
    }

    @Test
    fun turning_a_style_off_for_all_of_its_text_removes_it() {
        val text = SpannableStringBuilder("one two three")
        text.setSpan(UnderlineSpan(), 4, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        remove_inline_span(text, 4, 7) { UnderlineSpan() }

        assertTrue(text.getSpans(0, text.length, UnderlineSpan::class.java).isEmpty())
    }

    @Test
    fun the_keyboard_underline_is_not_turned_into_formatting() {
        val text = SpannableStringBuilder("one two three")
        text.setSpan(UnderlineSpan(), 0, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING)

        remove_inline_span(text, 4, 7) { UnderlineSpan() }

        val left = text.getSpans(0, text.length, UnderlineSpan::class.java)
        assertEquals(1, left.size)
        assertTrue(text.getSpanFlags(left.single()) and Spanned.SPAN_COMPOSING != 0)
    }

    @Test
    fun format_in_the_text_menu_keeps_the_word_selected() {
        val editor = RichBodyEditText(ApplicationProvider.getApplicationContext<Application>())
        editor.setText("one two three")
        editor.setSelection(4, 7)
        var opened = 0
        editor.on_format_requested = { opened += 1 }
        val mode = mockk<ActionMode>(relaxed = true)
        every { mode.finish() } answers { editor.setSelection(editor.selectionEnd) }
        val item = mockk<MenuItem>(relaxed = true)
        every { item.itemId } returns format_menu_item_id

        editor.customSelectionActionModeCallback.onActionItemClicked(mode, item)

        assertEquals(1, opened)
        assertEquals(4 to 7, editor.selectionStart to editor.selectionEnd)
    }
}
