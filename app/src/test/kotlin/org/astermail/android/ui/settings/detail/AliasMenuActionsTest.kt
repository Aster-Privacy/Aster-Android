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

package org.astermail.android.ui.settings.detail

import org.astermail.android.api.settings.AliasInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AliasMenuActionsTest {
    private val active = AliasInfo(id = "a1", encrypted_local_part = "shopping", domain = "example.com")
    private val removed = active.copy(id = "a2", removed_for_safety = true)

    @Test
    fun an_active_alias_offers_every_action() {
        assertEquals(alias_menu_action.entries.toSet(), alias_menu_actions(active, in_grace = false))
    }

    @Test
    fun a_removed_alias_only_offers_copy() {
        for (enabled in listOf(true, false)) {
            for (in_grace in listOf(true, false)) {
                val alias = removed.copy(is_enabled = enabled)
                assertEquals(setOf(alias_menu_action.copy), alias_menu_actions(alias, in_grace))
                assertFalse(alias_can_toggle(alias, in_grace))
            }
        }
    }

    @Test
    fun a_removed_alias_that_cannot_be_read_has_no_menu() {
        assertTrue(alias_menu_actions(removed.copy(decryption_failed = true), in_grace = false).isEmpty())
    }

    @Test
    fun a_locked_alias_can_still_be_deleted() {
        assertEquals(
            setOf(alias_menu_action.delete),
            alias_menu_actions(active.copy(decryption_failed = true), in_grace = false),
        )
    }

    @Test
    fun an_alias_in_its_grace_period_cannot_be_toggled() {
        assertFalse(alias_menu_action.toggle in alias_menu_actions(active, in_grace = true))
    }

    @Test
    fun each_status_has_its_own_filled_icon() {
        assertEquals(alias_status.active, alias_status_of(removed_for_safety = false, is_enabled = true))
        assertEquals(alias_status.disabled, alias_status_of(removed_for_safety = false, is_enabled = false))
        assertEquals(alias_status.removed, alias_status_of(removed_for_safety = true, is_enabled = true))
        assertEquals(alias_status.removed, alias_status_of(removed_for_safety = true, is_enabled = false))
        assertEquals(3, alias_status.entries.map { alias_status_glyph(it).name }.toSet().size)
    }
}
