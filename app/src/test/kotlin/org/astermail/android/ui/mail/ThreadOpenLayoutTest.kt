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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadOpenLayoutTest {

    private val ids = listOf("m1", "m2", "m3", "m4", "m5")

    @Test
    fun a_single_message_thread_opens_expanded() {
        val layout = initial_thread_layout(listOf("m1"), "m1")
        assertEquals(setOf("m1"), layout.expanded_ids)
        assertTrue(layout.hidden_ids.isEmpty())
    }

    @Test
    fun the_latest_message_opens_expanded() {
        val layout = initial_thread_layout(ids, "m1")
        assertTrue(layout.expanded_ids.contains("m5"))
    }

    @Test
    fun the_tapped_message_opens_expanded() {
        val layout = initial_thread_layout(ids, "m2")
        assertTrue(layout.expanded_ids.contains("m2"))
        assertTrue(layout.expanded_ids.contains("m5"))
    }

    @Test
    fun the_middle_of_a_long_thread_is_collapsed_into_the_hidden_group() {
        val long_ids = (1..9).map { "m$it" }
        val layout = initial_thread_layout(long_ids, "m9")
        assertEquals((2..7).map { "m$it" }.toSet(), layout.hidden_ids)
    }

    @Test
    fun a_thread_of_eight_messages_folds_nothing() {
        val layout = initial_thread_layout((1..8).map { "m$it" }, "m8")
        assertTrue(layout.hidden_ids.isEmpty())
    }

    @Test
    fun unread_messages_open_expanded_and_stay_out_of_the_fold() {
        val long_ids = (1..12).map { "m$it" }
        val layout = initial_thread_layout(long_ids, "m12", unread_ids = setOf("m5", "m11"))
        assertTrue(layout.expanded_ids.containsAll(setOf("m5", "m11", "m12")))
        assertFalse("m5" in layout.hidden_ids)
    }

    @Test
    fun only_the_newest_unread_messages_open_expanded() {
        val long_ids = (1..20).map { "m$it" }
        val layout = initial_thread_layout(long_ids, "m20", unread_ids = long_ids.toSet())
        assertEquals((11..20).map { "m$it" }.toSet(), layout.expanded_ids)
    }

    @Test
    fun the_hidden_group_never_swallows_the_tapped_message() {
        val layout = initial_thread_layout(ids, "m3")
        assertFalse(layout.hidden_ids.contains("m3"))
    }

    @Test
    fun a_long_thread_opened_in_the_middle_still_collapses_the_rest() {
        val long_ids = (1..12).map { "m$it" }
        val layout = initial_thread_layout(long_ids, "m6")
        assertFalse(layout.hidden_ids.contains("m6"))
        assertTrue(layout.hidden_ids.contains("m2"))
        assertTrue(layout.hidden_ids.contains("m9"))
        assertFalse(layout.hidden_ids.contains("m1"))
        assertFalse(layout.hidden_ids.contains("m11"))
        assertFalse(layout.hidden_ids.contains("m12"))
    }

    @Test
    fun a_short_thread_hides_nothing() {
        val layout = initial_thread_layout(listOf("m1", "m2", "m3", "m4"), "m4")
        assertTrue(layout.hidden_ids.isEmpty())
    }

    @Test
    fun expansion_follows_the_layout_not_the_arrival_order() {
        val layout = initial_thread_layout(ids, "m2")
        assertTrue(
            thread_message_is_expanded("m2", false, ids.size, layout.expanded_ids, layout.known_ids),
        )
        assertFalse(
            thread_message_is_expanded("m4", false, ids.size, layout.expanded_ids, layout.known_ids),
        )
    }

    @Test
    fun a_message_that_arrives_after_the_open_expands_when_it_is_last() {
        val layout = initial_thread_layout(ids, "m5")
        assertTrue(
            thread_message_is_expanded("m6", true, 6, layout.expanded_ids, layout.known_ids),
        )
    }

    @Test
    fun a_lone_message_is_always_expanded() {
        assertTrue(thread_message_is_expanded("m1", true, 1, emptySet(), emptySet()))
    }

    @Test
    fun a_thread_is_incomplete_until_every_message_has_arrived() {
        assertFalse(
            thread_is_complete(
                loaded_count = 1,
                expected_count = 3,
                settled = false,
                any_body_pending = false,
            ),
        )
        assertTrue(
            thread_is_complete(
                loaded_count = 3,
                expected_count = 3,
                settled = false,
                any_body_pending = false,
            ),
        )
    }

    @Test
    fun a_pending_body_keeps_the_thread_incomplete() {
        assertFalse(
            thread_is_complete(
                loaded_count = 3,
                expected_count = 3,
                settled = false,
                any_body_pending = true,
            ),
        )
    }

    @Test
    fun a_settled_load_completes_even_when_the_count_was_wrong() {
        assertTrue(
            thread_is_complete(
                loaded_count = 2,
                expected_count = 9,
                settled = true,
                any_body_pending = true,
            ),
        )
    }

    @Test
    fun an_empty_thread_is_never_complete() {
        assertFalse(
            thread_is_complete(
                loaded_count = 0,
                expected_count = 0,
                settled = true,
                any_body_pending = false,
            ),
        )
    }

    @Test
    fun the_reveal_waits_for_every_expanded_body() {
        assertFalse(
            thread_reveal_ready(
                complete = true,
                expanded_ids = setOf("m1", "m5"),
                hidden_ids = emptySet(),
                ready_body_ids = setOf("m5"),
                body_wait_expired = false,
            ),
        )
        assertTrue(
            thread_reveal_ready(
                complete = true,
                expanded_ids = setOf("m1", "m5"),
                hidden_ids = emptySet(),
                ready_body_ids = setOf("m1", "m5"),
                body_wait_expired = false,
            ),
        )
    }

    @Test
    fun a_hidden_message_never_holds_the_reveal() {
        assertTrue(
            thread_reveal_ready(
                complete = true,
                expanded_ids = setOf("m2", "m5"),
                hidden_ids = setOf("m2"),
                ready_body_ids = setOf("m5"),
                body_wait_expired = false,
            ),
        )
    }

    @Test
    fun the_reveal_never_runs_before_the_thread_is_complete() {
        assertFalse(
            thread_reveal_ready(
                complete = false,
                expanded_ids = emptySet(),
                hidden_ids = emptySet(),
                ready_body_ids = emptySet(),
                body_wait_expired = true,
            ),
        )
    }

    @Test
    fun a_slow_body_stops_holding_the_reveal_once_the_wait_expires() {
        assertTrue(
            thread_reveal_ready(
                complete = true,
                expanded_ids = setOf("m5"),
                hidden_ids = emptySet(),
                ready_body_ids = emptySet(),
                body_wait_expired = true,
            ),
        )
    }

    @Test
    fun a_long_thread_opens_scrolled_to_the_newest_message() {
        val ids = (1..13).map { "m$it" }
        assertEquals(13, initial_thread_scroll_index(ids, "m13", header_item_count = 1))
    }

    @Test
    fun opening_an_older_message_scrolls_to_that_message() {
        val ids = (1..13).map { "m$it" }
        assertEquals(5, initial_thread_scroll_index(ids, "m5", header_item_count = 1))
    }

    @Test
    fun a_short_thread_stays_at_the_top() {
        assertNull(initial_thread_scroll_index(listOf("m1", "m2"), "m2", header_item_count = 1))
    }

    @Test
    fun anchor_moves_to_own_reply_after_the_opened_message() {
        assertEquals("m5", thread_open_anchor_id(ids, setOf("m5"), "m4"))
    }

    @Test
    fun anchor_moves_past_several_own_replies() {
        assertEquals("m5", thread_open_anchor_id(ids, setOf("m4", "m5"), "m3"))
    }

    @Test
    fun anchor_stays_when_someone_else_replied_after_the_opened_message() {
        assertEquals("m3", thread_open_anchor_id(ids, setOf("m5"), "m3"))
    }

    @Test
    fun anchor_stays_on_the_last_message() {
        assertEquals("m5", thread_open_anchor_id(ids, setOf("m1"), "m5"))
    }

    @Test
    fun anchor_stays_when_the_opened_message_is_missing() {
        assertEquals("x", thread_open_anchor_id(ids, setOf("m5"), "x"))
    }

    @Test
    fun anchor_index_targets_the_own_reply() {
        val anchor = thread_open_anchor_id(ids, setOf("m5"), "m4")
        assertEquals(5, initial_thread_scroll_index(ids, anchor, header_item_count = 1))
    }

    @Test
    fun follows_a_new_own_tail_until_the_user_drags() {
        assertTrue(should_follow_tail(false, "m6", "m5", tail_is_own = true))
        assertFalse(should_follow_tail(true, "m6", "m5", tail_is_own = true))
    }

    @Test
    fun does_not_follow_the_same_tail_twice() {
        assertFalse(should_follow_tail(false, "m5", "m5", tail_is_own = true))
    }

    @Test
    fun does_not_follow_a_tail_from_someone_else() {
        assertFalse(should_follow_tail(false, "m6", "m5", tail_is_own = false))
        assertFalse(should_follow_tail(false, null, "m5", tail_is_own = true))
    }

    @Test
    fun layout_refreshes_when_an_own_message_is_missing_from_it() {
        assertTrue(thread_layout_needs_refresh(setOf("m1", "m2"), listOf("m1", "m2", "s1"), setOf("s1")))
    }

    @Test
    fun layout_keeps_when_new_message_is_from_someone_else() {
        assertFalse(thread_layout_needs_refresh(setOf("m1", "m2"), listOf("m1", "m2", "m3"), setOf("s1")))
    }

    @Test
    fun a_late_message_joins_the_collapsed_run_it_belongs_to() {
        val partial = (2..12).map { "m%02d".format(it) }
        val layout = initial_thread_layout(partial, "m12")
        val full = listOf("m01") + partial.take(3) + "m04b" + partial.drop(3)

        val absorbed = absorb_late_thread_messages(layout, full, "m12")

        assertTrue("m04b" in absorbed.hidden_ids)
        assertFalse("m01" in absorbed.hidden_ids)
        assertTrue(absorbed.known_ids.containsAll(full.dropLast(1)))
    }

    @Test
    fun a_late_newest_message_still_opens_expanded() {
        val layout = initial_thread_layout(listOf("m1", "m2", "m3"), "m3")
        val absorbed = absorb_late_thread_messages(layout, listOf("m1", "m2", "m3", "m4"), "m3")

        assertSame(layout, absorbed)
        assertTrue(thread_message_is_expanded("m4", true, 4, absorbed.expanded_ids, absorbed.known_ids))
    }
}
