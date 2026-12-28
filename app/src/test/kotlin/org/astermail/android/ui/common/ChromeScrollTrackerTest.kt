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

    private fun tracker() = ChromeScrollTracker(hide_after_px = 32f, show_after_px = 16f)

    @Test
    fun reading_down_past_the_threshold_hides_the_bars() {
        val tracker = tracker()
        assertTrue(tracker.on_scroll(20f))
        assertFalse(tracker.on_scroll(20f))
    }

    @Test
    fun scrolling_back_up_brings_the_bars_back() {
        val tracker = tracker()
        assertFalse(tracker.on_scroll(60f))
        assertFalse(tracker.on_scroll(-10f))
        assertTrue(tracker.on_scroll(-10f))
    }

    @Test
    fun small_jitters_do_not_toggle_visible_bars() {
        val tracker = tracker()
        assertTrue(tracker.on_scroll(10f))
        assertTrue(tracker.on_scroll(-6f))
        assertTrue(tracker.on_scroll(10f))
        assertTrue(tracker.on_scroll(-8f))
    }

    @Test
    fun a_direction_change_restarts_the_count() {
        val tracker = tracker()
        assertTrue(tracker.on_scroll(30f))
        assertTrue(tracker.on_scroll(-10f))
        assertTrue(tracker.on_scroll(30f))
        assertFalse(tracker.on_scroll(5f))
    }

    @Test
    fun showing_resets_the_count_so_a_short_scroll_does_not_hide_again() {
        val tracker = tracker()
        assertFalse(tracker.on_scroll(40f))
        assertTrue(tracker.show())
        assertTrue(tracker.on_scroll(20f))
    }

    @Test
    fun a_zero_delta_changes_nothing() {
        val tracker = tracker()
        assertFalse(tracker.on_scroll(50f))
        assertFalse(tracker.on_scroll(0f))
    }
}
