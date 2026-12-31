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

package org.astermail.android.imports

import java.io.IOException
import org.astermail.android.api.ApiError
import org.junit.Assert.assertEquals
import org.junit.Test

class manual_save_failure_test {

    @Test
    fun a_network_drop_is_not_blamed_on_the_credentials() {
        assertEquals(ExternalAccountsError.MANUAL_NETWORK, manual_save_failure(IOException("reset")).error)
        assertEquals(ExternalAccountsError.MANUAL_NETWORK, manual_save_failure(ApiError.NetworkError).error)
    }

    @Test
    fun server_failures_carry_the_status() {
        assertEquals(
            ManualSaveFailure(ExternalAccountsError.MANUAL_SERVER, "500"),
            manual_save_failure(ApiError.ServerError(500)),
        )
    }

    @Test
    fun a_full_plan_is_not_blamed_on_the_password() {
        assertEquals(
            ExternalAccountsError.MANUAL_LIMIT,
            manual_save_failure(ApiError.ForbiddenError(detail = "limit", code = "EXTERNAL_ACCOUNT_LIMIT")).error,
        )
    }

    @Test
    fun rate_limits_say_to_wait() {
        assertEquals(ExternalAccountsError.MANUAL_RATE_LIMITED, manual_save_failure(ApiError.RateLimited()).error)
    }

    @Test
    fun a_rejection_shows_the_server_reason() {
        assertEquals(
            ManualSaveFailure(ExternalAccountsError.MANUAL_REJECTED, "tag_token too long"),
            manual_save_failure(ApiError.ValidationError(listOf("tag_token too long"))),
        )
        assertEquals(ExternalAccountsError.MANUAL_FAILED, manual_save_failure(ApiError.ForbiddenError()).error)
    }
}
