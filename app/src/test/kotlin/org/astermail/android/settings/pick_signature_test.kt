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

package org.astermail.android.settings

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class pick_signature_test {
    private fun signature(alias: String?, default: Boolean = false) =
        DecryptedSignature(alias.orEmpty(), "n", "c", default, false, alias, null)

    @Test
    fun a_ghost_address_only_carries_a_signature_bound_to_it() {
        val main = signature(null, default = true)
        val ghost = signature("ghost-g1")
        assertSame(main, pick_signature(listOf(main, ghost), "a1", bound_only = false))
        assertSame(ghost, pick_signature(listOf(main, ghost), "g1", bound_only = true))
        assertNull(pick_signature(listOf(main), "g1", bound_only = true))
        assertNull(pick_signature(listOf(main), null, bound_only = true))
    }
}
