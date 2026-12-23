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

package org.astermail.android.forwarding

import kotlin.math.abs
import kotlin.math.ulp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MatchMode

sealed interface ForwardingScope {
    data object All : ForwardingScope
    data object Unreadable : ForwardingScope
    data object Newer : ForwardingScope
    data class Filter(val match_mode: MatchMode, val conditions: List<Condition>) : ForwardingScope
}

private val filter_json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

private const val decimal_tolerance_ulps = 4

private val match_modes = mapOf("all" to MatchMode.ALL, "any" to MatchMode.ANY)

fun forwarding_scope_of(rule: ForwardingRule): ForwardingScope {
    rule.filter?.let { return parse_forwarding_filter(it) }
    if (!rule.conditions_readable) return ForwardingScope.Unreadable
    return when (rule.forward_all) {
        true -> ForwardingScope.All
        false -> ForwardingScope.Unreadable
        null -> legacy_scope(rule.conditions)
    }
}

fun parse_forwarding_filter(raw: JsonObject): ForwardingScope {
    val match_mode = match_modes[(raw["match_mode"] as? JsonPrimitive)?.contentOrNull]
        ?: return ForwardingScope.Newer
    val entries = raw["conditions"] as? JsonArray ?: return ForwardingScope.Newer
    if (entries.isEmpty() || raw.keys.any { it != "match_mode" && it != "conditions" && raw[it] !is JsonNull }) {
        return ForwardingScope.Newer
    }
    val conditions = entries.map { strict_condition(it) ?: return ForwardingScope.Newer }
    return ForwardingScope.Filter(match_mode, conditions)
}

fun forwarding_filter_payload(match_mode: MatchMode, conditions: List<Condition>): JsonObject = JsonObject(
    mapOf(
        "match_mode" to JsonPrimitive(match_modes.entries.first { it.value == match_mode }.key),
        "conditions" to JsonArray(
            conditions.map { filter_json.encodeToJsonElement(Condition.serializer(), it) },
        ),
    ),
)

fun is_same_forwarding_filter(sent: JsonObject, returned: JsonObject): Boolean = is_same_json(sent, returned)

fun is_forwarding_address(address: String): Boolean {
    val at = address.indexOf('@')
    return at > 0 && at == address.lastIndexOf('@') && at < address.length - 1 &&
        address.none { it.isWhitespace() || it == ',' } &&
        address.substring(at + 1).let { domain ->
            domain.contains('.') && !domain.startsWith('.') && !domain.endsWith('.')
        }
}

private fun strict_condition(raw: JsonElement): Condition? {
    val condition = runCatching {
        filter_json.decodeFromJsonElement(Condition.serializer(), raw)
    }.getOrNull() ?: return null
    if (has_unsupported(condition)) return null
    val encoded = runCatching {
        filter_json.encodeToJsonElement(Condition.serializer(), condition)
    }.getOrNull() ?: return null
    return condition.takeIf { is_preserved(raw, encoded) }
}

private fun has_unsupported(condition: Condition): Boolean = when (condition) {
    is Condition.Unsupported -> true
    is Condition.And -> condition.conditions.any(::has_unsupported)
    is Condition.Or -> condition.conditions.any(::has_unsupported)
    is Condition.Not -> has_unsupported(condition.condition)
    else -> false
}

private fun is_preserved(raw: JsonElement, encoded: JsonElement?): Boolean = when (raw) {
    is JsonNull -> true
    is JsonObject -> encoded is JsonObject && raw.all { (key, value) -> is_preserved(value, encoded[key]) }
    is JsonArray -> encoded is JsonArray && raw.size == encoded.size &&
        raw.indices.all { is_preserved(raw[it], encoded[it]) }
    is JsonPrimitive -> encoded is JsonPrimitive && encoded !is JsonNull && same_value(raw, encoded)
}

private fun same_value(raw: JsonPrimitive, encoded: JsonPrimitive): Boolean {
    if (raw.isString || encoded.isString) return raw.isString == encoded.isString && raw.content == encoded.content
    if (raw.content == encoded.content) return true
    val left = raw.content.toBigDecimalOrNull() ?: return false
    val right = encoded.content.toBigDecimalOrNull() ?: return false
    return left.compareTo(right) == 0
}

private fun is_same_json(left: JsonElement, right: JsonElement): Boolean = when (left) {
    is JsonNull -> right is JsonNull
    is JsonObject -> right is JsonObject &&
        (left.keys + right.keys).all { is_same_json(left[it] ?: JsonNull, right[it] ?: JsonNull) }
    is JsonArray -> right is JsonArray && has_same_items(left, right)
    is JsonPrimitive -> right is JsonPrimitive && right !is JsonNull &&
        (same_value(left, right) || same_decimal(left, right))
}

private fun has_same_items(left: JsonArray, right: JsonArray): Boolean {
    val unmatched = right.toMutableList()
    return left.size == right.size && left.all { item ->
        val index = unmatched.indexOfFirst { is_same_json(item, it) }
        if (index >= 0) unmatched.removeAt(index)
        index >= 0
    }
}

private fun same_decimal(left: JsonPrimitive, right: JsonPrimitive): Boolean {
    if (left.isString || right.isString) return false
    if (left.content.toLongOrNull() != null && right.content.toLongOrNull() != null) return false
    val first = left.content.toDoubleOrNull() ?: return false
    val second = right.content.toDoubleOrNull() ?: return false
    return abs(first - second) <= decimal_tolerance_ulps * maxOf(abs(first), abs(second)).ulp
}

private fun legacy_scope(conditions: List<JsonObject>?): ForwardingScope {
    if (conditions == null) return ForwardingScope.Unreadable
    val narrowing = conditions.filter { (it["field"] as? JsonPrimitive)?.contentOrNull != "all" }
    if (narrowing.isEmpty()) return ForwardingScope.All
    val shared = narrowing.map { legacy ->
        val operator = (legacy["operator"] as? JsonPrimitive)?.contentOrNull
        JsonObject(
            legacy.filterKeys { it != "operator" } +
                ("op" to JsonPrimitive(if (operator == "equals") "is" else operator)),
        )
    }
    return parse_forwarding_filter(
        JsonObject(mapOf("match_mode" to JsonPrimitive("all"), "conditions" to JsonArray(shared))),
    )
}
