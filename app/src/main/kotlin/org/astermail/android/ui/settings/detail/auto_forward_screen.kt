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

package org.astermail.android.ui.settings.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.DotsVertical
import compose.icons.tablericons.Pencil
import compose.icons.tablericons.Plus
import compose.icons.tablericons.Trash
import org.astermail.android.R
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogDestructiveButton
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.design.components.UpgradeGate
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.forwarding.ForwardingRulesViewModel
import org.astermail.android.forwarding.ForwardingScope
import org.astermail.android.forwarding.forwarding_scope_of
import org.astermail.android.guard.GuardHeldBanner
import org.astermail.android.ui.common.TopToastState
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.toast_action_duration_ms
import org.astermail.android.ui.settings.join_launched
import org.astermail.android.ui.settings.mail_rules.action_icon
import org.astermail.android.ui.settings.mail_rules.action_id
import org.astermail.android.ui.settings.mail_rules.is_advanced_condition
import org.astermail.android.ui.settings.mail_rules.rule_arrow_summary
import org.astermail.android.ui.settings.mail_rules.rule_condition_summaries
import org.astermail.android.ui.settings.mail_rules.rule_icon_size

@Composable
fun AutoForwardScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    on_edit: (id: String) -> Unit = {},
    on_new: () -> Unit = {},
    vm: ForwardingRulesViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val plan_vm: PlanLimitsViewModel = hiltViewModel()
    val plan_state by plan_vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    val locked = plan_vm.is_feature_locked("has_auto_forwarding") && !plan_state.is_loading
    var delete_id by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.load() }

    LaunchedEffect(state.error) {
        val message = state.error ?: return@LaunchedEffect
        app_toast.show(TopToastState(message = message, duration_ms = toast_action_duration_ms))
        vm.clear_error()
    }

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        app_toast.show(TopToastState(message = notice, duration_ms = toast_action_duration_ms))
        vm.clear_notice()
    }

    detail_scaffold(
        title = stringResource(R.string.auto_forward_title),
        on_back = on_back,
        on_refresh = { vm.join_launched { vm.load(quiet = true) } },
        refresh_enabled = !state.is_loading,
    ) {
        if (locked) {
            UpgradeGate(
                title = stringResource(R.string.auto_forward_title),
                description = stringResource(R.string.auto_forward_description),
                plan_name = "Star",
                on_upgrade = { on_open("billing") },
                requires_label = stringResource(R.string.requires_plan, "Star"),
                button_label = stringResource(R.string.upgrade),
            )
            if (state.rules.isEmpty()) return@detail_scaffold
            v_gap(AsterSpacing.lg)
        }
        state.held?.let {
            GuardHeldBanner(it)
            v_gap(AsterSpacing.md)
        }
        if (state.rules.isEmpty()) {
            if (state.is_loading) {
                skeleton_card_list(rows = 3)
                return@detail_scaffold
            }
            if (state.load_error != null) {
                load_failed_card(state.load_error) { vm.load() }
                return@detail_scaffold
            }
            Text(
                text = stringResource(R.string.auto_forward_setup_hint),
                color = colors.text_tertiary,
                fontSize = 13.sp,
            )
            v_gap(AsterSpacing.lg)
        } else {
            settings_group(modifier = Modifier.testTag("forwarding_rules")) {
                state.rules.forEachIndexed { index, rule ->
                    key(rule.id) {
                        if (index > 0) settings_row_gap()
                        forwarding_rule_row(
                            rule = rule,
                            resending_address = state.resending_address,
                            on_open = { on_edit(rule.id) },
                            on_toggle = { enabled -> vm.set_enabled(rule.id, enabled) },
                            on_delete = { delete_id = rule.id },
                            on_resend = { address -> vm.resend_confirmation(rule.id, address) },
                        )
                    }
                }
            }
            v_gap(AsterSpacing.lg)
        }
        if (!locked) {
            settings_group {
                detail_row(
                    title = stringResource(R.string.mail_rules_new_rule),
                    icon = TablerIcons.Plus,
                    icon_tint = colors.accent_blue,
                    on_click = on_new,
                )
            }
        }
        v_gap(AsterSpacing.xxl)
    }

    delete_id?.let { id ->
        forwarding_delete_dialog(
            is_deleting = state.is_deleting,
            on_dismiss = { delete_id = null },
            on_confirm = { vm.delete(id) { delete_id = null } },
        )
    }
    LaunchedEffect(state.held, state.error) {
        if (state.held != null || state.error != null) delete_id = null
    }
}

@Composable
internal fun forwarding_delete_dialog(is_deleting: Boolean, on_dismiss: () -> Unit, on_confirm: () -> Unit) {
    AsterDialog(
        on_dismiss = { if (!is_deleting) on_dismiss() },
        title = stringResource(R.string.rules_delete_title),
        message = stringResource(R.string.rules_delete_message),
        is_busy = is_deleting,
    ) {
        AsterDialogOutlineButton(
            label = stringResource(R.string.cancel),
            onClick = on_dismiss,
            enabled = !is_deleting,
            modifier = Modifier.weight(1f),
        )
        AsterDialogDestructiveButton(
            label = stringResource(R.string.delete),
            is_loading = is_deleting,
            modifier = Modifier.weight(1f).testTag("confirm_delete_rule"),
            onClick = on_confirm,
        )
    }
}

