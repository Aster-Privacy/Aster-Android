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

package org.astermail.android.crypto

fun normalize_address_ignoring_dots(address: String): String {
    val lowered = address.lowercase().trim()
    val at = lowered.lastIndexOf('@')
    if (at == -1) return lowered.replace(".", "")
    return lowered.substring(0, at).replace(".", "") + lowered.substring(at)
}

fun same_address_ignoring_dots(left: String?, right: String?): Boolean {
    if (left.isNullOrBlank() || right.isNullOrBlank()) return false
    return normalize_address_ignoring_dots(left) == normalize_address_ignoring_dots(right)
}

private val dot_insensitive_domains = setOf("astermail.org", "aster.cx", "aster.me")

fun same_mailbox(left: String?, right: String?): Boolean {
    if (left.isNullOrBlank() || right.isNullOrBlank()) return false
    return mailbox_key(left) == mailbox_key(right)
}

private fun mailbox_key(address: String): String {
    val lowered = address.lowercase().trim()
    val at = lowered.lastIndexOf('@')
    if (at == -1) return lowered
    val domain = lowered.substring(at + 1)
    if (domain !in dot_insensitive_domains) return lowered
    return lowered.substring(0, at).replace(".", "") + lowered.substring(at)
}

fun identity_addresses_for(address: String): List<String> {
    val trimmed = address.trim()
    val at = trimmed.lastIndexOf('@')
    if (at <= 0) return if (trimmed.isEmpty()) emptyList() else listOf(trimmed)
    val local_part = trimmed.substring(0, at)
    val domain = trimmed.substring(at + 1)
    if ('.' !in local_part || domain.lowercase() !in dot_insensitive_domains) return listOf(trimmed)
    val dotless = local_part.replace(".", "")
    if (dotless.isEmpty()) return listOf(trimmed)
    return listOf(trimmed, "$dotless@$domain")
}
