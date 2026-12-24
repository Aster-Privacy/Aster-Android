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

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.Plus
import compose.icons.tablericons.X
import org.astermail.android.R
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlert
import org.astermail.android.design.components.AsterAlertSeverity
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterDestructiveButton
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogDestructiveButton
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.forwarding.ForwardingRulesViewModel
import org.astermail.android.forwarding.decode_forwarding_draft
import org.astermail.android.forwarding.encode_forwarding_draft
import org.astermail.android.forwarding.forwarding_address_blocker
import org.astermail.android.forwarding.forwarding_address_blocker_of
import org.astermail.android.forwarding.forwarding_change_of
import org.astermail.android.forwarding.forwarding_draft
import org.astermail.android.forwarding.forwarding_draft_of
import org.astermail.android.forwarding.forwarding_filter_blocker_of
import org.astermail.android.forwarding.forwarding_max_addresses
import org.astermail.android.forwarding.forwarding_name_max_length
import org.astermail.android.forwarding.forwarding_scope_access
import org.astermail.android.forwarding.forwarding_scope_access_of
import org.astermail.android.guard.GuardHeldBanner
import org.astermail.android.ui.common.TopToastState
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.toast_action_duration_ms
import org.astermail.android.ui.settings.mail_rules.is_dirty
import org.astermail.android.ui.settings.mail_rules.rule_conditions_group
import org.astermail.android.ui.settings.mail_rules.rule_dropdown
import org.astermail.android.ui.settings.mail_rules.rule_filter
import org.astermail.android.ui.settings.mail_rules.rule_save_blocker_res

