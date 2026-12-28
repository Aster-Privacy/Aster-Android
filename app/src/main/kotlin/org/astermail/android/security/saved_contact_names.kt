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

package org.astermail.android.security

import java.util.Locale

private class SavedNameIndex(
    val contacts: List<SenderTrustContact>,
    val names: Map<String, String>,
)

@Volatile
private var saved_name_index = SavedNameIndex(emptyList(), emptyMap())

private fun address_key(address: String): String = address.trim().lowercase(Locale.ROOT)

private fun saved_names(contacts: List<SenderTrustContact>): Map<String, String> {
    val current = saved_name_index
    if (current.contacts === contacts) return current.names
    val names = HashMap<String, String>()
    for (contact in contacts) {
        val name = contact.name.trim()
        if (name.isEmpty()) continue
        for (email in contact.emails) names.putIfAbsent(address_key(email), name)
    }
    saved_name_index = SavedNameIndex(contacts, names)
    return names
}

fun saved_contact_name(
    address: String?,
    context: SenderTrustContext = SenderTrustStore.context.value,
): String {
    if (address.isNullOrBlank() || context.contacts.isEmpty()) return ""
    return saved_names(context.contacts)[address_key(address)].orEmpty()
}
