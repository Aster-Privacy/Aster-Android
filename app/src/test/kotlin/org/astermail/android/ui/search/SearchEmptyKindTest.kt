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

package org.astermail.android.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SearchEmptyKindTest {

    private fun kind(
        walk_active: Boolean = false,
        needs_body: Boolean = false,
        body_indexing: Boolean = false,
        body_complete: Boolean = true,
        index_complete: Boolean = true,
        outcome_current: Boolean = true,
    ) = search_empty_kind(walk_active, needs_body, body_indexing, body_complete, index_complete, outcome_current)

    @Test
    fun an_active_walk_always_reports_indexing() {
        assertEquals(SearchEmptyKind.INDEXING, kind(walk_active = true))
    }

    @Test
    fun active_body_indexing_only_matters_for_text_queries() {
        assertEquals(SearchEmptyKind.INDEXING, kind(needs_body = true, body_indexing = true))
        assertEquals(SearchEmptyKind.CONFIRMED, kind(needs_body = false, body_indexing = true))
    }

    @Test
    fun an_incomplete_metadata_index_never_claims_no_results() {
        assertEquals(SearchEmptyKind.LIMITED, kind(index_complete = false))
    }

    @Test
    fun an_idle_incomplete_body_index_never_confirms_a_text_query() {
        assertEquals(SearchEmptyKind.LIMITED, kind(needs_body = true, body_complete = false))
        assertEquals(SearchEmptyKind.CONFIRMED, kind(needs_body = false, body_complete = false))
    }

    @Test
    fun the_body_outcome_key_changes_when_completion_flips_without_progress() {
        assertNotEquals(body_outcome_key(-1, false), body_outcome_key(-1, true))
        assertNotEquals(body_outcome_key(0, true), body_outcome_key(-1, true))
    }

    @Test
    fun a_stale_text_outcome_never_confirms_an_empty_result() {
        assertEquals(SearchEmptyKind.LIMITED, kind(needs_body = true, outcome_current = false))
        assertEquals(SearchEmptyKind.CONFIRMED, kind(needs_body = false, outcome_current = false))
    }

    @Test
    fun a_complete_idle_index_confirms_the_empty_result() {
        assertEquals(SearchEmptyKind.CONFIRMED, kind(needs_body = true))
    }
}
