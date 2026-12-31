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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.ui.draw.alpha
import org.astermail.android.design.island_surface_color
import org.astermail.android.ui.common.vertical_scroll_with_fade
import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedContent
import org.astermail.android.design.AsterEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.RuleRun
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.shimmer
import org.astermail.android.design.components.skeleton_reveal
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogDestructiveButton
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.design.components.AsterTopBar
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_menu
import org.astermail.android.folders.flatten_folder_tree
import org.astermail.android.mail_rules.LocalApplyPass
import org.astermail.android.mail_rules.LocalApplyStatus
import org.astermail.android.mail_rules.MailRulesViewModel
import org.astermail.android.mail_rules.sieve.RuleListItem
import org.astermail.android.mail_rules.sieve.RuleScriptOutcome
import org.astermail.android.mail_rules.sieve.RuleScriptStatus
import org.astermail.android.mail_rules.sieve.RuleScriptText
import org.astermail.android.mail_rules.sieve.RuleScriptUiState
import org.astermail.android.mail_rules.sieve.RuleScriptViewModel
import org.astermail.android.mail_rules.sieve.compile_script
import org.astermail.android.mail_rules.sieve.group_rules
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.page_surface
import org.astermail.android.ui.settings.join_launched

@Composable
fun MailRulesListScreen(
    on_back: () -> Unit,
    on_edit: (String) -> Unit,
    on_new: () -> Unit,
    on_script: () -> Unit,
    vm: MailRulesViewModel = hiltViewModel(),
    script_vm: RuleScriptViewModel = hiltViewModel(),
) {
    val colors = AsterMaterial.colors
    val state by vm.state.collectAsStateWithLifecycle()
    val settings_vm: SettingsViewModel = shared_settings_view_model()
    val settings_state by settings_vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        vm.load()
        script_vm.load()
        settings_vm.load_labels(force = !settings_state.all_labels_fetched)
        settings_vm.load_tags(force = false)
    }
    val rules_context = androidx.compose.ui.platform.LocalContext.current
    val script_state by script_vm.state.collectAsStateWithLifecycle()
    val script_strings = remember_script_strings()
    val build_directory = remember_directory_builder(settings_state)
    val scope = rememberCoroutineScope()

    fun finish_toggle(outcome: RuleScriptOutcome) {
        when (outcome) {
            RuleScriptOutcome.SAVED, RuleScriptOutcome.HELD -> vm.load(force_refresh = true, quiet = true)
            else -> {
                val message = if (outcome == RuleScriptOutcome.CHANGED) {
                    R.string.rule_script_changed_elsewhere
                } else {
                    script_outcome_message(outcome)
                }
                app_toast.show(rules_context.getString(message))
                if (outcome == RuleScriptOutcome.CHANGED) vm.load(force_refresh = true, quiet = true)
            }
        }
    }

    fun toggle_script(turn_on: Boolean, script_rules: List<MailRule>) {
        if (!turn_on) {
            script_vm.turn_off(script_rules, ::finish_toggle)
            return
        }
        val text = script_state.script?.text
        if (text == null || !settings_state.all_labels_fetched || !settings_state.tags_loaded) {
            on_script()
            return
        }
        scope.launch {
            val compiled = withContext(Dispatchers.Default) {
                compile_script(text.source, build_directory(settings_state.labels), script_strings)
            }
            val result = compiled.result
            if (result.problems.isNotEmpty() || result.folders_to_create.isNotEmpty() || result.rules.isEmpty()) {
                on_script()
            } else {
                script_vm.save(RuleScriptText(text.source, compiled.folders), true, result.rules, ::finish_toggle)
            }
        }
    }

    val system_folder_names = org.astermail.android.mail_rules.RuleSystemFolder.entries.associateWith {
        stringResource(rule_system_folder_name_res(it))
    }
    val folder_names = remember(settings_state.labels, system_folder_names) {
        org.astermail.android.mail_rules.rule_system_folders(settings_state.labels)
            .associate { it.folder.label_token to system_folder_names.getValue(it.system_type) } +
            flatten_folder_tree(settings_state.labels)
                .filter { !it.label.encrypted_name.isNullOrBlank() }
                .associate { it.label.label_token to it.label.encrypted_name.orEmpty() }
    }

    LaunchedEffect(state.error, state.rules.isEmpty()) {
        val message_res = state.error ?: return@LaunchedEffect
        if (state.rules.isEmpty()) return@LaunchedEffect
        org.astermail.android.ui.common.app_toast.show(rules_context.getString(message_res).toString())
        vm.clear_error()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .systemBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AsterTopBar(title = stringResource(R.string.mail_rules_title), on_back = on_back)
            (script_state.held ?: state.held)?.let {
                org.astermail.android.guard.GuardHeldBanner(
                    it,
                    Modifier.padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
                )
            }
            val copy_suffix = stringResource(R.string.rules_copy_suffix)
            val rules_key = when {
                state.is_loading -> rules_content_loading_key
                state.rules.isEmpty() && state.error != null -> 3
                state.rules.isEmpty() -> 1
                else -> 2
            }
            val rules_reduce_motion = org.astermail.android.design.aster_reduce_motion()
            org.astermail.android.ui.settings.settings_pull_refresh_box(
                on_refresh = {
                    vm.join_launched {
                        vm.load(force_refresh = true, quiet = true)
                        script_vm.load()
                        settings_vm.load_labels(force = true)
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !state.is_loading,
            ) {
                AnimatedContent(
                    targetState = rules_key,
                    transitionSpec = {
                        if (rules_content_animates(initialState, rules_reduce_motion)) {
                            fadeIn(animationSpec = tween(200, easing = AsterEasing.emphasized_decelerate)) togetherWith
                                fadeOut(animationSpec = tween(150, easing = AsterEasing.emphasized_accelerate))
                        } else {
                            androidx.compose.animation.EnterTransition.None togetherWith
                                androidx.compose.animation.ExitTransition.None
                        }
                    },
                    label = "rules_content",
                ) { key ->
                    when (key) {
                        0 -> mail_rules_skeleton()
                        1 -> empty_state(
                            on_new = on_new,
                            on_script = on_script.takeIf { script_state.status == RuleScriptStatus.READY },
                        )
                        3 -> error_state(
                            message = stringResource(state.error ?: R.string.rules_error_load),
                            on_retry = { vm.load(force_refresh = true) },
                        )
                        else -> Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .vertical_scroll_with_fade()
                                .padding(horizontal = AsterSpacing.lg)
                                .padding(top = AsterSpacing.lg),
                        ) {
                            settings_group {
                                group_rules(sort_rules_for_display(state.rules)).forEachIndexed { index, item ->
                                    androidx.compose.runtime.key(item.id) {
                                    if (index > 0) settings_row_gap()
                                    if (item is RuleListItem.Script) {
                                        script_row(
                                            state = script_state,
                                            rules = item.rules,
                                            on_open = on_script,
                                            on_retry = { script_vm.load() },
                                            on_toggle = { toggle_script(it, item.rules) },
                                        )
                                    } else if (item is RuleListItem.Single) {
                                        val rule = item.rule
                                        rule_row(
                                            rule = rule,
                                            run = state.runs[rule.id],
                                            local_pass = state.local_passes[rule.id],
                                            applied_count = maxOf(rule.applied_count, state.applied_counts[rule.id] ?: 0L),
                                            folder_names = folder_names,
                                            on_open = { on_edit(rule.id) },
                                            on_toggle = { enabled -> vm.set_enabled(rule.id, enabled) },
                                            on_duplicate = { vm.duplicate_rule(rule.id, copy_suffix) },
                                            on_delete = { vm.delete_rule(rule.id) },
                                            on_run = { vm.run_on_existing(rule.id) },
                                        )
                                    }
                                    }
                                }
                            }
                            caption(stringResource(R.string.mail_rules_subtitle))
                            settings_group {
                                detail_row(
                                    title = stringResource(R.string.mail_rules_new_rule),
                                    icon = TablerIcons.Plus,
                                    icon_tint = colors.accent_blue,
                                    on_click = on_new,
                                )
                                if (state.rules.none { it.from_script }) {
                                    script_entry_row(
                                        state = script_state,
                                        on_open = on_script,
                                        on_retry = { script_vm.load() },
                                    )
                                }
                            }
                            Spacer(Modifier.height(AsterSpacing.xxl))
                        }
                    }
                }
            }
        }
    }
}

