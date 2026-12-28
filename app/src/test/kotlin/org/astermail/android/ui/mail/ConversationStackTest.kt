// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.dark_semantic_colors
import org.astermail.android.design.light_semantic_colors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    @Test
    fun single_emails_have_no_cards_behind_them() {
        assertEquals(0, conversation_stack_depth(0))
        assertEquals(0, conversation_stack_depth(1))
        assertEquals(0.dp, conversation_stack_height(1))
    }

    @Test
    fun conversations_show_one_card_for_two_emails_and_two_for_more() {
        assertEquals(1, conversation_stack_depth(2))
        assertEquals(2, conversation_stack_depth(3))
        assertEquals(2, conversation_stack_depth(250))
        assertEquals(4.dp, conversation_stack_height(2))
        assertEquals(8.dp, conversation_stack_height(3))
    }

    @Test
    fun cards_stand_out_from_the_row_and_the_page_in_light_and_dark() {
        for (colors in listOf(light_semantic_colors, dark_semantic_colors)) {
            val row = inbox_row_surface_color(colors)
            val front = conversation_stack_color(row, colors, 1)
            val back = conversation_stack_color(row, colors, 2)
            assertEquals(4, setOf(row, front, back, colors.bg_primary).size)
        }
    }

    @Test
    fun cards_keep_the_chosen_transparency_under_an_image_theme() {
        val themed = dark_semantic_colors.copy(is_glass = true, glass_opacity = 0.38f)
        val row = inbox_row_surface_color(themed)
        assertEquals(row.alpha, conversation_stack_color(row, themed, 1).alpha, 0.01f)
        assertEquals(row.alpha, conversation_stack_color(row, themed, 2).alpha, 0.01f)
    }

    @Test
    fun cards_follow_the_selected_colour() {
        val selected = inbox_card_selected_color(dark_semantic_colors)
        assertNotEquals(
            conversation_stack_color(inbox_row_surface_color(dark_semantic_colors), dark_semantic_colors, 1),
            conversation_stack_color(selected, dark_semantic_colors, 1),
        )
    }

    @Test
    fun remembered_row_height_leaves_out_the_cards_above() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        compose_rule.setContent {
            val record = remember_row_height_recorder()
            record(0, 176, conversation_stack_height(3))
            record(1, 168, conversation_stack_height(2))
            record(2, 176, conversation_stack_height(3))
            record(3, 160, conversation_stack_height(1))
        }
        compose_rule.waitForIdle()
        assertEquals(160, read_skeleton_first_row_height(context))
        assertEquals(160, read_skeleton_row_height(context))
    }
}
