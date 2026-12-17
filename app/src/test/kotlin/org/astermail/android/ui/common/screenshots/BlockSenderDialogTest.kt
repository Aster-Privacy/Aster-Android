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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.settings.BlockMode
import org.astermail.android.settings.normalize_block_sender
import org.astermail.android.ui.mail.BlockSenderChoice
import org.astermail.android.ui.mail.block_sender_dialog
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
class BlockSenderDialogTest {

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

    private var default_mode by mutableStateOf(BlockMode.spam)
    private var confirmed: BlockSenderChoice? = null

    private fun show_dialog() {
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                block_sender_dialog(
                    target = normalize_block_sender("spam@example.com")!!,
                    default_mode = default_mode,
                    existing_count = null,
                    on_dismiss = {},
                    on_confirm = { confirmed = it },
                )
            }
        }
    }

    private fun confirm() {
        val label = ApplicationProvider.getApplicationContext<Application>().getString(R.string.block)
        compose_rule.onNodeWithText(label).performClick()
        compose_rule.waitForIdle()
    }

    @Test
    fun `a chosen mode stays when the saved default loads late`() {
        show_dialog()
        compose_rule.onNodeWithTag("block_mode_block").performClick()
        compose_rule.runOnIdle { default_mode = BlockMode.block }
        compose_rule.runOnIdle { default_mode = BlockMode.spam }
        confirm()
        assertEquals(BlockMode.block, confirmed?.mode)
    }

    @Test
    fun `the saved default applies when nothing was chosen`() {
        show_dialog()
        compose_rule.runOnIdle { default_mode = BlockMode.block }
        confirm()
        assertEquals(BlockMode.block, confirmed?.mode)
    }
}
