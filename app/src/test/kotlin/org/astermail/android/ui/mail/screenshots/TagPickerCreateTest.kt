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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.api.tags.TagItem
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.tag_picker_sheet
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
@Config(sdk = [35], qualifiers = "w411dp-h1300dp-xhdpi", application = Application::class)
class TagPickerCreateTest {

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

    private val created = mutableListOf<String>()
    private val picked = mutableListOf<String>()
    private var closes = 0

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun tag(name: String) = TagItem(
        id = name,
        tag_token = name,
        encrypted_name = name,
        name_nonce = "",
        encrypted_color = "#3b82f6",
    )

    private fun show(items: List<TagItem>, applied: Set<String> = emptySet()) {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                tag_picker_sheet(
                    title = text(R.string.edit_labels),
                    empty_message = text(R.string.no_labels_yet),
                    items = items,
                    on_close = { closes += 1 },
                    on_pick = { picked += it.tag_token },
                    applied_tokens = applied,
                    on_create = { name, _, _, _ -> created += name },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun a_label_can_be_created_when_none_exist() {
        show(emptyList())
        rule.onNodeWithText(text(R.string.no_labels_yet)).assertExists()

        rule.onNodeWithText(text(R.string.create_label)).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("Travel")
        rule.onNodeWithText(text(R.string.create)).performClick()
        rule.waitForIdle()

        assertEquals(listOf("Travel"), created)
        assertEquals(0, closes)
    }

    @Test
    fun a_label_name_already_in_use_is_refused() {
        show(listOf(tag("Work")))
        rule.onNodeWithText(text(R.string.create_label)).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("work")
        rule.waitForIdle()

        rule.onNodeWithText(text(R.string.label_name_taken)).assertExists()
        assertEquals(emptyList<String>(), created)
    }

    @Test
    fun several_labels_can_be_picked_and_none_can_be_deleted() {
        show(listOf(tag("Work"), tag("Travel")))
        rule.onNodeWithText("Work").performClick()
        rule.onNodeWithText("Travel").performClick()

        assertEquals(listOf("Work", "Travel"), picked)
        assertEquals(0, closes)
        rule.onNodeWithContentDescription(text(R.string.delete_label)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.delete_label)).assertDoesNotExist()
    }

    @Test
    fun screen_readers_hear_which_labels_are_applied() {
        show(listOf(tag("Work"), tag("Travel")), applied = setOf("Work"))
        val is_checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

        rule.onNodeWithText("Work").assert(is_checkbox).assertIsOn()
        rule.onNodeWithText("Travel").assert(is_checkbox).assertIsOff()
    }
}
