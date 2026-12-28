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
package org.astermail.android.ui.mail

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class ConversationStackTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) = register_compose_activity()
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun stacking_is_off_until_the_user_turns_it_on() {
        context.getSharedPreferences("aster_conversation_stack", 0).edit().clear().commit()
        conversation_stack_pref.load(context)
        assertFalse(conversation_stack_pref.enabled.value)
        conversation_stack_pref.set(context, true)
        conversation_stack_pref.load(context)
        assertTrue(conversation_stack_pref.enabled.value)
        conversation_stack_pref.set(context, false)
    }

    @Test
    fun nothing_is_stacked_while_the_setting_is_off() {
        for (count in listOf(1, 2, 3, 250)) {
            assertEquals(0, conversation_stack_depth(count, enabled = false))
            assertEquals(0.dp, conversation_stack_height(count, enabled = false))
        }
    }

    @Test
    fun single_emails_have_no_cards_behind_them() {
        assertEquals(0, conversation_stack_depth(0, enabled = true))
        assertEquals(0, conversation_stack_depth(1, enabled = true))
        assertEquals(0.dp, conversation_stack_height(1, enabled = true))
    }

    @Test
    fun conversations_show_one_card_for_two_emails_and_two_for_more() {
        assertEquals(1, conversation_stack_depth(2, enabled = true))
        assertEquals(2, conversation_stack_depth(3, enabled = true))
        assertEquals(2, conversation_stack_depth(250, enabled = true))
        assertEquals(11.dp, conversation_stack_height(2, enabled = true))
        assertEquals(20.dp, conversation_stack_height(3, enabled = true))
    }

    @Test
    fun remembered_row_height_leaves_out_the_cards_above() {
        compose_rule.setContent {
            val record = remember_row_height_recorder()
            record(0, 200, conversation_stack_height(3, enabled = true))
            record(1, 182, conversation_stack_height(2, enabled = true))
            record(2, 200, conversation_stack_height(3, enabled = true))
            record(3, 160, conversation_stack_height(1, enabled = true))
        }
        compose_rule.waitForIdle()
        assertEquals(160, read_skeleton_first_row_height(context))
        assertEquals(160, read_skeleton_row_height(context))
    }
}