@Composable
fun ForwardingRuleEditorScreen(
    rule_id: String?,
    on_back: () -> Unit,
    on_saved: () -> Unit,
    vm: ForwardingRulesViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors

    LaunchedEffect(Unit) { if (state.rules.isEmpty()) vm.load() }

    val existing = remember(rule_id, state.rules) {
        rule_id?.let { id -> state.rules.firstOrNull { it.id == id } }
    }
    val last_rule = remember(rule_id) { arrayOfNulls<ForwardingRule>(1) }
    if (existing != null) last_rule[0] = existing
    val held_rule = existing ?: last_rule[0]
    val access = remember(held_rule) { forwarding_scope_access_of(held_rule) }

    val base_draft = remember(held_rule) { forwarding_draft_of(held_rule) }
    val current_base by rememberUpdatedState(base_draft)
    var draft_json by rememberSaveable(rule_id) { mutableStateOf<String?>(null) }
    var initial_json by rememberSaveable(rule_id) { mutableStateOf<String?>(null) }
    var scope_sent by rememberSaveable(rule_id) { mutableStateOf(false) }
    val draft = remember(draft_json, base_draft) { decode_forwarding_draft(draft_json) ?: base_draft }
    val initial_draft = remember(rule_id, initial_json, base_draft, scope_sent) {
        if (rule_id == null || scope_sent) null else decode_forwarding_draft(initial_json) ?: base_draft
    }

    fun edit(transform: (forwarding_draft) -> forwarding_draft) {
        val current = decode_forwarding_draft(draft_json) ?: current_base
        if (initial_json == null) initial_json = encode_forwarding_draft(current_base)
        draft_json = encode_forwarding_draft(transform(current))
    }

    var show_scope by rememberSaveable { mutableStateOf(false) }
    var confirm_delete by rememberSaveable { mutableStateOf(false) }
    var show_discard by rememberSaveable { mutableStateOf(false) }
    val dirty = is_dirty(initial_json, draft_json)
    val busy = state.is_saving || state.is_deleting
    val request_back: () -> Unit = {
        when {
            busy -> Unit
            dirty -> show_discard = true
            else -> on_back()
        }
    }
    BackHandler(enabled = dirty || busy) { if (!busy) show_discard = true }
    LaunchedEffect(state.held, state.error) {
        if (state.held != null || state.error != null) confirm_delete = false
    }

    detail_scaffold(
        title = stringResource(if (rule_id == null) R.string.mail_rules_new_rule else R.string.mail_rules_edit_rule),
        on_back = request_back,
    ) {
        if (rule_id != null && held_rule == null) {
            if (state.is_loading) {
                skeleton_hero_card(lines = 2)
                v_gap(AsterSpacing.lg)
                skeleton_section_label()
                skeleton_card_list(rows = 2)
            } else {
                load_failed_card(state.load_error) { vm.load() }
            }
            return@detail_scaffold
        }

        Column(Modifier.fillMaxWidth().testTag("forwarding_rule_editor")) {
            settings_group {
                Box(Modifier.padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md)) {
                    AsterTextField(
                        value = draft.name,
                        onValueChange = { value ->
                            edit { it.copy(name = value.take(forwarding_name_max_length)) }
                        },
                        label = stringResource(R.string.mail_rules_name),
                        placeholder = stringResource(R.string.mail_rules_name_placeholder),
                        enabled = !busy,
                        keyboard_options = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().testTag("rule_name"),
                    )
                }
            }
            v_gap(AsterSpacing.lg)

            when (access) {
                forwarding_scope_access.newer -> scope_notice(R.string.forwarding_conditions_newer)
                forwarding_scope_access.grouped -> scope_notice(R.string.mail_rules_advanced_notice)
                forwarding_scope_access.filter_only -> scope_notice(R.string.forwarding_conditions_unreadable)
                forwarding_scope_access.editable -> {
                    rule_dropdown(
                        value = stringResource(
                            if (draft.forward_all) R.string.all_emails else R.string.forwarding_when_mail_matches,
                        ),
                        expanded = show_scope,
                        on_expand = { show_scope = true },
                        on_dismiss = { show_scope = false },
                        enabled = !busy,
                        test_tag = "forwarding_scope",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        aster_menu_item(
                            label = stringResource(R.string.all_emails),
                            selected = draft.forward_all,
                            on_click = {
                                show_scope = false
                                edit { it.copy(forward_all = true) }
                            },
                        )
                        aster_menu_item(
                            label = stringResource(R.string.forwarding_when_mail_matches),
                            selected = !draft.forward_all,
                            on_click = {
                                show_scope = false
                                edit { it.copy(forward_all = false) }
                            },
                        )
                    }
                    v_gap(AsterSpacing.lg)
                }
            }
            val shows_conditions = access == forwarding_scope_access.filter_only ||
                (access == forwarding_scope_access.editable && !draft.forward_all)
            if (shows_conditions) {
                rule_conditions_group(
                    filter = rule_filter(draft.match_mode, draft.conditions),
                    editable = !busy,
                    on_edit = { transform ->
                        edit { current ->
                            val next = transform(rule_filter(current.match_mode, current.conditions))
                            current.copy(match_mode = next.match_mode, conditions = next.conditions)
                        }
                    },
                )
                v_gap(AsterSpacing.lg)
            }

            forwarding_addresses_group(
                addresses = draft.addresses,
                enabled = !busy,
                on_change = { transform -> edit { it.copy(addresses = transform(it.addresses)) } },
            )
            v_gap(AsterSpacing.lg)
            settings_group {
                settings_toggle_row(
                    title = stringResource(R.string.keep_copy_in_inbox),
                    checked = draft.keep_copy,
                    enabled = !busy,
                    test_tag = "auto_forward_keep_copy",
                    on_change = { value -> edit { it.copy(keep_copy = value) } },
                )
            }
            v_gap(AsterSpacing.xl)

            state.held?.let { GuardHeldBanner(it, Modifier.padding(bottom = AsterSpacing.sm)) }
            state.error?.let {
                AsterAlert(
                    message = it,
                    severity = AsterAlertSeverity.danger,
                    modifier = Modifier.padding(bottom = AsterSpacing.sm).testTag("rule_save_error"),
                )
            }
            val filter_blocker = forwarding_filter_blocker_of(draft, access, initial_draft)
            val address_blocker = forwarding_address_blocker_of(draft)
            val hint = when {
                filter_blocker != null -> rule_save_blocker_res(filter_blocker)
                address_blocker == forwarding_address_blocker.invalid -> R.string.error_invalid_email
                address_blocker == forwarding_address_blocker.missing -> R.string.auto_forward_setup_hint
                else -> null
            }
            hint?.let {
                Text(
                    text = stringResource(it),
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = AsterSpacing.sm)
                        .testTag("rule_save_hint"),
                )
            }
            val saved_text = stringResource(R.string.auto_forward_saved)
            AsterButton(
                label = stringResource(R.string.mail_rules_save),
                is_loading = state.is_saving,
                enabled = hint == null && !busy,
                modifier = Modifier.fillMaxWidth().testTag("save_rule"),
                onClick = {
                    val change = forwarding_change_of(draft, access, initial_draft)
                    if (change.filter != null || change.forward_all != null) scope_sent = true
                    vm.save(rule_id, change) { notice ->
                        app_toast.show(
                            TopToastState(message = notice ?: saved_text, duration_ms = toast_action_duration_ms),
                        )
                        on_saved()
                    }
                },
            )
            if (held_rule != null) {
                v_gap(AsterSpacing.md)
                AsterDestructiveButton(
                    label = stringResource(R.string.rules_delete_rule),
                    onClick = { confirm_delete = true },
                    enabled = !busy,
                    is_loading = state.is_deleting,
                    modifier = Modifier.fillMaxWidth().testTag("delete_rule"),
                )
            }
            v_gap(AsterSpacing.xl)
        }
    }

    if (confirm_delete && held_rule != null) {
        forwarding_delete_dialog(
            is_deleting = state.is_deleting,
            on_dismiss = { confirm_delete = false },
            on_confirm = { vm.delete(held_rule.id) { on_saved() } },
        )
    }
    if (show_discard) {
        AsterDialog(
            on_dismiss = { show_discard = false },
            title = stringResource(R.string.contact_discard_changes_title),
            message = stringResource(R.string.rules_discard_message),
        ) {
            AsterDialogOutlineButton(
                label = stringResource(R.string.contact_keep_editing),
                onClick = { show_discard = false },
                modifier = Modifier.weight(1f),
            )
            AsterDialogDestructiveButton(
                label = stringResource(R.string.discard),
                modifier = Modifier.weight(1f).testTag("confirm_discard"),
                onClick = {
                    show_discard = false
                    on_back()
                },
            )
        }
    }
}

