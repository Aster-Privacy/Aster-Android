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

import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class AliasUsageTest {

    @Test
    fun custom_domain_addresses_count_toward_the_plan() {
        val aliases = (1..5).map { AliasInfo(id = "alias-$it") }
        val addresses = (1..2).map { CustomDomainAddressInfo(id = "address-$it", domain_name = "example.com") }

        assertEquals(7, counted_alias_usage(aliases, addresses))
    }

    @Test
    fun random_aliases_and_a_kept_primary_address_are_free() {
        val aliases = listOf(
            AliasInfo(id = "named"),
            AliasInfo(id = "random", is_random = true),
            AliasInfo(id = "primary", is_retained_primary = true),
        )

        assertEquals(1, counted_alias_usage(aliases, emptyList()))
    }
}
