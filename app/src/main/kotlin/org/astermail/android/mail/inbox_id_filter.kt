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

package org.astermail.android.mail

fun Collection<String>.as_id_set(): Set<String> = if (this is Set<String>) this else HashSet(this)

fun List<InboxItem>.filter_in_ids(ids: Collection<String>): List<InboxItem> {
    if (isEmpty() || ids.isEmpty()) return emptyList()
    val id_set = ids.as_id_set()
    return filter { it.id in id_set }
}

fun List<InboxItem>.filter_not_in_ids(ids: Collection<String>): List<InboxItem> {
    if (isEmpty() || ids.isEmpty()) return this
    val id_set = ids.as_id_set()
    return filter { it.id !in id_set }
}
