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

import androidx.compose.runtime.mutableStateOf
import java.io.File
import org.astermail.android.mail.InboxUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailLeavingTest {

    private val screen = File("src/main/kotlin/org/astermail/android/ui/mail/mail_detail_screen.kt").readText()

    @Test
    fun a_closing_screen_keeps_what_it_showed() {
        val held = held_value("inbox")
        assertEquals("archive", held.next(leaving = false, value = "archive"))
        assertEquals("archive", held.next(leaving = true, value = "spam"))
        assertEquals("archive", held.next(leaving = true, value = "trash"))
    }

    @Test
    fun leaving_is_marked_before_the_screen_closes() {
        val leaving = mutableStateOf(false)
        var seen = false
        leaving_action(leaving) { seen = leaving.value }()
        assertTrue(seen)
    }

    @Test
    fun the_spam_tag_needs_the_message_to_be_in_the_spam_list() {
        assertFalse(opened_from_spam_list(InboxUiState(current_folder = "spam"), "inbox-message"))
    }

    @Test
    fun the_message_screen_holds_its_state_while_it_closes() {
        assertFalse(screen.contains("is_spam_override"))
        assertTrue(screen.contains("val api_item = hold_while_leaving(leaving_state.value, email_id,"))
    }
}