@Composable
private fun scope_notice(message: Int) {
    AsterAlert(
        message = stringResource(message),
        severity = AsterAlertSeverity.info,
        modifier = Modifier.testTag("forwarding_scope_notice"),
    )
    v_gap(AsterSpacing.lg)
}

@Composable
private fun forwarding_addresses_group(
    addresses: List<String>,
    enabled: Boolean,
    on_change: ((List<String>) -> List<String>) -> Unit,
) {
    val colors = AsterMaterial.colors
    settings_group(title = stringResource(R.string.forward_to)) {
        addresses.forEachIndexed { index, address ->
            if (index > 0) settings_row_gap()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsterTextField(
                    value = address,
                    onValueChange = { value ->
                        on_change { current -> current.mapIndexed { i, old -> if (i == index) value else old } }
                    },
                    placeholder = stringResource(R.string.forward_to_placeholder),
                    enabled = enabled,
                    keyboard_options = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.weight(1f).testTag("forward_to_$index"),
                )
                if (addresses.size > 1) {
                    IconButton(
                        onClick = { on_change { current -> current.filterIndexed { i, _ -> i != index } } },
                        enabled = enabled,
                    ) {
                        Icon(
                            imageVector = TablerIcons.X,
                            contentDescription = stringResource(R.string.remove),
                            tint = colors.text_tertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        if (addresses.size < forwarding_max_addresses) {
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.add_another_recipient),
                icon = TablerIcons.Plus,
                on_click = if (enabled) ({ on_change { it + "" } }) else null,
            )
        }
    }
}
