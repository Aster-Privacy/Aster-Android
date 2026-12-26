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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.api.family.FamilyConsentRequest
import org.astermail.android.api.family.FamilyMemberPlanPolicy
import org.astermail.android.api.family.FamilyRetentionRule
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterCompactButton
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogDestructiveButton
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.control_surface_color
import org.astermail.android.family.FamilyAnswersController
import org.astermail.android.family.FamilyAnswersViewModel
import org.astermail.android.family.consent_change
import org.astermail.android.family.family_answers_state
import org.astermail.android.family.family_rule_states
import org.astermail.android.family.is_open
import org.astermail.android.family.is_withdrawn
import org.astermail.android.family.read_consent_change
import org.astermail.android.ui.settings.detail.section_label

internal class family_answer_actions(
    val on_accept_rule: (FamilyRetentionRule) -> Unit,
    val on_decline_rule: (FamilyRetentionRule) -> Unit,
    val on_confirm_decline: () -> Unit,
    val on_cancel_decline: () -> Unit,
    val on_cancel_rule: (FamilyRetentionRule) -> Unit,
    val on_answer: (FamilyConsentRequest, Boolean) -> Unit,
    val on_dismiss: (FamilyConsentRequest) -> Unit,
    val on_retry: () -> Unit,
    val on_answer_plan: (FamilyMemberPlanPolicy, Boolean) -> Unit,
)

@Composable
internal fun family_answers_section(vm: FamilyAnswersViewModel, joined_serial: Int) {
    val state by vm.state.collectAsStateWithLifecycle()
    val active_account_id by vm.active_account_id.collectAsStateWithLifecycle()
    LaunchedEffect(active_account_id, joined_serial) {
        vm.controller.set_account(active_account_id)
        vm.controller.refresh()
    }
    if (active_account_id == null || state.account_id != active_account_id) return

    val actions = remember(vm) {
        family_answer_actions(
            on_accept_rule = vm.controller::accept_rule,
            on_decline_rule = vm.controller::decline_rule,
            on_confirm_decline = vm.controller::confirm_decline_rule,
            on_cancel_decline = vm.controller::cancel_decline_rule,
            on_cancel_rule = vm.controller::cancel_rule,
            on_answer = vm.controller::answer_request,
            on_dismiss = vm.controller::dismiss_request,
            on_retry = vm.controller::refresh,
            on_answer_plan = vm.controller::answer_plan,
        )
    }
    family_answers_content(state, actions)
}

@Composable
internal fun family_answers_content(state: family_answers_state, actions: family_answer_actions) {
    val rule = state.shown_rule
    val requests = state.shown_requests
    val plan = state.shown_plan
    val message = state.message
    val message_line = message?.let { stringResource(notice_text(it.notice)) }
    val has_target = when (message?.target) {
        null -> false
        FamilyAnswersController.rule_target -> rule != null
        FamilyAnswersController.plan_target -> plan != null
        else -> requests.any { it.id == message?.target }
    }
    if (rule == null && plan == null && requests.isEmpty() && message == null && !state.load_failed) return

    section_label(stringResource(R.string.family_answers_section))
    Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.md)) {
        if (rule != null) {
            rule_card(
                state = state,
                rule = rule,
                message = message_line.takeIf { message?.target == FamilyAnswersController.rule_target },
                actions = actions,
            )
        }
        if (plan != null) {
            plan_card(
                plan = plan,
                is_busy = state.busy_target == FamilyAnswersController.plan_target,
                message = message_line.takeIf { message?.target == FamilyAnswersController.plan_target },
                on_answer = { accepted -> actions.on_answer_plan(plan, accepted) },
            )
        }
        requests.forEach { request ->
            request_card(
                request = request,
                is_busy = state.busy_target == request.id,
                message = message_line.takeIf { message?.target == request.id },
                on_answer = { accepted -> actions.on_answer(request, accepted) },
                on_dismiss = { actions.on_dismiss(request) },
            )
        }
        if (message_line != null && !has_target) {
            answer_card(title = null, lines = listOf(message_line))
        }
        if (state.load_failed) {
            answer_card(title = null, lines = listOf(stringResource(R.string.family_answers_load_failed))) {
                AsterCompactButton(
                    label = stringResource(R.string.retry),
                    onClick = actions.on_retry,
                    enabled = !state.is_loading,
                    is_loading = state.is_loading,
                    fill = control_surface_color(AsterMaterial.colors),
                    content_color = AsterMaterial.colors.text_primary,
                )
            }
        }
    }
    Spacer(Modifier.height(AsterSpacing.xl))

    if (state.declining_rule != null) decline_rule_dialog(state, actions)
}

