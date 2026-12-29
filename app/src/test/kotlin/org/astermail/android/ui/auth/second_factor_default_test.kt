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
import org.junit.Test

class second_factor_default_test {
    @Test
    fun asks_for_the_authenticator_code_first_when_both_are_set_up() {
        assertEquals("totp", default_second_factor_method(totp_available = true, passkey_available = true))
    }

    @Test
    fun uses_the_passkey_when_there_is_no_authenticator() {
        assertEquals("passkey", default_second_factor_method(totp_available = false, passkey_available = true))
    }

    @Test
    fun falls_back_to_a_recovery_code() {
        assertEquals("backup", default_second_factor_method(totp_available = false, passkey_available = false))
    }
}
