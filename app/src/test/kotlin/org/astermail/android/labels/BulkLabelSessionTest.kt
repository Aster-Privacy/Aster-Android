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

package org.astermail.android.labels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkLabelSessionTest {

    @Test
    fun an_untouched_session_reports_no_change() {
        val session = bulk_label_session()
        assertFalse(session.changed)
        assertNull(session.ids)
    }

    @Test
    fun several_picks_reach_the_same_messages_and_gather_once() {
        val session = bulk_label_session()
        val applied = mutableListOf<Pair<String, List<String>>>()
        var gathers = 0
        var selection = listOf("a", "b")
        val gather: ((List<String>) -> Unit) -> Unit = { deliver ->
            gathers += 1
            deliver(selection)
        }

        session.run(gather) { ids -> applied += "work" to ids }
        selection = emptyList()
        session.run(gather) { ids -> applied += "travel" to ids }

        assertEquals(listOf("work" to listOf("a", "b"), "travel" to listOf("a", "b")), applied)
        assertEquals(1, gathers)
        assertTrue(session.changed)
    }

    @Test
    fun picks_made_while_the_selection_is_still_loading_share_the_first_result() {
        val session = bulk_label_session()
        val waiting = mutableListOf<(List<String>) -> Unit>()
        val applied = mutableListOf<List<String>>()

        session.run({ deliver -> waiting += deliver }) { ids -> applied += ids }
        session.run({ deliver -> waiting += deliver }) { ids -> applied += ids }
        waiting[0](listOf("a", "b"))
        waiting[1](listOf("a"))

        assertEquals(listOf(listOf("a", "b"), listOf("a", "b")), applied)
    }
}
