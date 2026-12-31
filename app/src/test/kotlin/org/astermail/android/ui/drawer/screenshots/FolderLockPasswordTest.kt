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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.drawer.folder_password_dialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderLockPasswordTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val info = ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = app.packageName
            }
            shadowOf(app.packageManager).addOrUpdateActivity(info)
        }
    }

    @get:Rule(order = 1)
    val rule = createComposeRule()

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun settle() {
        repeat(20) {
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
        }
    }

    private val confirmed = mutableListOf<String>()

    private fun show(needs_confirm: Boolean) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                folder_password_dialog(
                    title = "Lock folder",
                    message = "Choose a password",
                    confirm_label = "Apply",
                    needs_confirm = needs_confirm,
                    on_dismiss = {},
                    on_confirm = { confirmed += it },
                )
            }
        }
        settle()
    }

    private fun fields() = rule.onAllNodes(hasSetTextAction())

    private fun type(index: Int, value: String) {
        fields()[index].performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(value)) }
        settle()
    }

    private fun apply_button() = rule.onNode(hasText("Apply") and hasClickAction())

    @Test
    fun `a new folder password has to be typed twice`() {
        show(needs_confirm = true)
        fields().assertCountEquals(2)

        type(0, "blue river")
        apply_button().assertIsNotEnabled()
        type(1, "blue rivet")
        apply_button().assertIsNotEnabled()
        type(1, "blue river")
        apply_button().assertIsEnabled()

        apply_button().performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(listOf("blue river"), confirmed)
    }

    @Test
    fun `an existing folder password is typed once`() {
        show(needs_confirm = false)
        fields().assertCountEquals(1)

        type(0, "blue river")
        apply_button().assertIsEnabled()
    }
}
