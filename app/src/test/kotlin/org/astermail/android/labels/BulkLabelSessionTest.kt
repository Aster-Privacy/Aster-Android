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

    private val applied = mutableListOf<Pair<String, List<String>>>()
    private val removed = mutableListOf<Pair<String, List<String>>>()

    private fun bulk_label_session.pick(token: String, checked: Set<String> = emptySet()) = toggle(
        tag_token = token,
        applied = checked,
        on_apply = { ids -> applied += token to ids },
        on_remove = { ids -> removed += token to ids },
    )

    @Test
    fun an_untouched_session_reports_no_change() {
        val session = bulk_label_session { deliver -> deliver(listOf("a")) }
        assertFalse(session.changed)
        assertNull(session.ids)
    }

    @Test
    fun several_picks_reach_the_same_messages_and_gather_once() {
        var gathers = 0
        var selection = listOf("a", "b")
        val session = bulk_label_session { deliver ->
            gathers += 1
            deliver(selection)
        }

        session.pick("work")
        selection = emptyList()
        session.pick("travel")
        session.pick("work", checked = setOf("work", "travel"))

        assertEquals(listOf("work" to listOf("a", "b"), "travel" to listOf("a", "b")), applied)
        assertEquals(listOf("work" to listOf("a", "b")), removed)
        assertEquals(1, gathers)
        assertTrue(session.changed)
    }

    @Test
    fun picks_made_while_the_selection_is_still_loading_share_the_first_result() {
        val waiting = mutableListOf<(List<String>) -> Unit>()
        val session = bulk_label_session { deliver -> waiting += deliver }

        session.pick("work")
        session.pick("travel")
        waiting[0](listOf("a", "b"))
        waiting[1](listOf("a"))

        assertEquals(listOf("work" to listOf("a", "b"), "travel" to listOf("a", "b")), applied)
    }

    @Test
    fun a_created_label_goes_to_the_selected_messages_once_it_exists() {
        val session = bulk_label_session { deliver -> deliver(listOf("a", "b")) }
        var finish: ((String) -> Unit)? = null

        session.create(
            create_tag = { on_created -> finish = on_created },
            on_apply = { ids, token -> applied += token to ids },
        )
        assertEquals(emptyList<Pair<String, List<String>>>(), applied)

        finish!!("new_label")
        assertEquals(listOf("new_label" to listOf("a", "b")), applied)
        assertTrue(session.changed)
    }
}
