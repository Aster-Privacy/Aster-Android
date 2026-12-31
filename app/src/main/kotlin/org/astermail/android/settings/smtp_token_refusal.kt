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

import org.astermail.android.R
import org.astermail.android.api.ApiError

fun smtp_token_refusal_string_res(t: Throwable): Int? {
    val refusal = t as? ApiError.ForbiddenError ?: return null
    return when (refusal.code) {
        null, "FORBIDDEN" -> R.string.smtp_token_error_refused
        "SMTP_TOKEN_PLAN_REQUIRED" -> R.string.smtp_token_error_plan_required
        "SMTP_TOKEN_LIMIT_REACHED" -> R.string.smtp_token_error_limit_reached
        "SMTP_TOKEN_UNAVAILABLE" -> R.string.smtp_token_error_unavailable
        "SMTP_TOKEN_ADDRESS_DISABLED" -> R.string.smtp_token_error_address_disabled
        "SMTP_TOKEN_ADDRESS_UNVERIFIED" -> R.string.smtp_token_error_address_unverified
        else -> null
    }
}
