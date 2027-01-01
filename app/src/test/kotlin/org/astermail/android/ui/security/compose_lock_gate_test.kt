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

package org.astermail.android.ui.security

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.compose_lock_gate
import org.astermail.android.design.AsterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class compose_lock_gate_test {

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

    private var is_locked by mutableStateOf(true)
    private var is_signing_out by mutableStateOf(false)

    private fun show() {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                compose_lock_gate(
                    is_locked = is_locked,
                    is_revealing = false,
                    is_signing_out = is_signing_out,
                    background_argb = 0,
                    lock_screen = { Text("lock") },
                    hosts = {},
                ) { Text("draft") }
            }
        }
    }

    private fun assert_shown(draft: Int, lock: Int) {
        rule.waitForIdle()
        rule.onAllNodesWithText("draft").assertCountEquals(draft)
        rule.onAllNodesWithText("lock").assertCountEquals(lock)
    }

    @Test
    fun the_draft_stays_hidden_when_signing_out_opens_the_lock() {
        show()
        assert_shown(draft = 0, lock = 1)

        is_signing_out = true
        is_locked = false
        assert_shown(draft = 0, lock = 0)
    }

    @Test
    fun unlocking_shows_the_draft() {
        show()
        is_locked = false
        assert_shown(draft = 1, lock = 0)
    }
}
