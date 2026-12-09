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

package org.astermail.android.ui.search

internal enum class SearchEmptyKind { INDEXING, LIMITED, CONFIRMED }

internal fun body_outcome_key(step: Int, complete: Boolean): Int = step * 2 + if (complete) 1 else 0

internal fun search_empty_kind(
    walk_active: Boolean,
    needs_body: Boolean,
    body_indexing: Boolean,
    body_complete: Boolean,
    index_complete: Boolean,
    outcome_current: Boolean = true,
): SearchEmptyKind = when {
    walk_active -> SearchEmptyKind.INDEXING
    needs_body && body_indexing -> SearchEmptyKind.INDEXING
    !index_complete || (needs_body && (!body_complete || !outcome_current)) -> SearchEmptyKind.LIMITED
    else -> SearchEmptyKind.CONFIRMED
}
