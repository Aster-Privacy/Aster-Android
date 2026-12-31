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

package org.astermail.android.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class toast_position_test {
    @Test
    fun top_values_map_to_the_top_edge() {
        listOf("top", "top-left", "top-right", "top-center", "  top  ").forEach {
            assertEquals(it, ToastEdge.top, toast_edge_for(it))
        }
    }

    @Test
    fun every_other_value_maps_to_the_bottom_edge() {
        listOf("bottom", "bottom-center", "bottom-left", "bottom-right", "middle", "", "  ", "sideways", null).forEach {
            assertEquals(it.toString(), ToastEdge.bottom, toast_edge_for(it))
        }
    }

    @Test
    fun the_toast_clears_the_compose_button_when_no_bar_is_shown() {
        assertEquals(216, toast_clearance_above(minimum_px = 216, tallest_bar_px = 0, navigation_px = 72, bottom_inset_px = 72))
    }

    @Test
    fun the_toast_moves_above_a_taller_bottom_bar() {
        assertEquals(324, toast_clearance_above(minimum_px = 216, tallest_bar_px = 324, navigation_px = 72, bottom_inset_px = 72))
        assertEquals(216, toast_clearance_above(minimum_px = 216, tallest_bar_px = 180, navigation_px = 72, bottom_inset_px = 72))
    }

    @Test
    fun a_bar_behind_the_keyboard_adds_no_extra_room() {
        assertEquals(216, toast_clearance_above(minimum_px = 216, tallest_bar_px = 324, navigation_px = 72, bottom_inset_px = 900))
    }

    @Test
    fun the_bottom_window_leaves_room_for_the_inset_and_the_bar() {
        val spec = toast_window_spec_for(ToastEdge.bottom, status_top_px = 80, bottom_inset_px = 72, clearance_px = 324, band_px = 400)
        assertEquals(796, spec.height_px)
        assertEquals(72, spec.offset_px)
        assertEquals(324, spec.clearance_px)
    }

    @Test
    fun the_top_window_ignores_the_bottom_bar() {
        val spec = toast_window_spec_for(ToastEdge.top, status_top_px = 80, bottom_inset_px = 72, clearance_px = 324, band_px = 400)
        assertEquals(480, spec.height_px)
        assertEquals(80, spec.offset_px)
        assertEquals(0, spec.clearance_px)
    }

    @Test
    fun an_action_toast_stays_on_one_line_unless_it_asks_for_more() {
        assertEquals(2, toast_message_lines(TopToastState(message = "a")))
        assertEquals(1, toast_message_lines(TopToastState(message = "a", undo_label = "b")))
        assertEquals(6, toast_message_lines(TopToastState(message = "a", undo_label = "b", message_lines = 6)))
    }

    @Test
    fun the_action_moves_below_the_text_only_for_a_long_message() {
        assertFalse(toast_action_is_stacked(TopToastState(message = "a", message_lines = 6)))
        assertFalse(toast_action_is_stacked(TopToastState(message = "a", undo_label = "b", on_undo = {})))
        assertTrue(toast_action_is_stacked(TopToastState(message = "a", undo_label = "b", on_undo = {}, message_lines = 6)))
    }

    @Test
    fun the_default_is_the_bottom_edge() {
        assertEquals("bottom-center", default_toast_position)
        assertEquals(ToastEdge.bottom, toast_edge_for(default_toast_position))
    }

    @Test
    fun the_picker_shows_only_top_and_bottom() {
        assertEquals(listOf("top", "bottom-center"), toast_position_choices)
        assertEquals("top", toast_position_choice_for("top-right"))
        assertEquals("bottom-center", toast_position_choice_for("bottom-left"))
        assertEquals("bottom-center", toast_position_choice_for("unknown"))
    }

    @Test
    fun picking_the_same_edge_keeps_the_stored_value() {
        assertEquals("top-left", toast_position_after_pick("top-left", "top"))
        assertEquals("bottom-right", toast_position_after_pick("bottom-right", "bottom-center"))
        assertEquals("middle", toast_position_after_pick("middle", "bottom-center"))
    }

    @Test
    fun picking_the_other_edge_writes_the_plain_choice() {
        assertEquals("top", toast_position_after_pick("bottom-right", "top"))
        assertEquals("bottom-center", toast_position_after_pick("top-left", "bottom-center"))
        assertEquals("top", toast_position_after_pick(null, "top"))
    }

    @Test
    fun an_unknown_pick_changes_nothing() {
        assertEquals("top-left", toast_position_after_pick("top-left", "left"))
    }

    @Test
    fun toasts_hide_past_their_own_edge() {
        assertEquals(-124f, toast_hidden_offset(ToastEdge.top, 100f, 24f), 0.001f)
        assertEquals(124f, toast_hidden_offset(ToastEdge.bottom, 100f, 24f), 0.001f)
    }

    @Test
    fun a_swipe_dismisses_only_toward_the_edge() {
        assertTrue(toast_swipe_dismisses(ToastEdge.top, -60f, 0f, 44f, 420f))
        assertFalse(toast_swipe_dismisses(ToastEdge.top, 60f, 0f, 44f, 420f))
        assertTrue(toast_swipe_dismisses(ToastEdge.top, -10f, -500f, 44f, 420f))
        assertTrue(toast_swipe_dismisses(ToastEdge.bottom, 60f, 0f, 44f, 420f))
        assertFalse(toast_swipe_dismisses(ToastEdge.bottom, -60f, -900f, 44f, 420f))
        assertTrue(toast_swipe_dismisses(ToastEdge.bottom, 10f, 500f, 44f, 420f))
    }

    @Test
    fun a_drag_away_from_the_edge_is_resisted() {
        assertEquals(-50f, toast_drag_translation(ToastEdge.top, -50f, 0.32f), 0.001f)
        assertEquals(16f, toast_drag_translation(ToastEdge.top, 50f, 0.32f), 0.001f)
        assertEquals(50f, toast_drag_translation(ToastEdge.bottom, 50f, 0.32f), 0.001f)
        assertEquals(-16f, toast_drag_translation(ToastEdge.bottom, -50f, 0.32f), 0.001f)
    }

    @Test
    fun a_swipe_that_turns_back_keeps_the_toast() {
        assertFalse(toast_swipe_dismisses(ToastEdge.bottom, 60f, -900f, 44f, 420f))
        assertFalse(toast_swipe_dismisses(ToastEdge.top, -60f, 900f, 44f, 420f))
    }

    @Test
    fun the_exit_keeps_the_speed_of_the_finger_and_stays_short() {
        assertEquals(100, toast_swipe_exit_ms(100f, 1000f))
        assertEquals(100, toast_swipe_exit_ms(100f, -1000f))
        assertEquals(toast_swipe_exit_min_ms, toast_swipe_exit_ms(100f, 9000f))
        assertEquals(toast_swipe_exit_max_ms, toast_swipe_exit_ms(100f, 0f))
        assertEquals(80f, toast_swipe_exit_distance(20f, 80f, 20f), 0.001f)
        assertEquals(48f, toast_swipe_exit_distance(-300f, 80f, 20f), 0.001f)
    }
}
