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

package org.astermail.android.ui.search.screenshots

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.input.TextFieldValue
import org.astermail.android.ui.common.ComposeWindowTest
import org.astermail.android.ui.search.search_input_bar
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchClearFocusTest : ComposeWindowTest() {

    @Test
    fun `clearing the search puts the cursor back in the box`() {
        var typed by mutableStateOf(TextFieldValue("invoice"))
        show {
            val focus_requester = remember { FocusRequester() }
            search_input_bar(
                field_value = typed,
                on_field_change = { typed = it },
                show_placeholder = typed.text.isEmpty(),
                placeholder = "Search mail",
                show_clear = typed.text.isNotEmpty(),
                on_clear = { typed = TextFieldValue("") },
                on_back = {},
                focus_requester = focus_requester,
                operators = emptyList(),
                on_operators_change = {},
                on_submit = {},
            )
        }
        rule.onNode(hasSetTextAction()).assertIsNotFocused()

        tap(rule.onNodeWithTag("search_clear"))

        assertEquals("", typed.text)
        rule.onNode(hasSetTextAction()).assertIsFocused()
    }
}
