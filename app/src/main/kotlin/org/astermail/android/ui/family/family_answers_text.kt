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

package org.astermail.android.ui.family

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.api.family.FamilyConsentRequest
import org.astermail.android.api.family.FamilyPlanPolicy
import org.astermail.android.api.family.FamilyRetentionRule
import org.astermail.android.family.consent_change
import org.astermail.android.family.consent_field
import org.astermail.android.family.consent_line
import org.astermail.android.family.consent_value
import org.astermail.android.family.family_answer_notice
import org.astermail.android.family.family_answers_state
import org.astermail.android.family.family_rule_states
import org.astermail.android.family.filter_lines
import org.astermail.android.family.is_not_enforced
import org.astermail.android.family.is_withdrawn
import org.astermail.android.family.security_lines

@Composable
internal fun rule_lines(rule: FamilyRetentionRule): List<String> = listOf(
    stringResource(R.string.family_answers_line, stringResource(R.string.trash), limit_text(rule.trash_days)),
    stringResource(
        R.string.family_answers_line,
        stringResource(R.string.family_field_spam),
        limit_text(rule.spam_days),
    ),
)

@Composable
private fun limit_text(days: Int?): String = when {
    days == null -> stringResource(R.string.family_value_no_limit)
    days <= 0 -> stringResource(R.string.family_value_never)
    else -> pluralStringResource(R.plurals.duration_n_days, days, days)
}

@StringRes
internal fun rule_status_text(state: family_answers_state): Int {
    val answer = state.policy?.state
    return when {
        state.open_rule != null && answer == family_rule_states.accepted && !state.is_earlier_rule_waiting ->
            R.string.family_rule_ask_again
        state.open_rule != null -> R.string.family_rule_ask
        answer == family_rule_states.accepted -> R.string.family_rule_accepted
        else -> R.string.family_rule_declined
    }
}

@StringRes
internal fun notice_text(notice: family_answer_notice): Int = when (notice) {
    family_answer_notice.offline -> R.string.family_answers_offline
    family_answer_notice.server -> R.string.family_answers_server
    family_answer_notice.rate_limited -> R.string.family_answers_rate_limited
    family_answer_notice.rule_changed -> R.string.family_answers_rule_changed
    family_answer_notice.rule_settled -> R.string.family_answers_rule_settled
    family_answer_notice.not_member -> R.string.family_answers_not_member
    family_answer_notice.consent_changed -> R.string.family_answers_changed
    family_answer_notice.consent_cancelled -> R.string.family_answers_cancelled
    family_answer_notice.consent_settled -> R.string.family_answers_settled
    family_answer_notice.consent_accepted -> R.string.family_answers_accepted
    family_answer_notice.consent_declined -> R.string.family_answers_declined
    family_answer_notice.plan_changed -> R.string.family_plan_policy_changed
}

@StringRes
internal fun request_title(kind: String): Int = when (kind) {
    "retention_policy" -> R.string.family_change_retention
    "security_policy" -> R.string.family_change_security
    "filter_create" -> R.string.family_change_filter_create
    "filter_enable" -> R.string.family_change_filter_enable
    else -> R.string.family_change_other
}

@StringRes
internal fun request_status_text(request: FamilyConsentRequest): Int? = when {
    request.is_withdrawn() -> R.string.family_answers_withdrawn
    !request.responded || request.accepted == null -> null
    request.accepted == true -> R.string.family_answers_accepted
    else -> R.string.family_answers_declined
}

@Composable
internal fun change_text(change: consent_change): List<String> = when (change) {
    is consent_change.lines -> change.items.map { change_line(it) }
    consent_change.no_details -> listOf(stringResource(R.string.family_answers_no_details))
    consent_change.unreadable -> listOf(stringResource(R.string.family_answers_unreadable))
}

@Composable
internal fun plan_policy_lines(policy: FamilyPlanPolicy): List<String> = buildList {
    security_lines(policy.security).forEach { line ->
        add(change_line(line))
        if (is_not_enforced(line)) {
            add(stringResource(R.string.family_request_not_enforced, stringResource(field_label(line.field))))
        }
    }
    policy.filters.forEach { filter ->
        add(filter_lines(filter).map { change_line(it) }.joinToString("\n"))
    }
    if (policy.filters.isNotEmpty()) add(stringResource(R.string.family_plan_filters_not_applied))
}

@Composable
private fun change_line(line: consent_line): String {
    val label = stringResource(field_label(line.field))
    val value = value_text(line.field, line.value)
    val previous = line.previous ?: return stringResource(R.string.family_answers_line, label, value)
    return stringResource(R.string.family_answers_line_changed, label, value, value_text(line.field, previous))
}

@StringRes
private fun field_label(field: consent_field): Int = when (field) {
    consent_field.trash -> R.string.trash
    consent_field.spam -> R.string.family_field_spam
    consent_field.sent -> R.string.sent
    consent_field.all_mail -> R.string.all_mail
    consent_field.applies_to_members -> R.string.family_field_applies_to_members
    consent_field.two_factor -> R.string.family_field_two_factor
    consent_field.two_factor_grace -> R.string.family_field_two_factor_grace
    consent_field.mail_apps -> R.string.family_field_mail_apps
    consent_field.max_sessions -> R.string.family_field_max_sessions
    consent_field.session_timeout -> R.string.family_field_session_timeout
    consent_field.block_forwarding -> R.string.family_field_block_forwarding
    consent_field.filter_name -> R.string.name
    consent_field.filter_description -> R.string.family_field_description
    consent_field.filter_type -> R.string.family_field_filter_type
    consent_field.filter_checks -> R.string.family_field_checks
    consent_field.filter_operator -> R.string.family_field_condition
    consent_field.filter_value -> R.string.family_field_value
    consent_field.filter_action -> R.string.family_field_action
    consent_field.filter_applies_to -> R.string.family_field_applies_to
    consent_field.filter_enabled -> R.string.family_field_turned_on
}