internal const val rules_content_loading_key = 0

internal fun rules_content_animates(from_key: Int, reduce_motion: Boolean): Boolean =
    !reduce_motion && from_key != rules_content_loading_key

@Composable
private fun caption(text: String) {
    Text(
        text = text,
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
        modifier = Modifier.padding(
            start = AsterSpacing.xs,
            end = AsterSpacing.xs,
            top = AsterSpacing.sm,
        ),
    )
}

@Composable
private fun mail_rules_skeleton() {
    val shimmer_state = org.astermail.android.design.components.shimmer_state()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .skeleton_reveal()
            .padding(horizontal = AsterSpacing.lg)
            .padding(top = AsterSpacing.lg),
    ) {
        settings_group {
            repeat(6) { index ->
                if (index > 0) settings_row_gap()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(rule_icon_size)
                            .shimmer(shimmer_state, CircleShape),
                    )
                    Spacer(Modifier.width(AsterSpacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .width(140.dp)
                                .height(14.dp)
                                .shimmer(shimmer_state, RoundedCornerShape(4.dp)),
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .width(80.dp)
                                .height(11.dp)
                                .shimmer(shimmer_state, RoundedCornerShape(4.dp)),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .shimmer(shimmer_state, RoundedCornerShape(6.dp)),
                    )
                }
            }
        }
    }
}

