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

package org.astermail.android.ui.auth.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.auth.RecoveryUiState
import org.astermail.android.auth.RecoveryViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.auth.ForgotPasswordScreen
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
class RecoveryPrefillTest {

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

    private fun show(prefill_email: String, state: RecoveryUiState = RecoveryUiState()) {
        val model = mockk<RecoveryViewModel>(relaxed = true)
        every { model.state } returns MutableStateFlow(state)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                ForgotPasswordScreen(on_back = {}, on_submit = {}, prefill_email = prefill_email, view_model = model)
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun `the address typed on sign in is filled in`() {
        show("jane@aster.me")
        rule.onNodeWithText("jane").assertExists()
        rule.onNodeWithText("@aster.me", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an address with another ending is shown in full`() {
        show("jane@example.com")
        rule.onNodeWithText("jane@example.com").assertExists()
    }

    @Test
    fun `an address already entered in recovery wins`() {
        show("jane@aster.me", RecoveryUiState(email = "alex@aster.me"))
        rule.onNodeWithText("alex").assertExists()
        rule.onNodeWithText("jane").assertDoesNotExist()
    }
}
