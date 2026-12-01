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

package org.astermail.android.ui.mail

fun normalize_kept_sender(email: String): String = email.trim().lowercase()

fun is_sender_kept(kept: List<String>?, email: String): Boolean {
    val key = normalize_kept_sender(email)
    return key.isNotEmpty() && kept.orEmpty().any { normalize_kept_sender(it) == key }
}

fun add_kept_sender(kept: List<String>?, email: String): List<String> {
    val current = kept.orEmpty().map { normalize_kept_sender(it) }.filter { it.isNotEmpty() }.distinct()
    val key = normalize_kept_sender(email)
    if (key.isEmpty() || key in current) return current
    return current + key
}
