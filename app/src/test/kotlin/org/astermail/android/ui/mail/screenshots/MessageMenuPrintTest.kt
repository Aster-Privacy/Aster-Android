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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import org.astermail.android.R
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.action_menu_sheet
import org.astermail.android.ui.mail.message_or_last
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageMenuPrintTest : ComposeWindowTest() {

    private var prints = 0
    private var details = 0

    private fun show_menu(for_message: Boolean) = show {
        action_menu_sheet(
            expanded = true,
            on_close = {},
            on_reply = {},
            on_reply_all = {},
            on_forward = {},
            on_star = {},
            is_starred = false,
            on_mark_unread = {},
            on_archive = {},
            on_trash = {},
            on_spam = {},
            on_print = if (for_message) ({ prints++ }) else null,
            on_message_details = if (for_message) ({ details++ }) else null,
        )
    }

    private fun message(id: String) = ThreadMessage(
        id = id,
        sender_name = "Shop",
        sender_email = "shop@example.org",
        to_label = "me",
        timestamp = 0L,
        body = "Receipt",
    )

    @Test
    fun `a message can be printed and inspected from its own menu`() {
        show_menu(for_message = true)
        tap(rule.onNode(hasText(text(R.string.print)) and hasClickAction()))
        tap(rule.onNode(hasText(text(R.string.message_details)) and hasClickAction()))
        assertEquals(1, prints)
        assertEquals(1, details)
    }

    @Test
    fun `the conversation menu leaves both to the top menu`() {
        show_menu(for_message = false)
        rule.onNodeWithText(text(R.string.print)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.message_details)).assertDoesNotExist()
    }

    @Test
    fun `details show the chosen message and fall back to the newest`() {
        val messages = listOf(message("first"), message("second"), message("third"))
        assertEquals("first", message_or_last(messages, "first")?.id)
        assertEquals("third", message_or_last(messages, null)?.id)
        assertNull(message_or_last(emptyList(), "first"))
    }
}
