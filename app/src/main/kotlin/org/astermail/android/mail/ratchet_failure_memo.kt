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

package org.astermail.android.mail

import java.util.concurrent.ConcurrentHashMap

const val RATCHET_FAILURE_MEMO_TTL_MS = 60_000L

fun is_authentication_failure(error: Throwable?): Boolean {
    var current = error
    var depth = 0
    while (current != null && depth < 8) {
        if (current is javax.crypto.AEADBadTagException) return true
        current = current.cause
        depth += 1
    }
    return false
}

class RatchetFailureMemo(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttl_ms: Long = RATCHET_FAILURE_MEMO_TTL_MS,
) {
    private data class Mark(val at_ms: Long, val key_epoch: Long)

    private val marks = ConcurrentHashMap<String, Mark>()

    fun record(message_id: String, authentication_failure: Boolean, key_epoch: Long) {
        if (authentication_failure) {
            marks[message_id] = Mark(clock(), key_epoch)
        } else {
            marks.remove(message_id)
        }
    }

    fun is_recent(message_id: String, key_epoch: Long): Boolean {
        val mark = marks[message_id] ?: return false
        val age = clock() - mark.at_ms
        if (age in 0 until ttl_ms && mark.key_epoch == key_epoch) return true
        marks.remove(message_id)
        return false
    }

    fun forget(message_id: String) {
        marks.remove(message_id)
    }

    fun clear() {
        marks.clear()
    }
}
