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

package org.astermail.android.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeScrollTrackerTest {

    private fun tracker() = ChromeScrollTracker(hide_after_px = 32, show_after_px = 16)

    @Test
    fun reading_down_past_the_threshold_hides_the_bars() {
        val tracker = tracker()
        assertTrue(tracker.observe(0, 0, false))
        assertTrue(tracker.observe(0, 20, true))
        assertFalse(tracker.observe(0, 40, true))
    }

    @Test
    fun scrolling_back_up_brings_the_bars_back() {
        val tracker = tracker()
        tracker.observe(0, 0, false)
        assertFalse(tracker.observe(0, 60, true))
        assertFalse(tracker.observe(0, 50, true))
        assertTrue(tracker.observe(0, 40, true))
    }

    @Test
    fun small_jitters_do_not_toggle_visible_bars() {
        val tracker = tracker()
        tracker.observe(0, 0, false)
        assertTrue(tracker.observe(0, 10, true))
        assertTrue(tracker.observe(0, 4, true))
        assertTrue(tracker.observe(0, 14, true))
    }

    @Test
    fun the_top_of_the_message_always_shows_the_bars() {
        val tracker = tracker()
        tracker.observe(0, 0, false)
        assertFalse(tracker.observe(0, 80, true))
        assertTrue(tracker.observe(0, 0, true))
    }

    @Test
    fun layout_shifts_without_a_scroll_gesture_are_ignored() {
        val tracker = tracker()
        tracker.observe(0, 0, false)
        assertTrue(tracker.observe(0, 120, false))
        assertTrue(tracker.observe(1, 40, false))
    }

    @Test
    fun crossing_item_boundaries_counts_as_a_full_step() {
        val tracker = tracker()
        tracker.observe(0, 0, false)
        assertFalse(tracker.observe(1, 5, true))
        assertTrue(tracker.observe(0, 300, true))
    }
}
