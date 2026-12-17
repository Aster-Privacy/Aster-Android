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

package org.astermail.android.ui.common.screenshots

import android.app.Application
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.copy_display_address_on_tap
import org.astermail.android.ui.common.signs_in_as_line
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
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressLineCopyTest {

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
    val compose_rule = createComposeRule()

    private fun clipboard_text(): String? {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    }

    @Test
    fun `tapping the aster address line copies only the aster address`() {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                signs_in_as_line(
                    display_email = "jane@janedoe.dev",
                    account_email = "jane@aster.cx",
                    color = Color.Gray,
                    font_size = 12.sp,
                )
            }
        }
        compose_rule.onNodeWithText("Aster address: jane@aster.cx").performClick()
        compose_rule.waitForIdle()
        assertEquals("jane@aster.cx", clipboard_text())
        compose_rule.onNodeWithContentDescription("Copy Aster address").assertIsDisplayed()
    }

    @Test
    fun `each header line copies its own address`() {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Column {
                    Text(
                        text = "jane@janedoe.dev",
                        maxLines = 1,
                        modifier = Modifier.copy_display_address_on_tap("jane@janedoe.dev", "jane@aster.cx"),
                    )
                    signs_in_as_line(
                        display_email = "jane@janedoe.dev",
                        account_email = "jane@aster.cx",
                        color = Color.Gray,
                        font_size = 12.sp,
                    )
                }
            }
        }
        compose_rule.onNodeWithContentDescription("Copy display address").performClick()
        compose_rule.waitForIdle()
        assertEquals("jane@janedoe.dev", clipboard_text())
        compose_rule.onNodeWithContentDescription("Copy Aster address").performClick()
        compose_rule.waitForIdle()
        assertEquals("jane@aster.cx", clipboard_text())
        compose_rule.onNodeWithContentDescription("Copy display address").performClick()
        compose_rule.waitForIdle()
        assertEquals("jane@janedoe.dev", clipboard_text())
    }
}
