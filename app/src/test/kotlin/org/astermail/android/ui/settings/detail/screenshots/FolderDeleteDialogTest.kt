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

package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import org.astermail.android.R
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.settings.detail.folder_delete_dialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderDeleteDialogTest : ComposeWindowTest() {

    private var plain_deletes = 0
    private val passwords = mutableListOf<String>()

    private fun show_dialog(is_protected: Boolean) = show {
        folder_delete_dialog(
            target = LabelItem(
                id = "folder-1",
                label_token = "token-1",
                is_password_protected = is_protected,
                password_set = is_protected,
            ),
            folder_name = "Taxes",
            has_subfolders = false,
            totp_enabled = false,
            purge_default = false,
            on_dismiss = {},
            on_delete = { plain_deletes++ },
            on_delete_protected = { password, _, _, _ -> passwords += password },
        )
    }

    private fun confirm() = tap(rule.onNode(hasText(text(R.string.delete)) and hasClickAction()))

    @Test
    fun `a locked folder asks for the account password`() {
        show_dialog(is_protected = true)
        type(rule.onNode(hasSetTextAction()), "account password")
        confirm()
        assertEquals(listOf("account password"), passwords)
        assertEquals(0, plain_deletes)
    }

    @Test
    fun `an ordinary folder only asks to confirm`() {
        show_dialog(is_protected = false)
        rule.onNodeWithTag("protected_delete_password").assertDoesNotExist()
        confirm()
        assertEquals(1, plain_deletes)
        assertEquals(emptyList<String>(), passwords)
    }
}
