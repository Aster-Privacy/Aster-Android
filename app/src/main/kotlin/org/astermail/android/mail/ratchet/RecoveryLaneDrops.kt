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
    const val ARM_HOLD_MS = 120_000L
    const val MAX_VIEWERS = 16

    data class Drop(
        val seen_by: Set<String> = emptySet(),
        val armed_until: Map<String, Long> = emptyMap(),
    )

    @Volatile
    internal var clock: () -> Long = { System.nanoTime() / 1_000_000L }

    private val state = MutableStateFlow<Map<String, Drop>>(emptyMap())

    val drops: StateFlow<Map<String, Drop>> = state.asStateFlow()

    fun note_drop(recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        state.update { current -> current + (key to Drop()) }
    }

    fun note_key_present(recipient_email: String) {
        val key = normalize(recipient_email) ?: return
        val now = clock()
        state.update { current ->
            val drop = current[key] ?: return@update current
            if (drop.armed_until.values.any { it > now }) current - key else current
        }
    }

    fun mark_shown(viewer: String, recipient_emails: Collection<String>) {
        val keys = recipient_emails.mapNotNull { normalize(it) }.toSet()
        state.update { current ->
            current.mapValues { (email, drop) ->
                if (email !in keys || viewer in drop.seen_by) {
                    drop
                } else {
                    drop.copy(seen_by = (drop.seen_by + viewer).toList().takeLast(MAX_VIEWERS).toSet())
                }
            }
        }
    }

    fun forget_viewer(viewer: String) {
        state.update { current ->
            current.mapValues { (_, drop) ->
                if (viewer in drop.seen_by) drop.copy(seen_by = drop.seen_by - viewer) else drop
            }
        }
    }

    fun arm(viewer: String, recipient_emails: Collection<String>) {
        val keys = recipient_emails.mapNotNull { normalize(it) }.toSet()
        val until = clock() + ARM_HOLD_MS
        state.update { current ->
            current.mapValues { (email, drop) ->
                if (email in keys && viewer in drop.seen_by) {
                    drop.copy(armed_until = drop.armed_until + (viewer to until))
                } else {
                    drop
                }
            }
        }
    }

    fun hand_off(viewer: String, send_id: String) {
        state.update { current ->
            current.mapValues { (_, drop) ->
                val until = drop.armed_until[viewer] ?: return@mapValues drop
                drop.copy(armed_until = drop.armed_until - viewer + (send_id to until))
            }
        }
    }

    fun disarm(owner: String) {
        state.update { current ->
            current.mapValues { (_, drop) ->
                if (owner in drop.armed_until) drop.copy(armed_until = drop.armed_until - owner) else drop
            }
        }
    }

    inline fun <T> holding(viewer: String, recipient_emails: Collection<String>, block: () -> T): T {
        arm(viewer, recipient_emails)
        try {
            return block()
        } finally {
            disarm(viewer)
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

    fun dropped_among(recipients: Collection<String>, drops: Map<String, Drop>): List<String> {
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
