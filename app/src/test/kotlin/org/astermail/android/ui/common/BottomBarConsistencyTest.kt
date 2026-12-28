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

package org.astermail.android.ui.common

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomBarConsistencyTest {

    private fun source(path: String): String =
        File("src/main/kotlin/org/astermail/android/ui/$path").readText().replace("\r\n", "\n")

    @Test
    fun every_selection_and_message_bar_uses_the_shared_icon_button() {
        for (path in listOf("mail/inbox_screen.kt", "mail/mail_detail_screen.kt", "search/search_screen.kt")) {
            assertTrue(path, source(path).contains("bottom_bar_action("))
        }
    }

    @Test
    fun the_search_selection_bar_has_no_text_labels() {
        val screen = source("search/search_screen.kt")
        val start = screen.indexOf("internal fun search_select_bottom_bar(")
        val bar = screen.substring(start, screen.indexOf("\n}\n", start))

        assertTrue(bar.contains("bottom_bar_action("))
        assertTrue(bar.contains("glass_bar(colors)"))
        assertTrue(!bar.contains("Text("))
    }
}
