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

package org.astermail.android.mail

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxIdFilterTest {
    private class CountingList(private val backing: List<String>) : AbstractList<String>() {
        var contains_calls = 0
        override val size: Int get() = backing.size
        override fun get(index: Int): String = backing[index]
        override fun contains(element: String): Boolean {
            contains_calls++
            return super.contains(element)
        }
    }

    private fun row(row_id: String): InboxItem = mockk<InboxItem>().also { every { it.id } returns row_id }

    @Test
    fun filter_in_ids_never_scans_the_id_list_per_row() {
        val rows = (0 until 500).map { row("m$it") }
        val ids = CountingList((0 until 500 step 2).map { "m$it" })
        val kept = rows.filter_in_ids(ids)
        assertEquals(250, kept.size)
        assertEquals(0, ids.contains_calls)
    }

    @Test
    fun filter_not_in_ids_never_scans_the_id_list_per_row() {
        val rows = (0 until 500).map { row("m$it") }
        val ids = CountingList((0 until 500 step 2).map { "m$it" })
        val kept = rows.filter_not_in_ids(ids)
        assertEquals(250, kept.size)
        assertTrue(kept.all { it.id.removePrefix("m").toInt() % 2 == 1 })
        assertEquals(0, ids.contains_calls)
    }

    @Test
    fun empty_id_list_keeps_or_drops_everything() {
        val rows = listOf(row("a"), row("b"))
        assertEquals(emptyList<InboxItem>(), rows.filter_in_ids(emptyList()))
        assertEquals(rows, rows.filter_not_in_ids(emptyList()))
    }
}
