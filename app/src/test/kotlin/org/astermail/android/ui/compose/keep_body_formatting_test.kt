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

package org.astermail.android.ui.compose

import android.app.Application
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BulletSpan
import android.text.style.ImageSpan
import android.text.style.StyleSpan
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class keep_body_formatting_test {

    private fun range_of(text: Spanned, span: Any): Pair<Int, Int> = text.getSpanStart(span) to text.getSpanEnd(span)

    @Test
    fun only_the_added_end_counts_as_changed() {
        assertEquals(text_change(5, 5, 9), changed_text_range("Hello", "Hello you"))
    }

    @Test
    fun a_signature_swapped_in_the_middle_is_the_only_change() {
        assertEquals(text_change(3, 6, 5), changed_text_range("Hi Ann\n--", "Hi Bo\n--"))
    }

    @Test
    fun repeated_letters_do_not_overlap() {
        assertEquals(text_change(2, 2, 3), changed_text_range("aa", "aaa"))
        assertEquals(text_change(2, 3, 2), changed_text_range("aaa", "aa"))
    }

    @Test
    fun adding_a_template_keeps_bold_text_and_pictures() {
        val text = SpannableStringBuilder("Hello \uFFFC\n\nAlex")
        val bold = StyleSpan(Typeface.BOLD)
        val picture = ImageSpan(ColorDrawable(0))
        text.setSpan(bold, 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(picture, 6, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        val target = "Hello \uFFFC\n\nThanks for writing\n\nAlex"
        replace_changed_text(text, target)

        assertEquals(target, text.toString())
        assertEquals(0 to 5, range_of(text, bold))
        assertEquals(6 to 7, range_of(text, picture))
    }

    @Test
    fun a_list_does_not_grow_into_the_added_signature() {
        val text = SpannableStringBuilder("Milk")
        val bullet = BulletSpan(24)
        text.setSpan(bullet, 0, 4, Spanned.SPAN_INCLUSIVE_INCLUSIVE)

        replace_changed_text(text, "Milk\n\nAlex")

        assertEquals("Milk\n\nAlex", text.toString())
        assertEquals(0 to 4, range_of(text, bullet))
    }
}
