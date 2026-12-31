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

package org.astermail.android.ui.compose.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.compose.ExpiringSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class ExpiringSheetChangeTest {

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

    private val day_ms = 24L * 3_600_000L
    private val typed = "Winter-Lantern-42"
    private var picked: Pair<Long, String?>? = null

    @OptIn(ExperimentalMaterial3Api::class)
    private fun show(expires_ms: Long) {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                ExpiringSheet(
                    on_close = {},
                    on_pick = { expires_epoch_ms, _, password -> picked = expires_epoch_ms to password },
                    initial_expires_ms = expires_ms,
                    initial_password = typed,
                )
            }
        }
        rule.waitForIdle()
    }

    private fun accept() {
        rule.onNodeWithText(text(R.string.accept)).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    @Test
    fun `a new time keeps the password`() {
        show(System.currentTimeMillis() + day_ms)
        rule.onNodeWithText(text(R.string.expires_in_hour)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        accept()
        assertEquals(typed, picked?.second)
        assertTrue(picked!!.first < System.currentTimeMillis() + day_ms / 2)
    }

    @Test
    fun `the sheet opens on the time already set`() {
        val expires_ms = System.currentTimeMillis() + day_ms
        show(expires_ms)
        accept()
        assertEquals(expires_ms to typed, picked)
    }
}
