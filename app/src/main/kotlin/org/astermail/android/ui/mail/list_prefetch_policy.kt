// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

internal const val MIN_PREFETCH_ROWS = 12
internal const val PREFETCH_SCREENS = 2

internal fun list_prefetch_distance(visible_rows: Int): Int =
    maxOf(MIN_PREFETCH_ROWS, visible_rows * PREFETCH_SCREENS)

internal fun is_near_list_end(total: Int, first_visible: Int, last_visible: Int): Boolean {
    if (total <= 0) return false
    val visible_rows = (last_visible - first_visible + 1).coerceAtLeast(1)
    return (total - last_visible) <= list_prefetch_distance(visible_rows)
}