@Composable
private fun rule_card(
    state: family_answers_state,
    rule: FamilyRetentionRule,
    message: String?,
    actions: family_answer_actions,
) {
    val waiting = state.waiting_rule
    if (waiting != null) {
        waiting_rule_card(state, waiting, message, actions)
        return
    }
    val open_rule = state.open_rule
    val lines = listOf(stringResource(rule_status_text(state))) + rule_lines(rule) +
        (if (open_rule != null) accept_lines(open_rule) else emptyList()) + listOfNotNull(message)
    answer_card(
        title = stringResource(R.string.family_rule_title),
        lines = lines,
        buttons = if (open_rule == null) {
            null
        } else {
            {
                invite_buttons(
                    is_busy = state.busy_target == FamilyAnswersController.rule_target,
                    can_accept = true,
                    on_accept = { actions.on_accept_rule(open_rule) },
                    on_decline = { actions.on_decline_rule(open_rule) },
                )
            }
        },
    )
}

@Composable
private fun plan_card(
    plan: FamilyMemberPlanPolicy,
    is_busy: Boolean,
    message: String?,
    on_answer: (Boolean) -> Unit,
) {
    val status = when {
        plan.needs_answer -> R.string.family_plan_policy_ask
        plan.state == family_rule_states.accepted -> R.string.family_plan_policy_accepted
        else -> R.string.family_plan_policy_declined
    }
    answer_card(
        title = stringResource(R.string.family_plan_policy_title),
        lines = listOf(stringResource(status)) + plan_policy_lines(plan.current) + listOfNotNull(message),
        buttons = if (!plan.needs_answer) {
            null
        } else {
            {
                invite_buttons(
                    is_busy = is_busy,
                    can_accept = true,
                    on_accept = { on_answer(true) },
                    on_decline = { on_answer(false) },
                )
            }
        },
    )
}

@Composable
private fun request_card(
    request: FamilyConsentRequest,
    is_busy: Boolean,
    message: String?,
    on_answer: (Boolean) -> Unit,
    on_dismiss: () -> Unit,
) {
    val change = remember(request) { read_consent_change(request) }
    val is_open = request.is_open()
    val effects = if (is_open) effect_lines(request.kind, change) else emptyList()
    val lines = change_text(change) + effects + listOfNotNull(
        request.description?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.family_answers_note, it) },
        request.admin_username?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.family_answers_requested_by, it) },
        invite_date(request.expires_at)?.takeIf { is_open }
            ?.let { stringResource(R.string.family_answers_expires, it) },
        request_status_text(request)?.let { stringResource(it) },
        message,
    )
    answer_card(
        title = stringResource(request_title(request.kind)),
        lines = lines,
        buttons = when {
            is_open -> {
                {
                    invite_buttons(
                        is_busy = is_busy,
                        can_accept = change is consent_change.lines,
                        on_accept = { on_answer(true) },
                        on_decline = { on_answer(false) },
                    )
                }
            }
            request.is_withdrawn() -> {
                {
                    AsterCompactButton(
                        label = stringResource(R.string.dismiss),
                        onClick = on_dismiss,
                        fill = control_surface_color(AsterMaterial.colors),
                        content_color = AsterMaterial.colors.text_primary,
                    )
                }
            }
            else -> null
        },
    )
}

@Composable
private fun answer_card(title: String?, lines: List<String>, buttons: (@Composable () -> Unit)? = null) {
    val colors = AsterMaterial.colors
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AsterSpacing.lg)) {
            if (title != null) {
                Text(
                    text = title,
                    color = colors.text_primary,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            lines.forEachIndexed { index, line ->
                if (title != null || index > 0) Spacer(Modifier.height(AsterSpacing.xs))
                Text(text = line, color = colors.text_secondary, fontSize = 13.sp, lineHeight = 18.sp)
            }
            if (buttons != null) {
                Spacer(Modifier.height(12.dp))
                buttons()
            }
        }
    }
}

@Composable
private fun decline_rule_dialog(state: family_answers_state, actions: family_answer_actions) {
    AsterDialog(
        on_dismiss = actions.on_cancel_decline,
        title = stringResource(R.string.family_rule_decline_title),
        message = decline_rule_texts(state).map { stringResource(it) }.joinToString(" "),
    ) {
        AsterDialogOutlineButton(label = stringResource(R.string.cancel), onClick = actions.on_cancel_decline)
        AsterDialogDestructiveButton(
            label = stringResource(R.string.family_invite_decline),
            onClick = actions.on_confirm_decline,
        )
    }
}

@Composable
private fun waiting_rule_card(
    state: family_answers_state,
    rule: FamilyRetentionRule,
    message: String?,
    actions: family_answer_actions,
) {
    val starts = invite_date(state.policy?.limit_starts_at).orEmpty()
    val is_busy = state.busy_target == FamilyAnswersController.rule_target
    answer_card(
        title = stringResource(R.string.family_rule_wait_title, starts),
        lines = listOf(stringResource(R.string.family_rule_wait_body, starts)) + rule_lines(rule) +
            listOf(stringResource(R.string.family_rule_wait_note)) + listOfNotNull(message),
        buttons = {
            AsterCompactButton(
                label = stringResource(R.string.family_rule_wait_cancel),
                onClick = { actions.on_cancel_rule(rule) },
                enabled = !is_busy,
                is_loading = is_busy,
                fill = control_surface_color(AsterMaterial.colors),
                content_color = AsterMaterial.colors.text_primary,
            )
        },
    )
}
