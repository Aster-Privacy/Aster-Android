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

package org.astermail.android.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegisterRecoveryEmailTest {
    @Test
    fun an_optional_recovery_email_can_be_skipped() {
        assertTrue(can_skip_recovery_email(required = false))
        assertFalse(can_skip_recovery_email(required = true))
    }

    @Test
    fun short_names_are_called_out_while_typing() {
        listOf("x", "ab", "a.b").forEach { assertTrue(it, is_name_too_short(it)) }
        listOf("", "abc", "a.bc").forEach { assertFalse(it, is_name_too_short(it)) }
    }

    @Test
    fun the_display_name_starts_from_the_address() {
        assertEquals("Lucas Moore", display_name_from_address("lucas.moore"))
        assertEquals("Sam", display_name_from_address("sam42"))
        assertEquals("", display_name_from_address("1984"))
    }
}
