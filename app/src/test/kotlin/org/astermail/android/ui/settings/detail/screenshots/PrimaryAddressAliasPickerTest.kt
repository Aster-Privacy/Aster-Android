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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.primary_address_alias_picker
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class PrimaryAddressAliasPickerTest {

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

    private var chosen by mutableStateOf<String?>(null)

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun aliases(count: Int) = (1..count).map { "alias$it@example.com" }

    private fun show_picker(count: Int) {
        rule.setContent {
            AsterTheme {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    primary_address_alias_picker(
                        aliases = aliases(count),
                        selected = chosen,
                        on_select = { chosen = it },
                    )
                }
            }
        }
    }

    private fun open_picker() {
        rule.onNodeWithTag("primary_alias_trigger").performClick()
        rule.waitForIdle()
    }

    @Test
    fun aliases_stay_hidden_until_the_picker_opens() {
        show_picker(30)

        rule.onNodeWithText(text(R.string.address_change_choose_alias)).assertIsDisplayed()
        rule.onAllNodesWithText("alias1@example.com").assertCountEquals(0)

        open_picker()

        rule.onNodeWithText("alias1@example.com").assertIsDisplayed()
    }

    @Test
    fun choosing_an_alias_closes_the_list_and_shows_it() {
        show_picker(3)
        open_picker()

        rule.onNodeWithText("alias2@example.com").performClick()
        rule.waitForIdle()

        assertEquals("alias2@example.com", chosen)
        rule.onNodeWithTag("primary_alias_trigger").assertTextContains("alias2@example.com")
        rule.onAllNodesWithTag("primary_alias_list", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun a_long_list_scrolls_inside_a_limited_height() {
        show_picker(60)
        open_picker()

        val height = rule.onNodeWithTag("primary_alias_list", useUnmergedTree = true).getUnclippedBoundsInRoot().height
        assertTrue("$height", height <= 257.dp)

        rule.onNodeWithText("alias60@example.com").assertIsNotDisplayed()
        repeat(40) {
            rule.onNodeWithTag("primary_alias_list", useUnmergedTree = true).performTouchInput { swipeUp() }
            rule.waitForIdle()
        }
        rule.onNodeWithText("alias60@example.com").assertIsDisplayed()
        rule.onNodeWithTag("primary_alias_search", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun search_appears_only_above_eight_aliases() {
        show_picker(8)
        open_picker()

        rule.onNodeWithText("alias8@example.com").assertExists()
        rule.onAllNodesWithTag("primary_alias_search", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun search_narrows_the_list_and_clears_when_it_closes() {
        show_picker(9)
        open_picker()

        rule.onNode(hasSetTextAction()).performTextInput(" ALIAS7 ")
        rule.waitForIdle()
        rule.onNodeWithText("alias7@example.com").assertIsDisplayed()
        rule.onAllNodesWithText("alias1@example.com").assertCountEquals(0)

        rule.onNodeWithText("alias7@example.com").performClick()
        rule.waitForIdle()
        open_picker()

        rule.onNodeWithText("alias1@example.com").assertExists()
    }

    @Test
    fun search_without_a_match_says_so() {
        show_picker(9)
        open_picker()

        rule.onNode(hasSetTextAction()).performTextInput("nothing")
        rule.waitForIdle()

        rule.onNodeWithText(text(R.string.mail_rules_no_alias_matches)).assertIsDisplayed()
    }
}
