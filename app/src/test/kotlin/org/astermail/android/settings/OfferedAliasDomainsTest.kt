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

import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.ui.settings.detail.alias_domain_options
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfferedAliasDomainsTest {

    private val before_launch = listOf("astermail.org", "aster.cx", "astermail.me", "astermail.net")

    @Test
    fun a_missing_or_unknown_offer_keeps_the_built_in_domains() {
        assertEquals(before_launch, offered_alias_domains(null))
        assertEquals(before_launch, offered_alias_domains(emptyList()))
        assertEquals(before_launch, offered_alias_domains(listOf("example.com")))
    }

    @Test
    fun the_offer_before_launch_keeps_the_built_in_domains() {
        assertEquals(before_launch, offered_alias_domains(listOf("astermail.org", "aster.cx")))
    }

    @Test
    fun an_earlier_account_gets_aster_me_first_and_keeps_aster_cx() {
        assertEquals(
            listOf("aster.me") + before_launch,
            offered_alias_domains(listOf("aster.me", "astermail.org", "aster.cx")),
        )
    }

    @Test
    fun a_later_account_does_not_get_aster_cx() {
        assertEquals(
            listOf("aster.me", "astermail.org", "astermail.me", "astermail.net"),
            offered_alias_domains(listOf("aster.me", "astermail.org")),
        )
    }

    @Test
    fun offered_domains_are_matched_without_regard_to_case() {
        assertEquals(
            listOf("aster.me", "astermail.org", "astermail.me", "astermail.net"),
            offered_alias_domains(listOf(" Aster.Me ", "ASTERMAIL.ORG")),
        )
    }

    @Test
    fun the_picker_lists_aster_me_first_then_custom_domains_last() {
        val custom = CustomDomain(id = "d1", domain_name = "example.com", status = "active")
        val offer = listOf("aster.me", "astermail.org")
        assertEquals(
            listOf("aster.me", "astermail.org", "example.com"),
            alias_domain_options(listOf(custom), offer, include_premium = false).map { it.domain_name },
        )
        val all = alias_domain_options(listOf(custom), offer)
        assertEquals(
            listOf("astermail.me", "astermail.net"),
            all.filter { it.is_premium }.map { it.domain_name },
        )
        assertEquals("d1", all.last().domain_id)
    }

    @Test
    fun the_plain_name_is_claimed_only_on_aster_me() {
        assertEquals("jane.doe", claimed_alias_name(" Jane.Doe ", "aster.me"))
        assertEquals("jane", claimed_alias_name("jane", " Aster.ME "))
        assertNull(claimed_alias_name("jane", "astermail.org"))
        assertNull(claimed_alias_name("jane", "aster.cx"))
        assertNull(claimed_alias_name("jane", "astermail.me"))
        assertNull(claimed_alias_name("jane", "example.com"))
    }
}
