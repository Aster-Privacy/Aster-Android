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

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import org.astermail.android.design.components.AsterTextField
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.astermail.android.design.AsterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecoveryEmailInputInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun typing_and_bulk_input_reach_the_email_editor() {
        val editor = TextFieldState()
        var submitted: String? = null
        compose.setContent {
            AsterTheme {
                AsterTextField(
                    editor = editor,
                    keyboard_options = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboard_actions = KeyboardActions(onDone = { submitted = editor.text.toString() }),
                )
            }
        }

        val field = compose.onNode(hasSetTextAction())
        field.performClick().assertIsFocused()
        field.performTextInput("a")
        field.performTextInput("b")
        field.assertTextEquals("ab")
        field.performTextClearance()
        compose.runOnIdle { assertEquals("", editor.text.toString()) }
        field.performTextReplacement("new@example.org")
        field.assertTextEquals("new@example.org")
        field.performImeAction()
        compose.runOnIdle { assertEquals("new@example.org", submitted) }
    }
}
