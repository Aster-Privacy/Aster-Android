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

package org.astermail.android.ui.security.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.security.lock_sign_out_link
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
class LockSignOutTest {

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

    private var signed_out = 0

    private fun ask() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                lock_sign_out_link(label = text(R.string.app_lock_forgot_pin), on_sign_out = { signed_out += 1 })
            }
        }
        settle()
        tap(R.string.app_lock_forgot_pin)
    }

    private fun tap(res: Int) {
        rule.onAllNodes(hasText(text(res)) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    @Test
    fun `a forgotten pin explains and asks before signing out`() {
        ask()
        assertEquals(0, signed_out)
        rule.onNodeWithText(text(R.string.app_lock_sign_out_message)).assertExists()

        tap(R.string.sign_out)
        assertEquals(1, signed_out)
    }

    @Test
    fun `cancel keeps the accounts signed in`() {
        ask()
        tap(R.string.cancel)

        assertEquals(0, signed_out)
        rule.onNodeWithText(text(R.string.app_lock_sign_out_message)).assertDoesNotExist()
    }
}
