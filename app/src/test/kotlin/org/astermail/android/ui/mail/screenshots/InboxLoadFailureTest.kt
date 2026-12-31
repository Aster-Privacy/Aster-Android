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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.empty_filter_state
import org.astermail.android.ui.mail.inbox_error_state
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
class InboxLoadFailureTest {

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

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    @Test
    fun a_failed_inbox_says_the_mail_did_not_load() {
        rule.setContent { AsterTheme { inbox_error_state("x") {} } }

        rule.onNodeWithText(text(R.string.inbox_load_failed_title)).assertExists()
        rule.onNodeWithText(text(R.string.something_went_wrong)).assertDoesNotExist()
    }

    @Test
    fun the_older_messages_button_stays_while_it_loads() {
        rule.mainClock.autoAdvance = false
        rule.setContent { AsterTheme { empty_filter_state(on_clear = {}, on_load_more = {}, is_loading_more = true) } }

        rule.onNodeWithTag("filter_load_more").assertExists().assertIsNotEnabled()
    }

    @Test
    fun the_older_messages_button_can_be_tapped_when_idle() {
        rule.setContent { AsterTheme { empty_filter_state(on_clear = {}, on_load_more = {}, is_loading_more = false) } }

        rule.onNodeWithTag("filter_load_more").assertIsEnabled()
    }
}
