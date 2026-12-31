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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.gmail_setup_wizard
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
class GmailSetupErrorTest {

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

    @Test
    fun `the last step shows why gmail could not be connected`() {
        val next = ApplicationProvider.getApplicationContext<Application>().getString(R.string.next)
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                gmail_setup_wizard(
                    email = "ada@gmail.com",
                    password = "abcd efgh ijkl mnop",
                    on_email_change = {},
                    on_password_change = {},
                    on_dismiss = {},
                    on_connect = {},
                    is_submitting = false,
                    error = "It did not work",
                )
            }
        }
        rule.waitForIdle()
        repeat(4) {
            rule.onAllNodesWithText("It did not work").assertCountEquals(0)
            rule.onNodeWithText(next).performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
        }
        rule.onAllNodesWithText("It did not work", useUnmergedTree = true).assertCountEquals(1)
    }
}
