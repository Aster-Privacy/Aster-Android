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

package org.astermail.android.ui.settings.detail

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.onNodeWithText
import org.astermail.android.ui.common.ComposeWindowTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SectionHeadingCaseTest : ComposeWindowTest() {

    @Test
    fun `settings headings keep their normal letters`() {
        show {
            Column {
                section_label("Your aliases")
                choice_group_title("Swipe left")
                section_header_action(title = "Recent items", action_label = "Clear", enabled = true, on_click = {})
                filters_list_header(label = "Blocked senders", count = 2)
            }
        }
        for (heading in listOf("Your aliases", "Swipe left", "Recent items", "Blocked senders")) {
            rule.onNodeWithText(heading).assertExists()
            rule.onNodeWithText(heading.uppercase()).assertDoesNotExist()
        }
    }
}
