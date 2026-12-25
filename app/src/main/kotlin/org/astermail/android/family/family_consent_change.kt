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

package org.astermail.android.family

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.astermail.android.api.family.FamilyConsentRequest

enum class consent_field {
    trash,
    spam,
    sent,
    all_mail,
    applies_to_members,
    two_factor,
    two_factor_grace,
    mail_apps,
    max_sessions,
    session_timeout,
    block_forwarding,
    filter_name,
    filter_description,
    filter_type,
    filter_checks,
    filter_operator,
    filter_value,
    filter_action,
    filter_applies_to,
    filter_enabled,
}

sealed interface consent_value {
    data object no_limit : consent_value
    data object never : consent_value
    data class days(val count: Int) : consent_value
    data class hours(val count: Int) : consent_value
    data class number(val count: Int) : consent_value
    data class flag(val is_on: Boolean) : consent_value
    data class text(val value: String) : consent_value
}

data class consent_line(
    val field: consent_field,
    val value: consent_value,
    val previous: consent_value? = null,
)

sealed interface consent_change {
    data class lines(val items: List<consent_line>, val is_new: Boolean = false) : consent_change
    data object no_details : consent_change
    data object unreadable : consent_change
}

private class unreadable_change : IllegalArgumentException()

private enum class value_shape { retention, days, hours, number, flag, text, optional_text }

private class field_rule(val key: String, val field: consent_field, val shape: value_shape)

private class kind_rule(
    val fields: List<field_rule>,
    val ignored: Set<String> = emptySet(),
    val only_changed: Boolean = false,
)

private val retention_kind = kind_rule(
    listOf(
        field_rule("trash_retention_days", consent_field.trash, value_shape.retention),
        field_rule("spam_retention_days", consent_field.spam, value_shape.retention),
        field_rule("sent_retention_days", consent_field.sent, value_shape.retention),
        field_rule("all_mail_retention_days", consent_field.all_mail, value_shape.retention),
        field_rule("enforce_on_members", consent_field.applies_to_members, value_shape.flag),
    ),
)

private val security_kind = kind_rule(
    listOf(
        field_rule("require_2fa", consent_field.two_factor, value_shape.flag),
        field_rule("require_2fa_grace_days", consent_field.two_factor_grace, value_shape.days),
        field_rule("allow_imap_smtp", consent_field.mail_apps, value_shape.flag),
        field_rule("max_sessions_per_member", consent_field.max_sessions, value_shape.number),
        field_rule("session_timeout_hours", consent_field.session_timeout, value_shape.hours),
        field_rule("block_external_forwarding", consent_field.block_forwarding, value_shape.flag),
    ),
    only_changed = true,
)

private val filter_kind = kind_rule(
    listOf(
        field_rule("name", consent_field.filter_name, value_shape.text),
        field_rule("description", consent_field.filter_description, value_shape.optional_text),
        field_rule("filter_type", consent_field.filter_type, value_shape.text),
        field_rule("field", consent_field.filter_checks, value_shape.text),
        field_rule("operator", consent_field.filter_operator, value_shape.text),
        field_rule("value", consent_field.filter_value, value_shape.text),
        field_rule("action", consent_field.filter_action, value_shape.text),
        field_rule("applies_to", consent_field.filter_applies_to, value_shape.text),
        field_rule("is_enabled", consent_field.filter_enabled, value_shape.flag),
    ),
    ignored = setOf("filter_id", "priority"),
)

private val known_kinds = mapOf(
    "retention_policy" to retention_kind,
    "security_policy" to security_kind,
    "filter_create" to filter_kind,
    "filter_enable" to filter_kind,
)

fun read_consent_change(request: FamilyConsentRequest): consent_change {
    val change = request.change?.takeUnless { it is JsonNull } ?: return consent_change.no_details
    val rule = known_kinds[request.kind] ?: return consent_change.unreadable
    return try {
        val lines = change_lines(change, rule)
        if (lines.items.isEmpty()) consent_change.unreadable else lines
    } catch (_: unreadable_change) {
        consent_change.unreadable
    }
}

private fun change_lines(change: JsonElement, rule: kind_rule): consent_change.lines {
    val parts = change as? JsonObject ?: throw unreadable_change()
    val new_part = parts["new"] as? JsonObject ?: throw unreadable_change()
    val old_part = when (val old = parts["old"]) {
        null, JsonNull -> null
        is JsonObject -> old
        else -> throw unreadable_change()
    }
    val known = rule.fields.mapTo(mutableSetOf()) { it.key } + rule.ignored
    val has_unknown_change = (new_part.keys + old_part?.keys.orEmpty()).any { key ->
        key !in known && (new_part[key] ?: JsonNull) != (old_part?.get(key) ?: JsonNull)
    }
    if (has_unknown_change) throw unreadable_change()

    val items = rule.fields.mapNotNull { field ->
        val value = read_value(new_part[field.key], field.shape)
        val previous = old_part?.let { read_value(it[field.key], field.shape) }
        when {
            value != null -> consent_line(field.field, value, previous.takeIf { it != value })
            previous != null -> throw unreadable_change()
            else -> null
        }
    }
    if (!rule.only_changed || old_part == null) return consent_change.lines(items, is_new = old_part == null)
    return consent_change.lines(items.filter { it.previous != null }.ifEmpty { items })
}

private fun read_value(element: JsonElement?, shape: value_shape): consent_value? {
    val primitive = when (element) {
        null, JsonNull -> null
        is JsonPrimitive -> element
        else -> throw unreadable_change()
    }
    return when (shape) {
        value_shape.retention -> primitive?.let {
            val count = whole_number(it)
            if (count <= 0) consent_value.never else consent_value.days(count)
        } ?: consent_value.no_limit
        value_shape.days -> consent_value.days(whole_number(primitive ?: throw unreadable_change()))
        value_shape.hours -> primitive?.let { consent_value.hours(whole_number(it)) } ?: consent_value.no_limit
        value_shape.number -> primitive?.let { consent_value.number(whole_number(it)) } ?: consent_value.no_limit
        value_shape.flag -> consent_value.flag(
            primitive?.takeUnless { it.isString }?.booleanOrNull ?: throw unreadable_change(),
        )
        value_shape.text -> consent_value.text(
            primitive?.takeIf { it.isString && it.content.isNotBlank() }?.content ?: throw unreadable_change(),
        )
        value_shape.optional_text ->
            primitive?.content?.takeIf { it.isNotBlank() }?.let { consent_value.text(it) }
    }
}

private fun whole_number(primitive: JsonPrimitive): Int =
    primitive.takeUnless { it.isString }?.intOrNull ?: throw unreadable_change()
