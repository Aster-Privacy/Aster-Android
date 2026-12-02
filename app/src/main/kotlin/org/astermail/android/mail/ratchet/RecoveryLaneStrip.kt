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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun interface RecoveryLaneStripper {
    suspend fun strip(item_id: String): Boolean
}

object RecoveryLaneStrip {

    private val envelope_types = setOf("double_ratchet_v1", "double_ratchet_v2")

    private fun ratchet_envelope(value: String): JsonObject? {
        if (!value.startsWith("{")) return null
        val parsed = runCatching { Json.parseToJsonElement(value) as? JsonObject }.getOrNull() ?: return null
        val type = (parsed["type"] as? JsonPrimitive)?.contentOrNull
        if (type !in envelope_types) return null
        val sender = (parsed["sender_identity_key"] as? JsonPrimitive)?.contentOrNull
        if (sender.isNullOrEmpty() || parsed["recipients"] !is JsonObject) return null
        return parsed
    }

    fun without_recovery_lanes(data: JsonObject): JsonObject? {
        var changed = false
        val next = LinkedHashMap(data)
        for ((field, value) in data) {
            val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
            val envelope = ratchet_envelope(text) ?: continue
            val recipients = envelope["recipients"] as JsonObject
            if (recipients.values.none { it is JsonObject && it.containsKey("recovery") }) continue
            val stripped = JsonObject(
                recipients.mapValues { (_, recipient) ->
                    if (recipient is JsonObject) JsonObject(recipient - "recovery") else recipient
                },
            )
            val rebuilt = JsonObject(LinkedHashMap(envelope).apply { put("recipients", stripped) })
            next[field] = JsonPrimitive(rebuilt.toString())
            changed = true
        }
        return if (changed) JsonObject(next) else null
    }
}
