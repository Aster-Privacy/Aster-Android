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

import org.astermail.android.security.SenderTrustContext
import org.astermail.android.security.SenderTrustStore
import org.astermail.android.security.saved_contact_name

fun header_recipient_summary(
    to_label: String,
    to_addresses: List<String>,
    cc_addresses: List<String>,
    context: SenderTrustContext = SenderTrustStore.context.value,
): String {
    val seen = to_addresses.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toMutableSet()
    val parts = mutableListOf<String>()
    val primary = to_label.trim()
    val labels = primary.split(", ").filter { it.isNotEmpty() }
    if (labels.isNotEmpty() && labels.size != to_addresses.size) {
        parts.add(primary)
    } else {
        parts.addAll(saved_recipient_names(labels.ifEmpty { to_addresses.map { it.trim() } }, to_addresses, context))
        parts.removeAll { it.isEmpty() }
    }
    for (raw in cc_addresses) {
        val address = raw.trim()
        if (address.isEmpty()) continue
        if (seen.add(address.lowercase())) {
            parts.add(saved_contact_name(address, context).ifEmpty { address })
        }
    }
    return parts.joinToString(", ")
}
