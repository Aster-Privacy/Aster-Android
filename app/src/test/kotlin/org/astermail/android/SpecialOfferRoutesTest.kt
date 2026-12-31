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

package org.astermail.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecialOfferRoutesTest {

    @Test
    fun the_offer_stays_hidden_on_every_sign_in_route() {
        listOf(
            "register",
            "sign_in",
            "sign_in?email={email}",
            "forgot_password",
            "forgot_password?email={email}",
            "guard_approve/{id}",
            "welcome",
            "onboarding",
        ).forEach { assertFalse(it, special_offer_allowed_on(it)) }
    }

    @Test
    fun the_offer_can_show_on_mail_routes() {
        listOf(
            "inbox",
            "settings",
            "mail_detail/{email_id}?swipe={swipe}&chain={chain}",
            null,
        ).forEach { assertTrue(it.toString(), special_offer_allowed_on(it)) }
    }
}
