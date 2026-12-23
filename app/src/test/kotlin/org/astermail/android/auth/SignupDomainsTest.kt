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

package org.astermail.android.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class SignupDomainsTest {

    @Test
    fun sign_up_offers_the_current_domains_until_the_new_one_is_live() {
        assertEquals(listOf("astermail.org", "aster.cx"), signup_domains_for(new_domain_live = false))
    }

    @Test
    fun sign_up_offers_aster_me_first_and_drops_aster_cx_once_live() {
        assertEquals(listOf("aster.me", "astermail.org"), signup_domains_for(new_domain_live = true))
    }

    @Test
    fun an_untouched_picker_follows_the_first_offered_domain() {
        assertEquals(
            "aster.me",
            signup_domain_selection("astermail.org", chosen = false, offered = listOf("aster.me", "astermail.org")),
        )
    }

    @Test
    fun a_chosen_domain_stays_while_it_is_offered() {
        assertEquals(
            "astermail.org",
            signup_domain_selection("astermail.org", chosen = true, offered = listOf("aster.me", "astermail.org")),
        )
    }

    @Test
    fun a_chosen_domain_that_is_no_longer_offered_is_replaced() {
        assertEquals(
            "aster.me",
            signup_domain_selection("aster.cx", chosen = true, offered = listOf("aster.me", "astermail.org")),
        )
    }
}
