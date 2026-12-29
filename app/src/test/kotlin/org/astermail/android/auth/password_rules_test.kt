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

import org.astermail.android.is_logo_request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordRulesTest {

    @Test
    fun `a new password follows the sign-up rules`() {
        assertTrue(meets_password_rules("Abcdefghij12"))
        assertFalse(meets_password_rules("abcdefghijkl"))
        assertFalse(meets_password_rules("ABCDEFGHIJ12"))
        assertFalse(meets_password_rules("Abcdefghijkl"))
        assertFalse(meets_password_rules("Abc12"))
    }

    @Test
    fun `logo requests are told apart from account requests`() {
        assertTrue(is_logo_request("/api/images/v2/favicon/example.com"))
        assertFalse(is_logo_request("/api/mail/v1/messages"))
    }
}
