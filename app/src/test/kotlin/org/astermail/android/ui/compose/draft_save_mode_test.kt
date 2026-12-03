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

package org.astermail.android.ui.compose

import org.astermail.android.api.preferences.DRAFT_SAVE_MODE_AUTOMATIC
import org.astermail.android.api.preferences.DRAFT_SAVE_MODE_MANUAL
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.preferences.normalize_draft_save_mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class draft_save_mode_test {
    @Test
    fun default_mode_is_manual() {
        assertEquals(DRAFT_SAVE_MODE_MANUAL, UserPreferences().draft_save_mode)
    }

    @Test
    fun unknown_modes_fall_back_to_manual() {
        assertEquals(DRAFT_SAVE_MODE_MANUAL, normalize_draft_save_mode(null))
        assertEquals(DRAFT_SAVE_MODE_MANUAL, normalize_draft_save_mode("whatever"))
        assertEquals(DRAFT_SAVE_MODE_AUTOMATIC, normalize_draft_save_mode("automatic"))
    }

    @Test
    fun back_without_changes_leaves() {
        assertEquals(compose_back_action.leave, compose_back_action_for(DRAFT_SAVE_MODE_MANUAL, false))
        assertEquals(compose_back_action.leave, compose_back_action_for(DRAFT_SAVE_MODE_AUTOMATIC, false))
    }

    @Test
    fun manual_back_with_changes_asks() {
        assertEquals(compose_back_action.ask, compose_back_action_for(DRAFT_SAVE_MODE_MANUAL, true))
        assertEquals(compose_back_action.ask, compose_back_action_for(null, true))
    }

    @Test
    fun automatic_back_with_changes_saves_without_asking() {
        assertEquals(compose_back_action.save_and_leave, compose_back_action_for(DRAFT_SAVE_MODE_AUTOMATIC, true))
    }

    @Test
    fun manual_mode_never_overwrites_an_opened_saved_draft_in_the_background() {
        assertFalse(draft_background_save_enabled(true, DRAFT_SAVE_MODE_MANUAL, true))
        assertTrue(draft_background_save_enabled(true, DRAFT_SAVE_MODE_AUTOMATIC, true))
        assertTrue(draft_background_save_enabled(true, DRAFT_SAVE_MODE_MANUAL, false))
        assertFalse(draft_background_save_enabled(false, DRAFT_SAVE_MODE_AUTOMATIC, true))
    }

    @Test
    fun discard_keeps_an_opened_saved_draft() {
        assertFalse(discard_deletes_draft(true))
        assertTrue(discard_deletes_draft(false))
    }
}
