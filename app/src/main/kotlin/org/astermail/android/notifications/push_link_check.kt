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

internal const val LINK_SILENCE_LIMIT_MS = 90_000L
internal const val LINK_CHECK_INTERVAL_MS = 10L * 60L * 1000L
internal const val RECONNECT_AWAKE_LIMIT_MS = 60_000L

internal fun link_usable(
    authenticated: Boolean,
    opened_on: Long?,
    default_network: Long?,
    silent_for_ms: Long,
): Boolean = authenticated &&
    (default_network == null || opened_on == null || opened_on == default_network) &&
    silent_for_ms < LINK_SILENCE_LIMIT_MS

internal fun lost_open_link(opened_on: Long?, lost: Long): Boolean = opened_on == null || opened_on == lost

internal fun reconnect_awake_ms(wait_ms: Long): Long? =
    if (wait_ms <= RECONNECT_AWAKE_LIMIT_MS) wait_ms + 20_000L else null

internal fun has_newer_session(ended: String?, saved: String?): Boolean =
    !saved.isNullOrBlank() && saved != ended
