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

package org.astermail.android.ui.drawer.screenshots

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import org.astermail.android.R
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.drawer.remove_folder_lock_dialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoveFolderLockDialogTest : ComposeWindowTest() {

    private var closed = 0
    private val answers = mutableListOf<(Boolean, Boolean) -> Unit>()

    private fun submit(password: String) {
        type(rule.onNode(hasSetTextAction()), password)
        tap(rule.onAllNodes(hasText(text(R.string.remove_folder_lock)) and hasClickAction()).onLast())
    }

    private fun answer(ok: Boolean, wrong_password: Boolean) {
        rule.runOnIdle { answers.last()(ok, wrong_password) }
        settle()
    }

    @Test
    fun `a wrong password keeps the box open and says so`() {
        show {
            remove_folder_lock_dialog(
                folder_name = "Taxes",
                on_dismiss = { closed++ },
                on_remove = { _, on_result -> answers += on_result },
            )
        }

        submit("blue rivet")
        answer(ok = false, wrong_password = true)
        rule.onNodeWithText(text(R.string.folder_unlock_failed)).assertExists()
        assertEquals(0, closed)

        submit("blue river")
        rule.onNodeWithText(text(R.string.folder_unlock_failed)).assertDoesNotExist()
        answer(ok = true, wrong_password = false)
        assertEquals(1, closed)
    }
}
