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

package org.astermail.android.mail.ratchet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object RecoveryLaneDrops {
    const val SHOWN_AFTER_MS = 2_000L

    private val state = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    val drops: StateFlow<Map<String, Boolean>> = state.asStateFlow()

    fun note_drop(recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        state.update { current -> if (key in current) current else current + (key to false) }
    }

    fun note_key_present(recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        state.update { current -> if (current[key] == true) current - key else current }
    }

    fun mark_shown(recipient_emails: Collection<String>) {
        val keys = recipient_emails.mapNotNull { normalize(it) }.toSet()
        state.update { current ->
            if (keys.none { current[it] == false }) {
                current
            } else {
                current.mapValues { (email, shown) -> shown || email in keys }
            }
        }
    }

    fun dismiss(recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        state.update { current -> current - key }
    }

    fun is_dropped(recipient_email: String): Boolean {
        val key = normalize(recipient_email) ?: return false
        return key in state.value
    }

    fun clear() {
        state.value = emptyMap()
    }

    fun dropped_among(recipients: Collection<String>, drops: Map<String, Boolean>): List<String> {
        if (drops.isEmpty()) return emptyList()
        return recipients.mapNotNull { normalize(it) }.distinct().filter { it in drops }
    }

    private fun normalize(recipient: String): String? {
        val trimmed = recipient.trim()
        val start = trimmed.lastIndexOf('<')
        val end = trimmed.lastIndexOf('>')
        val address = if (start >= 0 && end > start) trimmed.substring(start + 1, end) else trimmed
        return address.trim().lowercase(java.util.Locale.ROOT).takeIf { it.isNotEmpty() }
    }
}
