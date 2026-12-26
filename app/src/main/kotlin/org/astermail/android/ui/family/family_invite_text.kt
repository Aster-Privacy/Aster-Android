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
import androidx.compose.ui.res.stringResource
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.astermail.android.R
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.api.family.FamilyReplacedPlan
import org.astermail.android.family.family_invite_failure
import org.astermail.android.family.family_invite_states
import org.astermail.android.family.family_invite_step
import org.astermail.android.ui.settings.detail.format_storage_short

@StringRes
internal fun replaced_plan_text(plan: FamilyReplacedPlan): Int = when (plan.billing) {
    "card" -> R.string.family_invite_replace_card
    "app_store" -> R.string.family_invite_replace_app_store
    "google_play" -> R.string.family_invite_replace_google
    "prepaid" -> R.string.family_invite_replace_prepaid
    "lifetime" -> R.string.family_invite_replace_lifetime
    else -> R.string.family_invite_replace_other
}

@StringRes
internal fun failure_text(failure: family_invite_failure): Int = when (failure) {
    family_invite_failure.offline -> R.string.family_invite_offline
    family_invite_failure.server -> R.string.family_invite_server
    family_invite_failure.rate_limited -> R.string.family_invite_rate_limited
}

@StringRes
internal fun working_text(step: family_invite_step): Int = when (step) {
    family_invite_step.decline -> R.string.family_invite_declining
    else -> R.string.family_invite_joining
}

@StringRes
internal fun blocked_title(state: String): Int = when (state) {
    family_invite_states.other_account -> R.string.family_invite_other_account_title
    family_invite_states.already_member -> R.string.family_invite_already_member_title
    family_invite_states.gone -> R.string.family_invite_gone_title
    else -> R.string.family_invite_cant_join_title
}

@Composable
internal fun blocked_text(invitation: FamilyInvitation): String = when (invitation.state) {
    family_invite_states.other_account ->
        stringResource(R.string.family_invite_other_account, invitation.account_address)
    family_invite_states.already_member -> stringResource(R.string.family_invite_already_member)
    family_invite_states.not_eligible ->
        stringResource(R.string.family_invite_not_eligible, invitation.account_address)
    family_invite_states.gone -> stringResource(R.string.family_invite_gone)
    family_invite_states.full -> stringResource(R.string.family_invite_full)
    family_invite_states.other_family -> invitation.current_owner_name?.takeIf { it.isNotBlank() }
        ?.let { stringResource(R.string.family_invite_other_family, it) }
        ?: stringResource(R.string.family_invite_own_family)
    else -> stringResource(R.string.family_invite_unavailable)
}

@Composable
internal fun invite_headline(owner_name: String?): String = owner_name?.takeIf { it.isNotBlank() }
    ?.let { stringResource(R.string.family_invite_headline, it) }
    ?: stringResource(R.string.family_invite_headline_unknown)

@Composable
internal fun invite_plan_line(plan_name: String?, storage_bytes: Long?): String? {
    val plan = plan_name?.takeIf { it.isNotBlank() } ?: return null
    return when {
        storage_bytes == null -> plan
        storage_bytes <= 0L -> stringResource(R.string.family_invite_plan_shared, plan)
        else -> stringResource(R.string.family_invite_plan_storage, plan, format_storage_short(storage_bytes))
    }
}

internal fun invite_date(
    value: String?,
    locale: Locale = Locale.getDefault(),
    zone: ZoneId = ZoneId.systemDefault(),
): String? = value?.let { raw ->
    runCatching {
        OffsetDateTime.parse(raw).atZoneSameInstant(zone)
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    }.getOrNull()
}

internal data class confirm_reason(@StringRes val text: Int, val argument: String? = null)

internal fun confirm_reason_texts(invitation: FamilyInvitation): List<confirm_reason> = buildList {
    invitation.replaces_plan?.let { add(confirm_reason(replaced_plan_text(it), it.name)) }
    if (invitation.shares_main_address) {
        add(confirm_reason(R.string.family_invite_shares_address, invitation.account_address))
    }
    if (invitation.open_link) add(confirm_reason(R.string.family_invite_open_link))
    if (invitation.require_two_factor) add(confirm_reason(R.string.family_invite_two_factor))
}

@Composable
internal fun confirm_reasons(invitation: FamilyInvitation): List<String> = buildList {
    confirm_reason_texts(invitation).forEach { reason ->
        val argument = reason.argument
        add(if (argument == null) stringResource(reason.text) else stringResource(reason.text, argument))
    }
    invitation.retention_rule?.let { rule ->
        add(stringResource(R.string.family_rule_join))
        addAll(rule_lines(rule))
        addAll(accept_lines(rule))
    }
    invitation.plan_policy?.takeIf { !it.is_empty }?.let { policy ->
        add(stringResource(R.string.family_plan_policy_join))
        addAll(plan_policy_lines(policy))
    }
}