@Composable
private fun value_text(field: consent_field, value: consent_value): String = when (value) {
    consent_value.no_limit -> stringResource(R.string.family_value_no_limit)
    consent_value.never -> stringResource(R.string.family_value_never)
    is consent_value.days -> pluralStringResource(R.plurals.duration_n_days, value.count, value.count)
    is consent_value.hours -> pluralStringResource(R.plurals.settings_val_hours, value.count, value.count)
    is consent_value.number -> value.count.toString()
    is consent_value.flag -> stringResource(if (value.is_on) R.string.family_value_yes else R.string.family_value_no)
    is consent_value.text -> choice_label(field, value.value)?.let { stringResource(it) } ?: value.value
}

@StringRes
internal fun choice_label(field: consent_field, value: String): Int? = when (field) {
    consent_field.filter_type, consent_field.filter_action -> when (value) {
        "block" -> R.string.block
        "allow" -> R.string.family_value_allow
        "tag" -> R.string.family_value_tag
        "redirect" -> R.string.family_value_redirect
        "trash" -> R.string.move_to_trash
        "archive" -> R.string.archive
        else -> null
    }
    consent_field.filter_checks -> when (value) {
        "from" -> R.string.family_value_sender
        "to" -> R.string.family_value_recipient
        "subject" -> R.string.subject
        "domain" -> R.string.family_value_domain
        "ip" -> R.string.family_value_ip
        else -> null
    }
    consent_field.filter_operator -> if (value == "contains") R.string.family_value_contains else null
    consent_field.filter_applies_to -> when (value) {
        "all" -> R.string.family_value_everyone
        "members" -> R.string.family_value_members
        else -> null
    }
    else -> null
}

internal fun has_limit(rule: FamilyRetentionRule): Boolean =
    (rule.trash_days ?: 0) > 0 || (rule.spam_days ?: 0) > 0

@Composable
internal fun accept_lines(rule: FamilyRetentionRule): List<String> =
    if (has_limit(rule)) listOf(stringResource(R.string.family_rule_accept_deletes)) else emptyList()

internal fun decline_rule_texts(state: family_answers_state): List<Int> = when {
    state.is_earlier_rule_waiting -> listOf(R.string.family_rule_decline_waiting)
    state.policy?.state == family_rule_states.accepted -> listOf(R.string.family_rule_decline_keeps)
    state.policy?.state == family_rule_states.legacy ->
        listOf(R.string.family_rule_decline_message, R.string.family_rule_decline_sooner)
    else -> listOf(R.string.family_rule_decline_message)
}

internal data class change_effect(@StringRes val text: Int, val field: consent_field? = null)

internal fun change_effects(kind: String, change: consent_change): List<change_effect> {
    val lines = change as? consent_change.lines ?: return emptyList()
    fun limits(field: consent_field) = lines.items.any { it.field == field && day_limit(it.value) != null }
    fun sets(field: consent_field, is_on: Boolean) =
        lines.items.any { it.field == field && it.value == consent_value.flag(is_on) }
    return when (kind) {
        "retention_policy" -> buildList {
            val has_limit = limits(consent_field.trash) || limits(consent_field.spam)
            if (has_limit && !sets(consent_field.applies_to_members, is_on = false)) {
                add(
                    change_effect(
                        if (starts_deleting(lines)) R.string.family_request_deletes else R.string.family_request_binds,
                    ),
                )
            }
            listOf(consent_field.sent, consent_field.all_mail).filter(::limits).forEach {
                add(change_effect(R.string.family_request_not_enforced, it))
            }
        }
        "security_policy" -> buildList {
            if (sets(consent_field.mail_apps, is_on = false)) {
                add(change_effect(R.string.family_request_not_enforced, consent_field.mail_apps))
            }
            if (sets(consent_field.block_forwarding, is_on = true)) {
                add(change_effect(R.string.family_request_not_enforced, consent_field.block_forwarding))
            }
        }
        "filter_create", "filter_enable" -> listOf(change_effect(R.string.family_request_filter_not_applied))
        else -> emptyList()
    }
}

private fun day_limit(value: consent_value?): Int? = (value as? consent_value.days)?.count?.takeIf { it > 0 }

private fun starts_deleting(change: consent_change.lines): Boolean =
    change.is_new || change.items.any { line ->
        when (line.field) {
            consent_field.applies_to_members -> line.previous == consent_value.flag(false)
            consent_field.trash, consent_field.spam -> {
                val limit = day_limit(line.value)
                val previous = line.previous
                limit != null && previous != null && (day_limit(previous) ?: Int.MAX_VALUE) > limit
            }
            else -> false
        }
    }

@Composable
internal fun effect_lines(kind: String, change: consent_change): List<String> =
    change_effects(kind, change).map { effect ->
        val field = effect.field
        if (field == null) {
            stringResource(effect.text)
        } else {
            stringResource(effect.text, stringResource(field_label(field)))
        }
    }
