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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.open_storage_upgrade
import org.astermail.android.ui.settings.detail.storage_browser_note
import org.astermail.android.ui.upgrade.UpgradeReason
import org.astermail.android.ui.upgrade.UpgradeStore
import org.junit.After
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
class StorageUpgradeTest {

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

    @After
    fun close_upgrade() = UpgradeStore.close()

    @Test
    fun almost_full_storage_does_not_open_the_full_storage_sheet() {
        open_storage_upgrade(over_limit = false, almost_full_message = "Almost full")

        assertEquals(UpgradeReason.Feature, UpgradeStore.state.value.reason)
        assertEquals("Almost full", UpgradeStore.state.value.server_message)
    }

    @Test
    fun full_storage_opens_the_full_storage_sheet() {
        open_storage_upgrade(over_limit = true, almost_full_message = "Almost full")

        assertEquals(UpgradeReason.StorageFull, UpgradeStore.state.value.reason)
    }

    @Test
    fun a_play_install_is_not_sent_to_the_browser() {
        rule.setContent { AsterTheme { Column { storage_browser_note(play_install = true) } } }

        rule.onNodeWithText(text(R.string.buy_more_storage_note)).assertDoesNotExist()
    }

    @Test
    fun other_installs_keep_the_browser_note() {
        rule.setContent { AsterTheme { Column { storage_browser_note(play_install = false) } } }

        rule.onNodeWithText(text(R.string.buy_more_storage_note)).assertExists()
    }
}