@Composable
private fun script_entry_row(state: RuleScriptUiState, on_open: () -> Unit, on_retry: () -> Unit) {
    val failed = state.status == RuleScriptStatus.FAILED
    if (!failed && state.status != RuleScriptStatus.READY) return
    settings_row_gap()
    detail_row(
        title = stringResource(R.string.rule_script_title),
        subtitle = stringResource(if (failed) R.string.rule_script_load_failed else R.string.rule_script_subtitle),
        on_click = if (failed) on_retry else on_open,
    )
}

@Composable
private fun script_row(
    state: RuleScriptUiState,
    rules: List<MailRule>,
    on_open: () -> Unit,
    on_retry: () -> Unit,
    on_toggle: (Boolean) -> Unit,
) {
    val colors = AsterMaterial.colors
    val failed = state.status == RuleScriptStatus.FAILED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = if (failed) on_retry else on_open)
            .heightIn(min = 56.dp)
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm)
            .testTag("rule_script_row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.rule_script_title),
                color = colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(
                    if (failed) R.string.rule_script_load_failed else R.string.rule_script_card_description,
                ),
                color = colors.text_tertiary,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.width(AsterSpacing.sm))
        AsterSwitch(
            checked = state.script?.stored?.enabled ?: rules.any { it.enabled },
            onCheckedChange = on_toggle,
            enabled = state.status == RuleScriptStatus.READY && state.script != null && !state.is_saving,
        )
    }
}

@Composable
private fun empty_state(on_new: () -> Unit, on_script: (() -> Unit)?) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AsterSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Bolt,
            contentDescription = null,
            tint = colors.text_tertiary,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(AsterSpacing.md))
        Text(
            text = stringResource(R.string.mail_rules_empty_title),
            color = colors.text_primary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(AsterSpacing.xs))
        Text(
            text = stringResource(R.string.mail_rules_empty_subtitle),
            color = colors.text_tertiary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(AsterSpacing.lg))
        AsterButton(
            label = stringResource(R.string.mail_rules_create),
            onClick = on_new,
            modifier = Modifier.fillMaxWidth().testTag("add_rule"),
        )
        if (on_script != null) {
            Spacer(Modifier.height(AsterSpacing.sm))
            AsterGhostButton(
                label = stringResource(R.string.rule_script_title),
                onClick = on_script,
                modifier = Modifier.fillMaxWidth().testTag("rule_script_entry"),
            )
        }
    }
}

