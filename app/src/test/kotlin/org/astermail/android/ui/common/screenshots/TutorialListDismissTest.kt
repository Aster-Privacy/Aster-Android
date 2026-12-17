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

package org.astermail.android.ui.common.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.onboarding_checklist_card
import org.astermail.android.ui.common.tutorial_list_dismiss_tag
import org.astermail.android.ui.common.tutorial_list_toggle_tag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TutorialListDismissTest {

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

    private val tasks = mapOf(
        "recovery_method" to false,
        "import_mail" to false,
        "install_app" to false,
        "first_email" to false,
    )

    private var dismissed = 0
    private var toggled = 0

    private fun render(is_open: Boolean) {
        compose_rule.setContent {
            AsterTheme {
                onboarding_checklist_card(
                    tasks = tasks,
                    on_task = {},
                    on_dismiss = { dismissed += 1 },
                    is_open = is_open,
                    on_toggle = { toggled += 1 },
                )
            }
        }
    }

    @Test
    fun close_button_hides_the_list_permanently() {
        render(is_open = true)

        compose_rule.onNodeWithContentDescription("Permanently hide tutorial list").assertIsDisplayed()
        compose_rule.onNodeWithTag(tutorial_list_dismiss_tag).performClick()

        assertEquals(1, dismissed)
        assertEquals(0, toggled)
    }

    @Test
    fun close_button_also_hides_a_collapsed_list_permanently() {
        render(is_open = false)

        compose_rule.onNodeWithTag(tutorial_list_dismiss_tag).performClick()

        assertEquals(1, dismissed)
        assertEquals(0, toggled)
    }

    @Test
    fun header_still_toggles_without_dismissing() {
        render(is_open = true)

        compose_rule.onNodeWithTag(tutorial_list_toggle_tag).performClick()

        assertEquals(1, toggled)
        assertEquals(0, dismissed)
    }
}
