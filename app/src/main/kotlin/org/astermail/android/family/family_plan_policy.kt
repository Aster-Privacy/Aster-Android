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

package org.astermail.android.family

import org.astermail.android.api.family.FamilyMemberPlanPolicy
import org.astermail.android.api.family.FamilyPlanFilter
import org.astermail.android.api.family.FamilyPlanPolicy
import org.astermail.android.api.family.FamilySecurityPolicy

private fun plan_line(field: consent_field, value: consent_value) =
    consent_line(field = field, value = value, previous = null)

internal fun security_lines(security: FamilySecurityPolicy): List<consent_line> = buildList {
    if (security.require_2fa) {
        add(plan_line(consent_field.two_factor, consent_value.flag(true)))
        add(plan_line(consent_field.two_factor_grace, consent_value.days(security.require_2fa_grace_days)))
    }
    if (!security.allow_imap_smtp) add(plan_line(consent_field.mail_apps, consent_value.flag(false)))
    security.max_sessions_per_member?.let {
        add(plan_line(consent_field.max_sessions, consent_value.number(it)))
    }
    security.session_timeout_hours?.let {
        add(plan_line(consent_field.session_timeout, consent_value.hours(it)))
    }
    if (security.block_external_forwarding) {
        add(plan_line(consent_field.block_forwarding, consent_value.flag(true)))
    }
}

internal fun is_pending_change(plan: FamilyMemberPlanPolicy): Boolean {
    val applied = plan.applied ?: return false
    if (!plan.needs_answer || plan.payload_hash.isBlank()) return false
    return !same_terms(plan.current, applied)
}

private fun same_terms(current: FamilyPlanPolicy, applied: FamilyPlanPolicy): Boolean {
    val grace_days = if (current.security.require_2fa) {
        applied.security.require_2fa_grace_days
    } else {
        current.security.require_2fa_grace_days
    }
    return current.security == applied.security.copy(require_2fa_grace_days = grace_days) &&
        current.filters.sortedBy { it.id } == applied.filters.sortedBy { it.id }
}

internal fun is_not_enforced(line: consent_line): Boolean =
    line.field == consent_field.mail_apps || line.field == consent_field.block_forwarding

internal fun filter_lines(filter: FamilyPlanFilter): List<consent_line> = listOf(
    consent_field.filter_name to filter.name,
    consent_field.filter_description to filter.description.orEmpty(),
    consent_field.filter_type to filter.filter_type,
    consent_field.filter_checks to filter.field,
    consent_field.filter_operator to filter.operator,
    consent_field.filter_value to filter.value,
    consent_field.filter_action to filter.action,
    consent_field.filter_applies_to to filter.applies_to,
).filter { it.second.isNotBlank() }.map { plan_line(it.first, consent_value.text(it.second)) }
