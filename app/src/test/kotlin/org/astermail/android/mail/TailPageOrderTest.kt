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

package org.astermail.android.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TailPageOrderTest {

    @Test
    fun an_ascending_page_is_in_order() {
        assertTrue(tail_page_in_order(listOf(5L, 10L, 20L), 3, Long.MIN_VALUE))
    }

    @Test
    fun a_descending_page_is_rejected() {
        assertFalse(tail_page_in_order(listOf(20L, 10L, 5L), 3, Long.MIN_VALUE))
    }

    @Test
    fun a_page_where_every_timestamp_is_equal_cannot_prove_its_direction() {
        assertFalse(tail_page_in_order(listOf(7L, 7L, 7L), 3, Long.MIN_VALUE))
    }

    @Test
    fun a_page_with_an_unreadable_timestamp_is_rejected() {
        assertFalse(tail_page_in_order(listOf(5L, 10L), 3, Long.MIN_VALUE))
    }

    @Test
    fun a_page_older_than_the_previous_tail_page_is_rejected() {
        assertFalse(tail_page_in_order(listOf(5L, 6L), 2, 10L))
    }

    @Test
    fun a_page_may_continue_from_the_same_timestamp() {
        assertTrue(tail_page_in_order(listOf(10L, 12L), 2, 10L))
    }

    @Test
    fun a_single_item_page_is_checked_against_the_previous_page_only() {
        assertTrue(tail_page_in_order(listOf(10L), 1, Long.MIN_VALUE))
        assertFalse(tail_page_in_order(listOf(5L), 1, 10L))
    }

    @Test
    fun an_empty_page_is_not_judged() {
        assertTrue(tail_page_in_order(emptyList(), 0, 10L))
    }
}
