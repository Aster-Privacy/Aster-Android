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

data class ManualSaveFailure(val error: ExternalAccountsError, val detail: String? = null)

fun manual_save_failure(t: Throwable): ManualSaveFailure = when (t) {
    is IOException, ApiError.NetworkError -> ManualSaveFailure(ExternalAccountsError.MANUAL_NETWORK)
    is ApiError.RateLimited -> ManualSaveFailure(ExternalAccountsError.MANUAL_RATE_LIMITED)
    is ApiError.ServerError -> ManualSaveFailure(ExternalAccountsError.MANUAL_SERVER, t.code.toString())
    is ApiError.ValidationError -> rejected(t.messages.joinToString("; "))
    is ApiError.PlanLimitExceeded -> ManualSaveFailure(ExternalAccountsError.MANUAL_LIMIT)
    is ApiError.ForbiddenError -> if (t.code == "EXTERNAL_ACCOUNT_LIMIT") {
        ManualSaveFailure(ExternalAccountsError.MANUAL_LIMIT)
    } else rejected(t.detail.takeUnless { it == "forbidden" }.orEmpty())
    is ApiError.Conflict -> rejected(t.detail.takeUnless { it == "conflict" }.orEmpty())
    else -> ManualSaveFailure(ExternalAccountsError.MANUAL_FAILED)
}

private fun rejected(detail: String): ManualSaveFailure =
    if (detail.isBlank()) {
        ManualSaveFailure(ExternalAccountsError.MANUAL_FAILED)
    } else {
        ManualSaveFailure(ExternalAccountsError.MANUAL_REJECTED, detail)
    }
