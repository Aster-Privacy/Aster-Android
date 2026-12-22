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

package org.astermail.android.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.astermail.android.api.autoforward.ForwardingRule
import org.junit.Test

class ForwardingRuleUpdateTest {
    private val rule = ForwardingRule(
        id = "r1",
        name = "a@example.com",
        forward_to = listOf("a@example.com", "b@example.com"),
    )

    @Test
    fun `replacing an address names the one it removes`() {
        val request = rule.update_request(" c@example.com ", keep_copy = false)

        assertEquals(listOf("c@example.com", "b@example.com"), request.forward_to)
        assertEquals(listOf("a@example.com"), request.removed_destinations)
        assertEquals("c@example.com", request.name)
        assertEquals(false, request.keep_copy)
    }

    @Test
    fun `replacing an address with another one in the rule keeps it once`() {
        val request = rule.update_request("B@example.com", keep_copy = true)

        assertEquals(listOf("B@example.com"), request.forward_to)
        assertEquals(listOf("a@example.com"), request.removed_destinations)
    }

    @Test
    fun `an unchanged address sends no destinations`() {
        val request = rule.update_request("A@example.com", keep_copy = false)

        assertNull(request.forward_to)
        assertNull(request.removed_destinations)
        assertNull(request.name)
    }
}
