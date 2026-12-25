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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.api.autoforward.clean_forwarding_addresses
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.ui.settings.mail_rules.condition_save_blocker_of
import org.astermail.android.ui.settings.mail_rules.is_advanced_condition
import org.astermail.android.ui.settings.mail_rules.rule_save_blocker

const val forwarding_max_addresses = 10
const val forwarding_name_max_length = 200

enum class forwarding_scope_access { editable, filter_only, grouped, newer }

enum class forwarding_address_blocker { missing, invalid }

@Serializable
data class forwarding_draft(
    val name: String = "",
    val addresses: List<String> = listOf(""),
    val keep_copy: Boolean = true,
    val forward_all: Boolean = true,
    val match_mode: MatchMode = MatchMode.ALL,
    val conditions: List<Condition> = emptyList(),
)

private val draft_json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    allowSpecialFloatingPointValues = true
}

fun encode_forwarding_draft(draft: forwarding_draft): String =
    draft_json.encodeToString(forwarding_draft.serializer(), draft)

fun decode_forwarding_draft(raw: String?): forwarding_draft? =
    raw?.takeIf { it.isNotBlank() }?.let {
        runCatching { draft_json.decodeFromString(forwarding_draft.serializer(), it) }.getOrNull()
    }

fun forwarding_scope_access_of(rule: ForwardingRule?): forwarding_scope_access {
    if (rule == null) return forwarding_scope_access.editable
    return when (val scope = forwarding_scope_of(rule)) {
        ForwardingScope.All -> forwarding_scope_access.editable
        ForwardingScope.Unreadable -> forwarding_scope_access.filter_only
        ForwardingScope.Newer -> forwarding_scope_access.newer
        is ForwardingScope.Filter ->
            if (scope.conditions.any(::is_advanced_condition)) {
                forwarding_scope_access.grouped
            } else {
                forwarding_scope_access.editable
            }
    }
}

fun forwarding_draft_of(rule: ForwardingRule?): forwarding_draft {
    if (rule == null) return forwarding_draft()
    val scope = forwarding_scope_of(rule)
    val filter = scope as? ForwardingScope.Filter
    return forwarding_draft(
        name = rule.name,
        addresses = rule.forward_to.ifEmpty { listOf("") },
        keep_copy = rule.keep_copy,
        forward_all = scope == ForwardingScope.All,
        match_mode = filter?.match_mode ?: MatchMode.ALL,
        conditions = filter?.conditions.orEmpty(),
    )
}

fun forwarding_address_blocker_of(draft: forwarding_draft): forwarding_address_blocker? {
    val addresses = clean_forwarding_addresses(draft.addresses)
    return when {
        addresses.isEmpty() -> forwarding_address_blocker.missing
        addresses.any { !is_forwarding_address(it) } -> forwarding_address_blocker.invalid
        else -> null
    }
}

fun keeps_stored_scope(
    draft: forwarding_draft,
    access: forwarding_scope_access,
    initial: forwarding_draft?,
): Boolean {
    val same_filter = initial != null &&
        draft.match_mode == initial.match_mode && draft.conditions == initial.conditions
    return when (access) {
        forwarding_scope_access.grouped, forwarding_scope_access.newer -> true
        forwarding_scope_access.filter_only -> draft.conditions.isEmpty() || same_filter
        forwarding_scope_access.editable ->
            initial != null && draft.forward_all == initial.forward_all && (draft.forward_all || same_filter)
    }
}

fun forwarding_filter_blocker_of(
    draft: forwarding_draft,
    access: forwarding_scope_access,
    initial: forwarding_draft?,
): rule_save_blocker? = when {
    keeps_stored_scope(draft, access, initial) -> null
    access == forwarding_scope_access.editable && draft.forward_all -> null
    else -> condition_save_blocker_of(draft.conditions)
}

fun forwarding_change_of(
    draft: forwarding_draft,
    access: forwarding_scope_access,
    initial: forwarding_draft?,
): ForwardingRuleChange {
    val addresses = clean_forwarding_addresses(draft.addresses)
    val keeps_scope = keeps_stored_scope(draft, access, initial)
    val sends_all = !keeps_scope && access == forwarding_scope_access.editable && draft.forward_all
    return ForwardingRuleChange(
        name = draft.name.trim().ifEmpty { addresses.joinToString(", ") }.take(forwarding_name_max_length),
        addresses = addresses,
        keep_copy = draft.keep_copy,
        filter = if (keeps_scope || sends_all) null else forwarding_filter_payload(draft.match_mode, draft.conditions),
        forward_all = if (sends_all) true else null,
    )
}
