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

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnAddressEntryTargetsTest {

    @Test
    fun disabled_addresses_are_not_published_as_entries() {
        val rows = listOf(
            OwnAddressRow("on@aster.cx", null, is_enabled = true),
            OwnAddressRow("off@aster.cx", "pic", is_enabled = false),
            OwnAddressRow("also.on@example.com", "pic", is_enabled = true),
        )
        assertEquals(listOf("on@aster.cx", "also.on@example.com"), own_address_entry_targets(rows))
    }

    @Test
    fun all_disabled_publishes_nothing() {
        assertEquals(
            emptyList<String>(),
            own_address_entry_targets(listOf(OwnAddressRow("off@aster.cx", null, is_enabled = false))),
        )
    }
}
