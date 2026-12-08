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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardEditorThemeTest {

    private val seed = "<blockquote style=\"color:#555\">quoted text</blockquote>"

    private fun document(dark_link_hex: String?): String =
        build_forward_editor_document(seed, "nonce", false, dark_link_hex)

    @Test
    fun forced_dark_editor_paints_a_dark_quote_on_first_open() {
        val html = document("#8AB4F8")
        assertTrue(html.contains("html,body{background:transparent;}"))
        assertTrue(html.contains("#aster_forward_editor *{color:#e5e5e6!important;"))
        assertTrue(html.contains("#aster_forward_editor a,#aster_forward_editor a *{color:#8AB4F8!important;}"))
    }

    @Test
    fun forced_dark_editor_leaves_the_quoted_markup_unchanged() {
        assertTrue(document("#8AB4F8").contains(">$seed</div>"))
    }

    @Test
    fun light_editor_keeps_the_white_page() {
        val html = document(null)
        assertTrue(html.contains("background:#ffffff"))
        assertFalse(html.contains("#e5e5e6"))
    }

    @Test
    fun editor_ink_never_reaches_the_sent_quote() {
        val edited = "<span style=\"color: rgb(229, 229, 230); font-size: 13px;\">a</span>" +
            "<span style=\"caret-color: rgb(229, 229, 230); color: rgb(229, 229, 230);\">b</span>"
        assertEquals("<span style=\"font-size: 13px;\">a</span><span style=\"\">b</span>", strip_forward_editor_ink(edited))
    }

    @Test
    fun sender_colors_survive_editing() {
        val edited = "<span style=\"color: rgb(229, 229, 229); background-color: rgb(229, 229, 230);\">a</span>"
        assertEquals(edited, strip_forward_editor_ink(edited))
    }
}
