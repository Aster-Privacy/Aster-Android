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

enum class protected_delete_outcome {
    deleted,
    needs_code,
    wrong_code,
    failed,
}

private val code_required_codes = setOf("TWO_FACTOR_CODE_REQUIRED", "TOTP_REQUIRED")
private val wrong_code_codes = setOf("INVALID_TWO_FACTOR_CODE", "TOTP_CODE_REPLAYED")

fun protected_delete_outcome_of(t: Throwable): protected_delete_outcome {
    val code = when (t) {
        is ApiError.ValidationError -> t.code
        is ApiError.ForbiddenError -> t.code
        is ApiError.Conflict -> t.code
        else -> null
    }
    return when (code) {
        in code_required_codes -> protected_delete_outcome.needs_code
        in wrong_code_codes -> protected_delete_outcome.wrong_code
        else -> protected_delete_outcome.failed
    }
}

fun protected_delete_shows_code(totp_enabled: Boolean, server_needs_code: Boolean): Boolean =
    totp_enabled || server_needs_code
