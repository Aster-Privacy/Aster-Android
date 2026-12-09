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

package org.astermail.android.notifications

internal fun attempt_stamp_after(succeeded: Boolean, attempted_at_ms: Long): Long =
    if (succeeded) attempted_at_ms else 0L

internal const val SUBSCRIBE_REFUSED_WAIT_MS = 6L * 60L * 60L * 1000L

internal fun subscribe_refused_until(status: Int, attempted_at_ms: Long): Long =
    if (status in 400..499 && status != 408 && status != 429) attempted_at_ms + SUBSCRIBE_REFUSED_WAIT_MS else 0L

internal fun subscribe_paused(refused_endpoint: String?, refused_until_ms: Long, endpoint: String, now_ms: Long): Boolean =
    refused_endpoint == endpoint && now_ms < refused_until_ms
