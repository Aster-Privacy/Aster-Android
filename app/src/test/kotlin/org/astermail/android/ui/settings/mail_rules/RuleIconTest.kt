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

package org.astermail.android.ui.settings.mail_rules

import androidx.compose.ui.graphics.Color
import compose.icons.TablerIcons
import compose.icons.tablericons.Archive
import compose.icons.tablericons.Bolt
import compose.icons.tablericons.MailForward
import compose.icons.tablericons.Star
import compose.icons.tablericons.Trash
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.ui.mail.contrast_ratio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleIconTest {

    private val neutral = Color(0xFF777777)
    private val surfaces = listOf(Color.White, Color(0xFFF1F3F4), Color(0xFF121212), Color(0xFF303146))

    @Test
    fun icon_follows_the_first_action() {
        assertEquals(TablerIcons.Star.name, rule_icon(listOf(Action.Star, Action.Delete)).name)
        assertEquals(TablerIcons.Archive.name, rule_icon(listOf(Action.SkipInbox)).name)
        assertEquals(TablerIcons.Trash.name, rule_icon(listOf(Action.Delete)).name)
        assertEquals(TablerIcons.MailForward.name, rule_icon(listOf(Action.Forward("a@example.com"))).name)
    }

    @Test
    fun only_directional_icons_mirror_in_rtl() {
        assertTrue(rule_icon(listOf(Action.Forward("a@example.com"))).autoMirror)
        assertTrue(rule_icon(listOf(Action.AutoReply("t"))).autoMirror)
        assertTrue(field_icon(field_id.is_reply).autoMirror)
        assertTrue(field_icon(field_id.is_forward).autoMirror)
        assertFalse(rule_icon(listOf(Action.SkipInbox)).autoMirror)
        assertFalse(rule_icon(emptyList()).autoMirror)
    }

    @Test
    fun icon_falls_back_to_the_general_rule_icon() {
        assertEquals(TablerIcons.Bolt.name, rule_icon(emptyList()).name)
        assertEquals(TablerIcons.Bolt.name, rule_icon(listOf(Action.Unsupported)).name)
    }

    @Test
    fun missing_invalid_and_default_colors_stay_neutral() {
        for (color in listOf(null, "", "blue", "#3b82f6", "#3B82F6", " 3B82F6 ")) {
            assertEquals(neutral, rule_icon_tint(color, Color.White, neutral))
        }
    }

    @Test
    fun a_readable_color_is_kept() {
        assertEquals(Color(0xFFDC2626), rule_icon_tint("#DC2626", Color.White, neutral))
    }

    @Test
    fun every_color_is_readable_on_every_surface() {
        val colors = palette_colors + listOf("#ffffff", "#000000", "#ffff00", "#00ff00", "#1e1b4b")
        for (surface in surfaces) {
            for (color in colors.filter { it.lowercase() != "#3b82f6" }) {
                val tint = rule_icon_tint(color, surface, neutral)
                assertTrue("$color on $surface", contrast_ratio(tint, surface) >= 3.0)
            }
        }
    }
}
