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
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.encryption_behavior_row
import org.astermail.android.ui.settings.detail.wkd_publish_row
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
class EncryptionUnknownTest {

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

    private fun show_behavior(unknown: Boolean, checked: Boolean?) {
        rule.setContent {
            AsterTheme {
                Column {
                    encryption_behavior_row(
                        title = "Encrypt by default",
                        subtitle = "Subtitle",
                        info_title = "Info",
                        info_description = "Description",
                        checked = checked,
                        unknown = unknown,
                        on_change = {},
                    )
                }
            }
        }
    }

    @Test
    fun an_unknown_setting_is_not_drawn_as_off() {
        show_behavior(unknown = true, checked = null)

        rule.onNode(isToggleable()).assertDoesNotExist()
        rule.onNodeWithText("Encrypt by default").assertDoesNotExist()
    }

    @Test
    fun a_known_setting_keeps_its_switch() {
        show_behavior(unknown = false, checked = false)

        rule.onNode(isToggleable()).assertIsOff()
    }

    @Test
    fun an_unknown_published_key_offers_a_retry() {
        var retries = 0
        rule.setContent {
            AsterTheme {
                Column { wkd_publish_row(published = null, load_failed = true, on_retry = { retries++ }, on_change = {}) }
            }
        }

        rule.onNode(isToggleable()).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.retry)).performClick()
        rule.waitForIdle()

        assertEquals(1, retries)
    }
}
