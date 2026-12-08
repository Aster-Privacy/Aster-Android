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

package org.astermail.android.mail.invite

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

const val calendar_revision_field = "rev_at"

fun next_calendar_revision(now_ms: Long, known: Long): Long = maxOf(now_ms, known + 1)

fun calendar_revision_rejected(revision: Long, known: Long): Boolean = revision < known

fun read_calendar_revision(plaintext_json: String): Long = try {
    val value = calendar_json.parseToJsonElement(plaintext_json).jsonObject[calendar_revision_field]
    (value as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it > 0 } ?: 0L
} catch (t: Exception) {
    0L
}

fun stamp_calendar_revision(plaintext_json: String, revision: Long): String {
    val fields = calendar_json.parseToJsonElement(plaintext_json).jsonObject.toMutableMap()
    fields[calendar_revision_field] = JsonPrimitive(revision)
    return calendar_json.encodeToString(JsonObject.serializer(), JsonObject(fields))
}

fun calendar_revision_key(account_label: String, binding: calendar_binding): String =
    binding.event_id?.let { "$account_label:event:$it" } ?: "$account_label:calendar:${binding.calendar_id}"
