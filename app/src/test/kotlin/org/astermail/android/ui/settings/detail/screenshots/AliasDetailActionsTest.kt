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
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.AliasPreferences
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.settings.detail.alias_add_row
import org.astermail.android.ui.settings.detail.alias_blocked_reason_label
import org.astermail.android.ui.settings.detail.alias_danger_section
import org.astermail.android.ui.settings.detail.alias_delete_message
import org.astermail.android.ui.settings.detail.alias_receive_mail_row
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
class AliasDetailActionsTest {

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

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun show_alias(retained: Boolean) {
        val alias = AliasInfo(id = "a1", domain = "example.com", is_enabled = true, is_retained_primary = retained)
        rule.setContent {
            AsterTheme {
                Column {
                    alias_receive_mail_row(alias = alias, on_toggle = {})
                    alias_danger_section(alias = alias, on_delete = {})
                }
            }
        }
    }

    @Test
    fun the_original_address_cannot_be_turned_off_or_deleted() {
        show_alias(retained = true)

        rule.onNodeWithTag("alias_detail_enabled_toggle").assertIsNotEnabled()
        rule.onNodeWithText(text(R.string.alias_original_address_note)).assertExists()
        rule.onNodeWithText(text(R.string.delete_alias)).assertDoesNotExist()
    }

    @Test
    fun an_ordinary_alias_can_be_turned_off_and_deleted() {
        show_alias(retained = false)

        rule.onNodeWithTag("alias_detail_enabled_toggle").assertIsEnabled()
        rule.onNodeWithText(text(R.string.delete_alias)).assertExists()
    }

    @Test
    fun a_refused_sender_stays_in_the_box() {
        show_add_row(accepted = false)

        rule.onNode(hasSetTextAction()).performTextInput("bad@")
        rule.onNodeWithTag("sender_button").performClick()
        rule.waitForIdle()

        rule.onNode(hasSetTextAction()).assertTextContains("bad@")
    }

    @Test
    fun an_accepted_sender_clears_the_box() {
        show_add_row(accepted = true)

        rule.onNode(hasSetTextAction()).performTextInput("friend@example.com")
        rule.onNodeWithTag("sender_button").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("friend@example.com").assertDoesNotExist()
    }

    private fun show_add_row(accepted: Boolean) {
        rule.setContent {
            AsterTheme {
                alias_add_row(
                    placeholder = "Sender",
                    button_label = "Add",
                    test_tag = "sender",
                    enabled = true,
                    on_add = { accepted },
                )
            }
        }
    }

    @Test
    fun the_delete_message_matches_what_happens_to_the_alias() {
        assertEquals(R.string.alias_delete_confirm_trash, alias_delete_message(AliasPreferences()))
        assertEquals(R.string.alias_delete_confirm_trash, alias_delete_message(AliasPreferences(alias_delete_action = "trash")))
        assertEquals(R.string.alias_delete_confirm_message, alias_delete_message(AliasPreferences(alias_delete_action = "immediate")))
        assertEquals(R.string.alias_delete_confirm_message, alias_delete_message(null))
    }

    @Test
    fun every_blocked_reason_has_readable_text() {
        assertEquals(R.string.alias_blocked_reason_alias_disabled, alias_blocked_reason_label("alias_disabled"))
        assertEquals(R.string.alias_blocked_reason_blocked_sender, alias_blocked_reason_label("blocked_sender"))
        assertEquals(R.string.alias_blocked_reason_sender_pin, alias_blocked_reason_label("sender_pin"))
        assertEquals(R.string.alias_blocked_reason_alias_rule, alias_blocked_reason_label("alias_rule"))
        assertEquals(R.string.alias_pin_blocked, alias_blocked_reason_label("something_new"))
    }
}
