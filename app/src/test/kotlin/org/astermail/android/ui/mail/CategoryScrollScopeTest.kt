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

package org.astermail.android.ui.mail

import org.astermail.android.mail.ListScrollAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryScrollScopeTest {

    @Test
    fun refreshed_rows_follow_the_top_even_after_the_cached_first_item_disappears() {
        val position = InboxRefreshPosition(0, 0)
        assertFalse(position.follow_newest("cached", false))
        assertFalse(position.follow_newest(null, false))
        assertTrue(position.follow_newest("updated", false))
        assertFalse(position.follow_newest("updated", false))
        assertFalse(position.follow_newest("arriving_during_drag", true))
        position.observe_scroll(false, 0, 15)
        assertFalse(position.follow_newest("newer", false))
        position.observe_scroll(false, 0, 0)
        assertTrue(position.follow_newest("newest", false))
    }

    @Test
    fun refresh_respects_a_restored_position_and_a_scroll_in_progress() {
        val position = InboxRefreshPosition(4, 0)
        position.follow_newest("cached", false)
        assertFalse(position.follow_newest("updated", false))
        position.observe_scroll(true, 0, 0)
        assertFalse(position.follow_newest("moving", false))
    }

    @Test
    fun only_complete_folder_rows_supersede_pending_counts() {
        assertEquals(0, folder_badge_count(1, 0, true))
        assertEquals(1, folder_badge_count(0, 1, true))
        assertEquals(8, folder_badge_count(8, 0, false))
        assertEquals(0, folder_badge_count(null, 1, false))
    }

    private val primary = "newest|inbox|primary"
    private val promotions = "newest|inbox|promotions"
    private val saved = ListScrollAnchor("thread_40", 18)

    @Test
    fun returning_to_a_category_restores_its_saved_position() {
        assertEquals(ScopeChangeScroll.restore, scope_change_scroll(primary, promotions, false, saved))
        assertEquals(ScopeChangeScroll.restore, scope_change_scroll(promotions, primary, false, saved))
    }

    @Test
    fun a_category_with_no_saved_position_starts_at_the_top() {
        assertEquals(ScopeChangeScroll.top, scope_change_scroll(primary, promotions, false, null))
        assertEquals(ScopeChangeScroll.top, scope_change_scroll(primary, promotions, false, ListScrollAnchor("", 0)))
    }

    @Test
    fun back_to_primary_still_lands_at_the_top() {
        assertEquals(ScopeChangeScroll.top, scope_change_scroll(promotions, primary, true, saved))
    }

    @Test
    fun opening_another_folder_starts_at_the_top() {
        assertEquals(ScopeChangeScroll.top, scope_change_scroll(primary, "newest|archive|", false, saved))
        assertEquals(ScopeChangeScroll.top, scope_change_scroll("newest|archive|", primary, false, saved))
        assertEquals(ScopeChangeScroll.top, scope_change_scroll(primary, "oldest|inbox|primary", false, saved))
        assertEquals(ScopeChangeScroll.top, scope_change_scroll("newest|inbox|", primary, false, saved))
    }

    @Test
    fun the_same_scope_or_first_composition_leaves_the_list_alone() {
        assertEquals(ScopeChangeScroll.stay, scope_change_scroll(primary, primary, false, saved))
        assertEquals(ScopeChangeScroll.stay, scope_change_scroll("", primary, true, saved))
    }

    @Test
    fun only_a_tab_change_inside_one_folder_counts_as_a_category_switch() {
        assertTrue(category_only_scope_change(primary, promotions))
        assertFalse(category_only_scope_change(primary, "newest|archive|"))
        assertFalse(category_only_scope_change("newest|inbox|", primary))
        assertFalse(category_only_scope_change(primary, "oldest|inbox|promotions"))
        assertFalse(category_only_scope_change("", primary))
    }

    @Test
    fun rows_from_the_previous_category_are_never_saved_for_the_new_one() {
        val promotions_rows = setOf("thread_p1", "thread_p2")
        assertNull(list_scroll_anchor_reading("thread_old", 12, 30, 50) { it in promotions_rows })
        assertNull(list_scroll_anchor_reading("thread_old", 0, 0, 50) { it in promotions_rows })
    }

    @Test
    fun rows_of_the_current_category_are_saved_and_the_top_clears() {
        val rows = setOf("thread_p1", "thread_p2")
        assertEquals(ListScrollAnchor("thread_p2", 30), list_scroll_anchor_reading("thread_p2", 7, 30, 50) { it in rows })
        assertEquals(ListScrollAnchor("", 0), list_scroll_anchor_reading("thread_p1", 0, 0, 50) { it in rows })
        assertEquals(ListScrollAnchor("", 0), list_scroll_anchor_reading("_header", 0, 12, 50) { it in rows })
        assertNull(list_scroll_anchor_reading(null, 0, 0, 0) { it in rows })
    }

    private val restore_rows = listOf("t0", "t1", "t2", "t3", "t4", "t5", "t6")

    @Test
    fun restore_snaps_to_the_anchor_wherever_it_shows_on_screen() {
        val visible = listOf<Pair<Any?, Int>>("t3" to 5, "t4" to 6, "t5" to 7, "t6" to 8)
        val target = scroll_restore_target(visible, 5, 0, ListScrollAnchor("t5", 116), restore_rows) { it in restore_rows }
        assertEquals(ListScrollTarget(7, 116), target)
    }

    @Test
    fun restore_counts_rows_that_sit_above_the_list() {
        val visible = listOf<Pair<Any?, Int>>("_banner" to 0, "_notice" to 1, "t0" to 2, "t1" to 3)
        val target = scroll_restore_target(visible, 0, 0, ListScrollAnchor("t5", 40), restore_rows) { it in restore_rows }
        assertEquals(ListScrollTarget(7, 40), target)
    }

    @Test
    fun restore_measures_from_the_row_at_the_top_of_the_screen() {
        val visible = listOf<Pair<Any?, Int>>("t0" to 0, "t2" to 4, "t3" to 5)
        val target = scroll_restore_target(visible, 4, 0, ListScrollAnchor("t6", 10), restore_rows) { it in restore_rows }
        assertEquals(ListScrollTarget(8, 10), target)
    }

    @Test
    fun restore_stops_once_the_anchor_is_in_place() {
        val visible = listOf<Pair<Any?, Int>>("t5" to 7, "t6" to 8)
        assertNull(scroll_restore_target(visible, 7, 116, ListScrollAnchor("t5", 116), restore_rows) { it in restore_rows })
        assertNull(scroll_restore_target(visible, 7, 0, ListScrollAnchor("gone", 5), restore_rows) { it in restore_rows })
    }
}
