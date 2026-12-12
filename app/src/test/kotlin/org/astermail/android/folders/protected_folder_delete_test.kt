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

package org.astermail.android.folders

import org.astermail.android.api.ApiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class protected_folder_delete_test {
    @Test
    fun server_code_demand_asks_for_the_code() {
        val t = ApiError.ValidationError(listOf("2FA code required"), code = "TWO_FACTOR_CODE_REQUIRED")
        assertEquals(protected_delete_outcome.needs_code, protected_delete_outcome_of(t))
    }

    @Test
    fun wrong_code_keeps_the_dialog_for_another_try() {
        val t = ApiError.ValidationError(listOf("Invalid 2FA code"), code = "INVALID_TWO_FACTOR_CODE")
        assertEquals(protected_delete_outcome.wrong_code, protected_delete_outcome_of(t))
    }

    @Test
    fun other_errors_fail() {
        assertEquals(protected_delete_outcome.failed, protected_delete_outcome_of(ApiError.NetworkError))
        val t = ApiError.ValidationError(listOf("bad"), code = "ACCOUNT_PASSWORD_REQUIRED")
        assertEquals(protected_delete_outcome.failed, protected_delete_outcome_of(t))
    }

    @Test
    fun code_field_appears_when_server_asks_even_if_status_is_unknown() {
        assertTrue(protected_delete_shows_code(totp_enabled = false, server_needs_code = true))
        assertTrue(protected_delete_shows_code(totp_enabled = true, server_needs_code = false))
    }
}
