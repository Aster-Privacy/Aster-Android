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

package org.astermail.android.mail.ratchet

class SelfAwareSeal(
    val shared_body: String,
    val recipient_bodies: Map<String, String>,
)

suspend fun seal_with_self_policy(
    from_addr: String,
    shared_internal: List<String>,
    hidden_bcc: List<String>,
    is_own_address: (String) -> Boolean,
    seal_ratchet: suspend (List<String>) -> String,
    seal_own_copy: suspend (String) -> String,
): SelfAwareSeal {
    val own_shared = shared_internal.filter(is_own_address)
    val ratchet_shared = shared_internal.filterNot(is_own_address)
    val shared_body = if (ratchet_shared.isEmpty() && own_shared.isNotEmpty()) {
        seal_own_copy(own_shared.first())
    } else {
        seal_ratchet(ratchet_shared.ifEmpty { listOf(from_addr) })
    }
    val bodies = LinkedHashMap<String, String>()
    for (recipient in hidden_bcc) {
        bodies[recipient] = if (is_own_address(recipient)) {
            seal_own_copy(recipient)
        } else {
            seal_ratchet(listOf(recipient))
        }
    }
    for (recipient in own_shared) {
        if (recipient !in bodies) bodies[recipient] = seal_own_copy(recipient)
    }
    return SelfAwareSeal(shared_body, bodies)
}
