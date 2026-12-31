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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.mail.invite_reply_from_row
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InviteReplyFromTest : ComposeWindowTest() {

    private val chosen = mutableListOf<String>()

    private fun show_row(options: List<String>) = show {
        invite_reply_from_row(
            address = "first@example.org",
            options = options,
            enabled = true,
            on_choose = { chosen += it },
        )
    }

    private fun chevron() = rule.onNodeWithTag("invite_card_reply_from_chevron", useUnmergedTree = true)

    @Test
    fun `several addresses show an arrow and open a menu`() {
        show_row(listOf("first@example.org", "second@example.org"))
        chevron().assertExists()

        tap(rule.onNodeWithTag("invite_card_reply_from"))
        rule.onNodeWithText("first@example.org").assertExists()
        tap(rule.onNodeWithText("second@example.org"))

        assertEquals(listOf("second@example.org"), chosen)
    }

    @Test
    fun `a single address shows no arrow`() {
        show_row(listOf("first@example.org"))
        chevron().assertDoesNotExist()
    }
}