@Composable
private fun error_state(message: String, on_retry: () -> Unit) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AsterSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = message,
            color = colors.text_secondary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(AsterSpacing.md))
        AsterButton(
            label = stringResource(R.string.retry),
            onClick = on_retry,
            modifier = Modifier.testTag("rules_retry"),
        )
    }
}

@Composable
internal fun rule_condition_summaries(conditions: List<Condition>): List<String> =
    conditions.map { condition ->
        listOfNotNull(
            field_display(field_of(condition)),
            operator_display(condition)?.takeIf { it.isNotBlank() },
            value_display(condition)?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
    }

@Composable
private fun rule_action_summaries(rule: MailRule, folder_names: Map<String, String>): List<String> =
    rule.actions.map { action ->
        val folder_label = (action as? Action.MoveTo)?.folder_token?.let { folder_names[it] }
        listOfNotNull(
            action_label(action_of(action)),
            action_target_display(action, folder_label)?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
    }

@Composable
private fun rule_summary_text(rule: MailRule, folder_names: Map<String, String>): String {
    val advanced_label = stringResource(R.string.mail_rules_field_advanced)
    val is_advanced = rule_is_advanced(rule)
    val conditions = if (is_advanced) listOf(advanced_label) else rule_condition_summaries(rule.conditions)
    val actions = if (is_advanced) emptyList() else rule_action_summaries(rule, folder_names)
    val joiner = stringResource(
        if (rule.match_mode == MatchMode.ANY) R.string.mail_rules_or else R.string.mail_rules_and,
    )
    return rule_arrow_summary(
        conditions = conditions,
        actions = actions,
        joiner = joiner,
        rtl = LocalLayoutDirection.current == LayoutDirection.Rtl,
    )
}

@Composable
private fun rule_count(value: Long): String =
    format_rule_count(value, LocalConfiguration.current.locales[0])

@Composable
private fun run_status_text(run: RuleRun): String = when {
    run.status == "pending" -> stringResource(R.string.rules_run_queued)
    run.status == "running" ->
        stringResource(R.string.rules_run_progress, rule_count(run.scanned), rule_count(run.applied))
    run.status == "failed" -> stringResource(R.string.rules_run_failed)
    run.skipped_encrypted > 0 ->
        stringResource(R.string.rules_run_done_skipped, rule_count(run.applied), rule_count(run.skipped_encrypted))
    else -> stringResource(R.string.rules_run_done, rule_count(run.applied))
}

@Composable
private fun local_pass_text(pass: LocalApplyPass): String {
    val main = when (pass.status) {
        LocalApplyStatus.RUNNING -> stringResource(
            R.string.rules_local_running,
            rule_count(pass.checked),
            rule_count(maxOf(pass.total ?: pass.checked, pass.checked)),
            rule_count(pass.applied),
        )
        LocalApplyStatus.COMPLETED ->
            stringResource(R.string.rules_local_done, rule_count(pass.checked), rule_count(pass.applied))
        LocalApplyStatus.CANCELED ->
            stringResource(R.string.rules_local_stopped, rule_count(pass.checked), rule_count(pass.applied))
        LocalApplyStatus.FAILED -> stringResource(R.string.rules_local_failed)
        LocalApplyStatus.UNSUPPORTED -> stringResource(R.string.rules_local_unsupported)
    }
    if (pass.unreadable <= 0 || pass.status == LocalApplyStatus.UNSUPPORTED) return main
    return main + " " + stringResource(R.string.rules_local_unreadable, rule_count(pass.unreadable))
}

@Composable
private fun rule_row(
    rule: MailRule,
    run: RuleRun?,
    local_pass: LocalApplyPass?,
    applied_count: Long,
    folder_names: Map<String, String>,
    on_open: () -> Unit,
    on_toggle: (Boolean) -> Unit,
    on_duplicate: () -> Unit,
    on_delete: () -> Unit,
    on_run: () -> Unit,
) {
    val colors = AsterMaterial.colors
    var menu_open by remember { mutableStateOf(false) }
    var confirm_delete by remember { mutableStateOf(false) }
    var confirm_run by remember { mutableStateOf(false) }
    if (confirm_delete) {
        AsterDialog(
            on_dismiss = { confirm_delete = false },
            title = stringResource(R.string.rules_delete_title),
            message = stringResource(R.string.rules_delete_message),
            footer = {
                AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { confirm_delete = false },
                )
                AsterDialogDestructiveButton(
                    label = stringResource(R.string.delete),
                    onClick = { confirm_delete = false; on_delete() },
                )
            },
        )
    }
    if (confirm_run) {
        AsterDialog(
            on_dismiss = { confirm_run = false },
            title = stringResource(R.string.mail_rules_run_on_existing),
            message = stringResource(R.string.mail_rules_run_on_existing_confirm),
            footer = {
                AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { confirm_run = false },
                )
                AsterDialogDestructiveButton(
                    label = stringResource(R.string.mail_rules_run_on_existing),
                    onClick = { confirm_run = false; on_run() },
                )
            },
        )
    }
    val summary = rule_summary_text(rule = rule, folder_names = folder_names)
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
            imageVector = rule_icon(rule.actions),
            contentDescription = null,
            tint = rule_icon_tint(rule.color, island_surface_color(colors), colors.text_secondary),
            modifier = Modifier
                .size(rule_icon_size)
                .alpha(if (rule.enabled) 1f else 0.6f)
                .testTag("rule_icon"),
        )
        Spacer(Modifier.width(AsterSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = rule.name,
                color = if (rule.enabled) colors.text_primary else colors.text_secondary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text =
                    pluralStringResource(
                        R.plurals.mail_rules_applied_count,
                        applied_count.toInt(),
                        rule_count(applied_count),
                    ),
                color = colors.text_tertiary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (run != null && shows_server_run_line(local_pass)) {
                Text(
                    text = run_status_text(run),
                    color = colors.text_tertiary,
                    fontSize = 11.5.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (local_pass != null) {
                Text(
                    text = local_pass_text(local_pass),
                    color = colors.text_tertiary,
                    fontSize = 11.5.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(AsterSpacing.sm))
        AsterSwitch(
            checked = rule.enabled,
            onCheckedChange = on_toggle,
            modifier = Modifier.semantics { contentDescription = rule.name },
        )
        Box {
            IconButton(onClick = { menu_open = true }) {
                Icon(
                    imageVector = TablerIcons.DotsVertical,
                    contentDescription = stringResource(R.string.more_options),
                    tint = colors.text_secondary,
                )
            }
            aster_menu(expanded = menu_open, on_dismiss = { menu_open = false }) {
                aster_menu_item(
                    label = stringResource(R.string.mail_rules_edit_rule),
                    icon = TablerIcons.Pencil,
                    on_click = { menu_open = false; on_open() },
                )
                if (!rule_is_advanced(rule)) {
                    aster_menu_item(
                        label = stringResource(R.string.mail_rules_duplicate),
                        icon = TablerIcons.Copy,
                        on_click = { menu_open = false; on_duplicate() },
                    )
                }
                aster_menu_item(
                    label = stringResource(R.string.mail_rules_run_on_existing),
                    icon = TablerIcons.PlayerPlay,
                    on_click = { menu_open = false; confirm_run = true },
                )
                aster_menu_item(
                    label = stringResource(R.string.mail_rules_delete),
                    icon = TablerIcons.Trash,
                    destructive = true,
                    on_click = { menu_open = false; confirm_delete = true },
                )
            }
        }
    }
}
