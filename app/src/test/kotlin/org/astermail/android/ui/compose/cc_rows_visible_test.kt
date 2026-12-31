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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class cc_rows_visible_test {

    private fun shown(
        expanded: Boolean = false,
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        cc_text: String = "",
        bcc_text: String = "",
    ) = cc_rows_visible(expanded, cc, bcc, cc_text, bcc_text)

    @Test
    fun `empty rows follow the toggle`() {
        assertFalse(shown())
        assertFalse(shown(cc_text = " ", bcc_text = " "))
        assertTrue(shown(expanded = true))
    }

    @Test
    fun `a collapsed row with a recipient stays visible`() {
        assertTrue(shown(cc = listOf("alex@example.com")))
        assertTrue(shown(bcc = listOf("alex@example.com")))
    }

    @Test
    fun `a collapsed row with unfinished text stays visible`() {
        assertTrue(shown(cc_text = "alex"))
        assertTrue(shown(bcc_text = "alex"))
    }

    @Test
    fun `a tap opens and closes empty rows`() {
        assertTrue(cc_rows_after_toggle(false, emptyList(), emptyList(), "", ""))
        assertFalse(cc_rows_after_toggle(true, emptyList(), emptyList(), "", ""))
    }

    @Test
    fun `a tap on filled rows keeps them open after the last address is removed`() {
        val address = listOf("alex@example.com")
        listOf(true, false).forEach { expanded ->
            assertTrue(shown(expanded = cc_rows_after_toggle(expanded, address, emptyList(), "", "")))
            assertTrue(shown(expanded = cc_rows_after_toggle(expanded, emptyList(), address, "", "")))
            assertTrue(shown(expanded = cc_rows_after_toggle(expanded, emptyList(), emptyList(), "alex", "")))
        }
    }
}
