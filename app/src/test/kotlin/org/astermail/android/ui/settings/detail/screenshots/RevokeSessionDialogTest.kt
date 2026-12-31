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
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import org.astermail.android.R
import org.astermail.android.api.settings.SessionInfo
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.settings.detail.revoke_session_dialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RevokeSessionDialogTest : ComposeWindowTest() {

    @Test
    fun `the question names the device`() {
        var confirmed = 0
        show {
            revoke_session_dialog(
                session = SessionInfo(id = "s1", browser = "Firefox on Windows", os = "Windows"),
                on_dismiss = {},
                on_confirm = { confirmed++ },
            )
        }
        rule.onNodeWithText("Firefox on Windows", substring = true).assertExists()
        tap(rule.onAllNodes(hasText(text(R.string.sign_out)) and hasClickAction()).onLast())
        assertEquals(1, confirmed)
    }
}
