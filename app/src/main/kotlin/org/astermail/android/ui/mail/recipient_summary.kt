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

fun header_recipient_summary(
    to_label: String,
    to_addresses: List<String>,
    cc_addresses: List<String>,
): String {
    val seen = to_addresses.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toMutableSet()
    val parts = mutableListOf<String>()
    val primary = to_label.trim()
    if (primary.isNotEmpty()) {
        parts.add(primary)
    } else {
        to_addresses.map { it.trim() }.filter { it.isNotEmpty() }.forEach { parts.add(it) }
    }
    for (raw in cc_addresses) {
        val address = raw.trim()
        if (address.isEmpty()) continue
        if (seen.add(address.lowercase())) parts.add(address)
    }
    return parts.joinToString(", ")
}
