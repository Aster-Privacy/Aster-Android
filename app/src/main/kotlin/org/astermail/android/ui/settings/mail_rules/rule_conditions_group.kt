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

package org.astermail.android.ui.settings.mail_rules

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.Plus
import org.astermail.android.R
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlert
import org.astermail.android.design.components.AsterAlertSeverity
import org.astermail.android.design.components.AsterCompactGhostButton
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.astermail.android.ui.settings.detail.v_gap
import org.astermail.android.ui.settings.mail_rules.pickers.address_value_picker
import org.astermail.android.ui.settings.mail_rules.pickers.alias_option

data class rule_filter(
    val match_mode: MatchMode = MatchMode.ALL,
    val conditions: List<Condition> = emptyList(),
)

internal fun replace_filter_condition(filter: rule_filter, index: Int, updated: Condition): rule_filter =
    if (index !in filter.conditions.indices) {
        filter
    } else {
        filter.copy(conditions = filter.conditions.toMutableList().also { it[index] = updated })
    }

@Composable
internal fun rule_conditions_group(
    filter: rule_filter,
    editable: Boolean,
    on_edit: ((rule_filter) -> rule_filter) -> Unit,
) {
    val settings_vm: SettingsViewModel = shared_settings_view_model()
    val settings_state by settings_vm.state.collectAsStateWithLifecycle()
    var open_menu by rememberSaveable { mutableStateOf<String?>(null) }
    var alias_picker_index by rememberSaveable { mutableStateOf<Int?>(null) }
    var duplicate_warning by remember { mutableStateOf<Int?>(null) }
    var skipped_duplicates by remember { mutableIntStateOf(0) }
    var switched_to_any by remember { mutableStateOf(false) }
    val alias_options = remember(settings_state.aliases) {
        settings_state.aliases
            .asSequence()
            .filter { !it.decryption_failed }
            .map { it.address to it.encrypted_display_name?.takeIf { name -> name.isNotBlank() } }
            .filter { (address, _) -> address.contains('@') && !address.startsWith('@') }
            .distinctBy { (address, _) -> address.lowercase() }
            .sortedBy { (address, _) -> address.lowercase() }
            .map { (address, display_name) -> alias_option(address = address, display_name = display_name) }
            .toList()
    }

    Column(Modifier.fillMaxWidth()) {
        val duplicate_indices = remember(filter.conditions) { duplicate_condition_indices(filter.conditions) }
        settings_group(
            title = stringResource(R.string.rules_when_title),
            modifier = Modifier.testTag("rule_when_group"),
        ) {
            Box(Modifier.padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md)) {
                rule_dropdown(
                    value = stringResource(
                        if (filter.match_mode == MatchMode.ALL) R.string.rules_match_all_sentence else R.string.rules_match_any_sentence,
                    ),
                    expanded = open_menu == "match",
                    on_expand = { open_menu = "match" },
                    on_dismiss = { open_menu = null },
                    enabled = editable,
                    test_tag = "rule_match_mode",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    aster_menu_item(
                        label = stringResource(R.string.rules_match_all_sentence),
                        selected = filter.match_mode == MatchMode.ALL,
                        on_click = {
                            open_menu = null
                            on_edit { it.copy(match_mode = MatchMode.ALL) }
                        },
                    )
                    aster_menu_item(
                        label = stringResource(R.string.rules_match_any_sentence),
                        selected = filter.match_mode == MatchMode.ANY,
                        on_click = {
                            open_menu = null
                            switched_to_any = false
                            on_edit { it.copy(match_mode = MatchMode.ANY) }
                        },
                    )
                }
            }
            filter.conditions.forEachIndexed { index, condition ->
                settings_row_gap()
                condition_block(
                    index = index,
                    condition = condition,
                    editable = editable,
                    is_duplicate = index in duplicate_indices,
                    open_menu = open_menu,
                    on_open_menu = { open_menu = it },
                    on_change = { updated ->
                        duplicate_warning = null
                        skipped_duplicates = 0
                        on_edit { replace_filter_condition(it, index, updated) }
                    },
                    on_remove = {
                        duplicate_warning = null
                        skipped_duplicates = 0
                        on_edit { it.copy(conditions = it.conditions.filterIndexed { i, _ -> i != index }) }
                    },
                    on_pick_aliases = { alias_picker_index = index },
                )
            }
            if (editable) {
                settings_row_gap()
                Box(Modifier.fillMaxWidth().testTag("add_condition")) {
                    detail_row(
                        title = stringResource(R.string.mail_rules_add_condition),
                        icon = TablerIcons.Plus,
                        on_click = { open_menu = "add_condition" },
                    )
                    aster_menu(
                        expanded = open_menu == "add_condition",
                        on_dismiss = { open_menu = null },
                    ) {
                        field_menu_items(selected = null) { picked ->
                            open_menu = null
                            on_edit { it.copy(conditions = it.conditions + default_condition_for(picked)) }
                        }
                    }
                }
            }
        }

        if (editable) {
            duplicate_warning?.let {
                v_gap(AsterSpacing.md)
                AsterAlert(
                    message = stringResource(it),
                    severity = AsterAlertSeverity.danger,
                    modifier = Modifier.testTag("rule_duplicate_warning"),
                )
            }
            if (skipped_duplicates > 0) {
                v_gap(AsterSpacing.md)
                AsterAlert(
                    message = pluralStringResource(
                        R.plurals.mail_rules_aliases_skipped,
                        skipped_duplicates,
                        skipped_duplicates,
                    ),
                    severity = AsterAlertSeverity.info,
                )
            }
            if (switched_to_any && filter.match_mode == MatchMode.ANY) {
                v_gap(AsterSpacing.md)
                AsterAlert(
                    message = stringResource(R.string.mail_rules_switched_to_any),
                    severity = AsterAlertSeverity.info,
                )
            }
            if (conditions_conflict_under_all(filter.conditions, filter.match_mode)) {
                v_gap(AsterSpacing.md)
                Column(Modifier.fillMaxWidth().testTag("rule_conflict_warning")) {
                    AsterAlert(
                        message = stringResource(R.string.mail_rules_conflict_warning),
                        severity = AsterAlertSeverity.warning,
                    )
                    AsterCompactGhostButton(
                        label = stringResource(R.string.mail_rules_conflict_switch),
                        onClick = { on_edit { it.copy(match_mode = MatchMode.ANY) } },
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }
        }
    }

    val picker_index = alias_picker_index
    if (picker_index != null) {
        val index = picker_index
        val target = filter.conditions.getOrNull(index)
        if (target == null || !condition_is_address_field(target)) {
            LaunchedEffect(index) { alias_picker_index = null }
        } else {
            LaunchedEffect(index) { settings_vm.load_aliases() }
            address_value_picker(
                on_dismiss = { alias_picker_index = null },
                title = stringResource(R.string.rules_choose_alias),
                initial = condition_text_value(target),
                case_sensitive = case_sensitive_of(target),
                is_regex = uses_regex_op(target),
                show_aliases = condition_offers_alias_picker(target),
                aliases = alias_options,
                aliases_loading = settings_state.aliases_loading && settings_state.aliases.isEmpty(),
                on_confirm = { values, case ->
                    val result = insert_condition_values(
                        conditions = filter.conditions,
                        index = index,
                        template = target,
                        values = values,
                        case = case,
                        match_mode = filter.match_mode,
                    )
                    switched_to_any = result.match_mode != filter.match_mode
                    if (normalize_address_values(values).size <= 1) {
                        skipped_duplicates = 0
                        duplicate_warning = if (result.skipped_duplicates > 0) R.string.mail_rules_duplicate_alias else null
                    } else {
                        duplicate_warning = null
                        skipped_duplicates = result.skipped_duplicates
                    }
                    on_edit { it.copy(conditions = result.conditions, match_mode = result.match_mode) }
                },
            )
        }
    }
}
