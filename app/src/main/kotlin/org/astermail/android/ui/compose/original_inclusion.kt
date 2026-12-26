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

package org.astermail.android.ui.compose

internal fun original_included(
    pgp_encrypted: Boolean,
    signature_valid: Boolean,
    is_forward: Boolean,
    sender_email: String,
    recipients: List<String>,
    own_addresses: List<String>,
    confirmed_for: List<String>?,
): Boolean {
    if (!pgp_encrypted) return true
    val own = own_addresses.map { it.trim().lowercase() }.toSet()
    val others = recipients.map { it.trim().lowercase() }.filter { it.isNotEmpty() && it !in own }.toSet()
    if (confirmed_for != null && confirmed_for.containsAll(others)) return true
    val sender = sender_email.trim().lowercase()
    return !is_forward && signature_valid && others == setOf(sender)
}

internal fun recipients_to_confirm(recipients: List<String>): ArrayList<String> =
    ArrayList(recipients.map { it.trim().lowercase() }.filter { it.isNotEmpty() })

internal fun draft_original_held(
    has_original_content: Boolean,
    source_known: Boolean,
    source_unreadable: Boolean,
    pgp_encrypted: Boolean,
    signature_valid: Boolean,
    is_forward: Boolean,
    sender_email: String,
    recipients: List<String>,
    own_addresses: List<String>,
    confirmed_for: List<String>?,
): Boolean {
    if (!has_original_content || !(source_known || source_unreadable)) return false
    return !original_included(
        pgp_encrypted = source_unreadable || pgp_encrypted,
        signature_valid = signature_valid,
        is_forward = is_forward,
        sender_email = sender_email,
        recipients = recipients,
        own_addresses = own_addresses,
        confirmed_for = confirmed_for,
    )
}
