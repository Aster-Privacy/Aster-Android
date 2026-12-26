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

package org.astermail.android.mail

import kotlinx.coroutines.delay

internal val ATTACHMENT_META_RETRY_DELAYS_MS = listOf(1_000L, 4_000L)

internal suspend fun <T> retry_result(delays_ms: List<Long>, attempt: suspend () -> Result<T>): Result<T> {
    var result = attempt()
    for (wait in delays_ms) {
        if (result.isSuccess) break
        delay(wait)
        result = attempt()
    }
    return result
}