@Composable
private fun forwarding_rule_summary(rule: ForwardingRule): String {
    val scope = remember(rule) { forwarding_scope_of(rule) }
    val conditions = when (scope) {
        ForwardingScope.All -> listOf(stringResource(R.string.all_emails))
        ForwardingScope.Unreadable -> listOf(stringResource(R.string.forwarding_conditions_unreadable))
        ForwardingScope.Newer -> listOf(stringResource(R.string.forwarding_conditions_newer))
        is ForwardingScope.Filter ->
            if (scope.conditions.any(::is_advanced_condition)) {
                listOf(stringResource(R.string.mail_rules_field_advanced))
            } else {
                rule_condition_summaries(scope.conditions)
            }
    }
    if (scope == ForwardingScope.Unreadable || scope == ForwardingScope.Newer) return conditions.first()
    val any = (scope as? ForwardingScope.Filter)?.match_mode == MatchMode.ANY
    return rule_arrow_summary(
        conditions = conditions,
        actions = rule.forward_to,
        joiner = stringResource(if (any) R.string.mail_rules_or else R.string.mail_rules_and),
        rtl = LocalLayoutDirection.current == LayoutDirection.Rtl,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun forwarding_rule_row(
    rule: ForwardingRule,
    resending_address: String?,
    on_open: () -> Unit,
    on_toggle: (Boolean) -> Unit,
    on_delete: () -> Unit,
    on_resend: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    var show_menu by remember { mutableStateOf(false) }
    val scope = remember(rule) { forwarding_scope_of(rule) }
    val needs_attention = scope == ForwardingScope.Unreadable || scope == ForwardingScope.Newer
    Column(Modifier.fillMaxWidth().testTag("forwarding_rule_${rule.id}")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = on_open)
                .heightIn(min = 56.dp)
                .padding(
                    start = AsterSpacing.lg,
                    end = AsterSpacing.xs,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = action_icon(action_id.forward),
                contentDescription = null,
                tint = colors.text_secondary,
                modifier = Modifier
                    .size(rule_icon_size)
                    .alpha(if (rule.is_enabled) 1f else 0.6f)
                    .testTag("forwarding_rule_icon"),
            )
            Spacer(Modifier.width(AsterSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
                ) {
                    Text(
                        text = rule.name,
                        color = if (rule.is_enabled) colors.text_primary else colors.text_secondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    if (rule.pending_destinations.isNotEmpty()) {
                        tone_badge(
                            text = stringResource(R.string.forwarding_pending_verification),
                            tone = colors.warning,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .testTag("forwarding_pending_badge"),
                        )
                    }
                    if (rule.is_failing) {
                        tone_badge(
                            text = stringResource(R.string.forwarding_failed_badge),
                            tone = colors.danger,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .testTag("forwarding_failed_badge"),
                        )
                    }
                }
                Text(
                    text = forwarding_rule_summary(rule),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    maxLines = if (needs_attention) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(AsterSpacing.sm))
            AsterSwitch(
                checked = rule.is_enabled,
                onCheckedChange = on_toggle,
                modifier = Modifier
                    .testTag("forwarding_switch_${rule.id}")
                    .semantics { contentDescription = rule.name },
            )
            Box {
                IconButton(onClick = { show_menu = true }) {
                    Icon(
                        imageVector = TablerIcons.DotsVertical,
                        contentDescription = stringResource(R.string.more_options),
                        tint = colors.text_tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                aster_menu(expanded = show_menu, on_dismiss = { show_menu = false }) {
                    aster_menu_item(
                        label = stringResource(R.string.mail_rules_edit_rule),
                        icon = TablerIcons.Pencil,
                        on_click = {
                            show_menu = false
                            on_open()
                        },
                    )
                    aster_menu_item(
                        label = stringResource(R.string.mail_rules_delete),
                        icon = TablerIcons.Trash,
                        destructive = true,
                        on_click = {
                            show_menu = false
                            on_delete()
                        },
                    )
                }
            }
        }
        forwarding_rule_status(rule, resending_address, on_resend)
    }
}

@Composable
private fun forwarding_rule_status(
    rule: ForwardingRule,
    resending_address: String?,
    on_resend: (String) -> Unit,
) {
    val pending = rule.pending_destinations
    if (!rule.is_failing && pending.isEmpty()) return
    val colors = AsterMaterial.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(
                start = AsterSpacing.lg + rule_icon_size + AsterSpacing.md,
                end = AsterSpacing.lg,
                bottom = AsterSpacing.md,
            ),
    ) {
        if (rule.is_failing) {
            status_text(
                color = colors.danger,
                text = if (rule.encryption_blocked) {
                    stringResource(R.string.forwarding_failed_encryption, rule.failing_address)
                } else {
                    stringResource(
                        R.string.forwarding_failed_generic,
                        rule.failing_address,
                        rule.last_error.orEmpty(),
                    )
                },
            )
            if (rule.failed_count > 0) {
                status_text(stringResource(R.string.forwarding_failed_count, rule.failed_count.toInt()))
            }
        }
        if (pending.isNotEmpty()) {
            if (rule.is_failing) v_gap(AsterSpacing.md)
            pending.forEach { destination ->
                status_text(stringResource(R.string.forwarding_awaiting_verification, destination.address))
                v_gap(AsterSpacing.sm)
                AsterButton(
                    label = stringResource(R.string.resend_verification_email),
                    onClick = { on_resend(destination.address) },
                    enabled = resending_address == null,
                    is_loading = resending_address == destination.address,
                )
            }
        }
    }
}

@Composable
private fun status_text(text: String, color: Color = AsterMaterial.colors.text_tertiary) {
    v_gap(AsterSpacing.xs)
    Text(text = text, color = color, fontSize = 13.sp)
}
