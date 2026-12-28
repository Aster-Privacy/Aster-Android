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

package org.astermail.android.ui.mail

import org.astermail.android.security.SenderTrustContext
import org.astermail.android.security.saved_contact_name

private val own_authored_item_types = setOf("sent", "draft", "drafts", "scheduled")

fun envelope_recipient_names(to: List<Pair<String, String>>, own_email: String?): List<String> =
    envelope_recipients(to, own_email).map { it.first }

fun envelope_recipient_addresses(to: List<Pair<String, String>>, own_email: String?): List<String> =
    envelope_recipients(to, own_email).map { it.second }

private fun envelope_recipients(to: List<Pair<String, String>>, own_email: String?): List<Pair<String, String>> {
    val own = own_email?.trim()?.lowercase().orEmpty()
    val seen = LinkedHashSet<String>()
    val recipients = mutableListOf<Pair<String, String>>()
    for ((name, address) in to) {
        val clean_address = address.trim().trimStart('<').trimEnd('>')
        if (own.isNotEmpty() && clean_address.lowercase() == own) continue
        val label = name.trim().ifBlank { clean_address }
        if (label.isBlank()) continue
        if (seen.add(clean_address.lowercase().ifBlank { label.lowercase() })) {
            recipients.add(label to clean_address)
        }
    }
    return recipients
}

fun saved_recipient_names(
    names: List<String>,
    addresses: List<String>,
    context: SenderTrustContext,
): List<String> {
    val aligned = names.size == addresses.size
    return names.mapIndexed { position, name ->
        saved_contact_name(if (aligned) addresses[position] else name, context).ifEmpty { name }
    }
}

fun Email.with_saved_recipients(context: SenderTrustContext): Email {
    if (outgoing_recipients.isEmpty() && outgoing_avatar == null) return this
    val names = saved_recipient_names(outgoing_recipients, outgoing_addresses, context)
    val avatar = outgoing_avatar?.let { (name, address) ->
        saved_contact_name(address, context).ifEmpty { name } to address
    }
    if (names == outgoing_recipients && avatar == outgoing_avatar) return this
    return copy(outgoing_recipients = names, outgoing_avatar = avatar)
}

fun outgoing_row_recipients(
    item_type: String?,
    named: List<String>,
    addresses: List<String>,
    own_email: String?,
): List<String> {
    if (item_type?.trim()?.lowercase() !in own_authored_item_types) return emptyList()
    if (named.isNotEmpty()) return named
    val own = own_email?.trim()?.lowercase().orEmpty()
    return addresses.map { it.trim() }.filter { it.isNotEmpty() && it.lowercase() != own }.distinct()
}

fun outgoing_row_avatar(
    item_type: String?,
    named: List<String>,
    addresses: List<String>,
    own_email: String?,
): Pair<String, String>? {
    if (item_type?.trim()?.lowercase() !in own_authored_item_types) return null
    val own = own_email?.trim()?.lowercase().orEmpty()
    val address = addresses.map { it.trim().trimStart('<').trimEnd('>') }
        .firstOrNull { it.isNotEmpty() && it.lowercase() != own }
        .orEmpty()
    val name = named.firstOrNull { it.isNotBlank() }?.trim() ?: address
    if (name.isEmpty() && address.isEmpty()) return null
    return name to address
}
