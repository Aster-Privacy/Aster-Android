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
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.auth.RecoveryStep
import org.astermail.android.auth.RecoveryUiState
import org.astermail.android.auth.RecoveryViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.auth.ForgotPasswordScreen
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
class RecoveryBackTest {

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

    private val model = mockk<RecoveryViewModel>(relaxed = true)
    private val code = "ASTER-7K2M-QW9P-X4TB-R8NC"
    private var left = 0
    private lateinit var dispatcher: OnBackPressedDispatcher

    private fun show(state: RecoveryUiState) {
        every { model.state } returns MutableStateFlow(state)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            BackHandler { left += 1 }
            AsterTheme(use_dark_theme = false) {
                ForgotPasswordScreen(on_back = { left += 1 }, on_submit = {}, view_model = model)
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun press_back() {
        rule.runOnIdle { dispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun `back keeps the new recovery codes on screen`() {
        show(RecoveryUiState(step = RecoveryStep.new_codes, email = "alex@aster.me", new_codes = listOf(code)))
        press_back()
        assertEquals(0, left)
        rule.onNodeWithText(code).assertExists()
    }

    @Test
    fun `back does nothing while the account is being recovered`() {
        show(RecoveryUiState(step = RecoveryStep.processing, email = "alex@aster.me"))
        press_back()
        assertEquals(0, left)
        verify(exactly = 0) { model.go_back() }
    }

    @Test
    fun `back on the password page goes back one page`() {
        show(RecoveryUiState(step = RecoveryStep.password, email = "alex@aster.me"))
        press_back()
        assertEquals(0, left)
        verify(exactly = 1) { model.go_back() }
    }

    @Test
    fun `back on the first page leaves once`() {
        show(RecoveryUiState(step = RecoveryStep.email))
        press_back()
        assertEquals(1, left)
    }
}
