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

package org.astermail.android.compose

import org.astermail.android.ui.compose.adopt_draft_signature
import org.astermail.android.ui.compose.swap_signature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class signature_swap_test {
    private val mark = "\n\nSecured"

    @Test
    fun the_block_is_replaced_and_typed_text_is_kept() {
        val swap = swap_signature("Hi  \n\n\nOld\nPS below$mark", mark, "Old", "New", "", false)
        assertEquals("Hi  \n\n\nNew\nPS below$mark", swap.body)
        assertEquals("New", swap.applied)
    }

    @Test
    fun the_block_is_removed_when_the_new_address_has_none() {
        val swap = swap_signature("Hi\n\n\nOld", mark, "Old", "", "", false)
        assertEquals("Hi\n", swap.body)
        assertEquals("", swap.applied)
    }

    @Test
    fun a_block_is_added_when_there_was_none() {
        val swap = swap_signature("Hi", mark, "", "New", "", false)
        assertEquals("Hi\n\nNew", swap.body)
    }

    @Test
    fun a_deleted_block_is_never_inserted_again() {
        val first = swap_signature("Hi", mark, "Old", "New", "<b>x</b>", false)
        assertEquals("Hi", first.body)
        assertEquals("", first.html)
        assertTrue(first.removed)
        val second = swap_signature(first.body, mark, first.applied, "Other", "", first.removed)
        assertEquals("Hi", second.body)
    }

    @Test
    fun a_plain_signature_gives_way_to_an_html_one() {
        val swap = swap_signature("Hi\n\nOld", mark, "Old", "", "<b>New</b>", false)
        assertEquals("Hi", swap.body)
        assertEquals("<b>New</b>", swap.html)
    }

    @Test
    fun a_reopened_draft_finds_its_signature_without_changing_the_body() {
        val (applied, removed) = adopt_draft_signature("Hi\n\nWork\nSam", listOf("Missing", "Work\nSam"), true)
        assertEquals("Work\nSam", applied)
        assertFalse(removed)
    }

    @Test
    fun a_reopened_draft_without_its_signature_counts_as_deleted() {
        assertTrue(adopt_draft_signature("Hi", listOf("Sam"), true).second)
        assertFalse(adopt_draft_signature("Hi", listOf("Sam"), false).second)
    }
}
