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

package org.astermail.android.ui.compose

import org.astermail.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class draft_save_status_test {
    @Test
    fun each_status_maps_to_its_own_label() {
        assertNull(draft_save_status_label(draft_save_status.idle))
        assertEquals(R.string.saving, draft_save_status_label(draft_save_status.saving))
        assertEquals(R.string.saved, draft_save_status_label(draft_save_status.saved))
        assertEquals(R.string.save_failed, draft_save_status_label(draft_save_status.failed))
    }

    @Test
    fun only_failed_is_an_error() {
        assertTrue(draft_save_status_is_error(draft_save_status.failed))
        assertFalse(draft_save_status_is_error(draft_save_status.idle))
        assertFalse(draft_save_status_is_error(draft_save_status.saving))
        assertFalse(draft_save_status_is_error(draft_save_status.saved))
    }

    @Test
    fun only_saved_clears_itself() {
        assertEquals(DRAFT_SAVED_STATUS_VISIBLE_MS, draft_save_status_clears_after_ms(draft_save_status.saved))
        assertNull(draft_save_status_clears_after_ms(draft_save_status.idle))
        assertNull(draft_save_status_clears_after_ms(draft_save_status.saving))
        assertNull(draft_save_status_clears_after_ms(draft_save_status.failed))
    }

    @Test
    fun idle_falls_back_to_draft_label_when_a_draft_exists() {
        assertEquals(R.string.sender_draft, draft_indicator_label(draft_save_status.idle, has_saved_draft = true))
        assertNull(draft_indicator_label(draft_save_status.idle, has_saved_draft = false))
    }

    @Test
    fun active_status_wins_over_draft_label() {
        assertEquals(R.string.save_failed, draft_indicator_label(draft_save_status.failed, has_saved_draft = true))
        assertEquals(R.string.saving, draft_indicator_label(draft_save_status.saving, has_saved_draft = false))
    }
}
