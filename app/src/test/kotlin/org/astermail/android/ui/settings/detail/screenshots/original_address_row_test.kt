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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.alias_list_row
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
class original_address_row_test {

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

    private fun show(retained: Boolean) {
        val alias = AliasInfo(id = "kept", domain = "aster.cx", is_enabled = true, is_retained_primary = retained)
        compose_rule.setContent {
            AsterTheme {
                alias_list_row(
                    alias = alias,
                    idx = 0,
                    last_index = 0,
                    context = LocalContext.current,
                    on_toggle = {},
                    on_delete = {},
                )
            }
        }
    }

    @Test
    fun the_kept_original_address_is_labeled() {
        show(retained = true)

        compose_rule.onNodeWithTag("alias_original_address_kept", useUnmergedTree = true).assertExists()
    }

    @Test
    fun an_ordinary_alias_is_not_labeled() {
        show(retained = false)

        compose_rule.onNodeWithTag("alias_original_address_kept", useUnmergedTree = true).assertDoesNotExist()
    }
}
