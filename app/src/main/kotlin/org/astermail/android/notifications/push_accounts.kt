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

package org.astermail.android.notifications

import java.security.MessageDigest

const val LEGACY_PUSH_INSTANCE = "default"

private const val PUSH_INSTANCE_PREFIX = "acct_"

sealed interface push_route {
    data object active : push_route
    data class other(val account_id: String) : push_route
    data object unknown : push_route
}

fun push_instance_for(account_id: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(account_id.toByteArray(Charsets.UTF_8))
    return PUSH_INSTANCE_PREFIX + digest.take(12).joinToString("") { "%02x".format(it) }
}

fun push_route_for(instance: String, account_ids: List<String>, current_id: String?): push_route {
    if (instance == LEGACY_PUSH_INSTANCE) return push_route.active
    val match = account_ids.firstOrNull { push_instance_for(it) == instance } ?: return push_route.unknown
    return if (match == current_id) push_route.active else push_route.other(match)
}

fun push_pref_key(instance: String, base: String): String =
    if (instance == LEGACY_PUSH_INSTANCE) base else "$base@$instance"

fun push_payload_wants_alert(payload: String?): Boolean {
    if (payload == null) return true
    val parsed = runCatching { org.json.JSONObject(payload) }.getOrNull() ?: return false
    val type = parsed.optString("type")
    if (is_mutation_wake(type, parsed.optString("reason"))) return false
    return type == "new_mail" || type == "wake"
}

fun push_payload_item_id(payload: String?): String =
    payload?.let { runCatching { org.json.JSONObject(it).optString("item_id", "") }.getOrNull() }.orEmpty()
