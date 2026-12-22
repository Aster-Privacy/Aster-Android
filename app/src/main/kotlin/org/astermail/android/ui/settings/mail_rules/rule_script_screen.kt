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

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.*
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlert
import org.astermail.android.design.components.AsterAlertSeverity
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterDestructiveButton
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogDestructiveButton
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterDialogPrimaryButton
import org.astermail.android.design.field_surface_color
import org.astermail.android.guard.GuardHeldBanner
import org.astermail.android.mail_rules.MailRulesViewModel
import org.astermail.android.mail_rules.sieve.CompiledScript
import org.astermail.android.mail_rules.sieve.EXAMPLE_SCRIPT
import org.astermail.android.mail_rules.sieve.ImportedScript
import org.astermail.android.mail_rules.sieve.MAX_EDITOR_CHARS
import org.astermail.android.mail_rules.sieve.RuleScriptOutcome
import org.astermail.android.mail_rules.sieve.RuleScriptStatus
import org.astermail.android.mail_rules.sieve.RuleScriptText
import org.astermail.android.mail_rules.sieve.RuleScriptViewModel
import org.astermail.android.mail_rules.sieve.ScriptMessage
import org.astermail.android.mail_rules.sieve.SieveExport
import org.astermail.android.mail_rules.sieve.SieveFolderDirectory
import org.astermail.android.mail_rules.sieve.SkippedRuleReason
import org.astermail.android.mail_rules.sieve.compile_script
import org.astermail.android.mail_rules.sieve.create_script_folders
import org.astermail.android.mail_rules.sieve.describe_effects
import org.astermail.android.mail_rules.sieve.describe_problem
import org.astermail.android.mail_rules.sieve.describe_warning
import org.astermail.android.mail_rules.sieve.export_rules_as_sieve
import org.astermail.android.mail_rules.sieve.read_script
import org.astermail.android.mail_rules.sieve.rules_over_limit
import org.astermail.android.mail_rules.sieve.script_crlf
import org.astermail.android.mail_rules.sieve.script_lf
import org.astermail.android.mail_rules.sieve.script_line_range
import org.astermail.android.mail_rules.sieve.script_matches_rules
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.settings.detail.bimi.bimi_first_line_icon
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.detail_scaffold
import org.astermail.android.ui.settings.detail.info_dialog_button
import org.astermail.android.ui.settings.detail.load_failed_card
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.astermail.android.ui.settings.detail.settings_toggle_row
import org.astermail.android.ui.settings.detail.skeleton_card_list
import org.astermail.android.ui.settings.detail.v_gap

private const val COMPILE_DELAY_MS = 500L
private const val SIEVE_MIME_TYPE = "application/sieve"
private const val SCRIPT_FILE_NAME = "aster-mail.sieve"
private const val RULES_FILE_NAME = "aster-mail-rules.sieve"

private data class CheckedScript(
    val source: String,
    val directory: SieveFolderDirectory,
    val compiled: CompiledScript,
)

private data class ScriptDraft(val source: String, val enabled: Boolean)

private enum class ScriptDialog { DISCARD, DELETE }

private suspend fun SettingsViewModel.create_script_folder(name: String, parent_token: String?): LabelItem? {
    val token = suspendCancellableCoroutine<String?> { continuation ->
        create_folder(
            name = name,
            parent_token = parent_token,
            on_created = { if (continuation.isActive) continuation.resume(it) },
            on_failed = { if (continuation.isActive) continuation.resume(null) },
        )
    }
    clear_action_result()
    return token?.let { created -> state.value.labels.firstOrNull { it.label_token == created } }
}

private suspend fun import_script(context: Context, uri: Uri): ImportedScript = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openInputStream(uri)?.use(::read_script) ?: ImportedScript.Unreadable
    } catch (t: CancellationException) {
        throw t
    } catch (_: Exception) {
        ImportedScript.Unreadable
    }
}

private suspend fun export_script(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openOutputStream(uri, "wt")?.use {
            it.write(text.toByteArray(Charsets.UTF_8))
            true
        } ?: false
    } catch (t: CancellationException) {
        throw t
    } catch (_: Exception) {
        false
    }
}

@Composable
fun RuleScriptScreen(
    on_back: () -> Unit,
    script_vm: RuleScriptViewModel = hiltViewModel(),
    rules_vm: MailRulesViewModel = hiltViewModel(),
    limits_vm: PlanLimitsViewModel = hiltViewModel(),
    settings_vm: SettingsViewModel = shared_settings_view_model(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val script_state by script_vm.state.collectAsStateWithLifecycle()
    val rules_state by rules_vm.state.collectAsStateWithLifecycle()
    val limits_state by limits_vm.state.collectAsStateWithLifecycle()
    val settings_state by settings_vm.state.collectAsStateWithLifecycle()
    val strings = remember_script_strings()
    val build_directory = remember_directory_builder(settings_state)
    val directory = remember(build_directory) { build_directory(settings_state.labels) }

    LaunchedEffect(Unit) {
        script_vm.load()
        rules_vm.load()
        settings_vm.load_labels(force = !settings_state.all_labels_fetched)
        settings_vm.load_tags(force = false)
    }

    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var enabled by rememberSaveable { mutableStateOf(true) }
    var is_opened by rememberSaveable { mutableStateOf(false) }
    var opened_revision by rememberSaveable { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var checked by remember { mutableStateOf<CheckedScript?>(null) }
    var held_draft by remember { mutableStateOf<ScriptDraft?>(null) }
    var is_preparing by remember { mutableStateOf(false) }
    var is_deleting by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<ScriptDialog?>(null) }
    var pending_import by remember { mutableStateOf<String?>(null) }
    var pending_rules by remember { mutableStateOf<SieveExport?>(null) }
    val focus_requester = remember { FocusRequester() }

    val script = script_state.script
    val is_ready = script_state.status == RuleScriptStatus.READY
    val is_unreadable = script != null && script.text == null
    val saved_draft = ScriptDraft(script?.text?.source.orEmpty(), script?.stored?.enabled ?: true)
    val draft = ScriptDraft(field.text, enabled)
    val is_changed = is_opened && draft != saved_draft && draft != held_draft
    val is_busy = is_preparing || script_state.is_saving
    val is_empty = field.text.isBlank()
    val folders_ready = settings_state.all_labels_fetched && settings_state.tags_loaded
    val folders_failed = !settings_state.all_labels_fetched && "all" in settings_state.labels_loaded_types
    val live_script_rules = rules_state.rules.filter { it.from_script }
    val other_rules = rules_state.rules.filter { !it.from_script }
    val rules_known = !rules_state.is_loading && rules_state.error == null

    LaunchedEffect(is_ready, script?.stored?.revision) {
        if (!is_ready) return@LaunchedEffect
        val revision = script?.stored?.revision
        if (!is_opened) {
            field = TextFieldValue(saved_draft.source)
            enabled = saved_draft.enabled
            is_opened = true
        } else if (revision != opened_revision && draft != saved_draft) {
            failure = context.getString(R.string.rule_script_changed)
        }
        opened_revision = revision
    }

    LaunchedEffect(field.text, directory, folders_ready) {
        val source = field.text
        if (!folders_ready || source.isBlank()) {
            checked = null
            return@LaunchedEffect
        }
        delay(COMPILE_DELAY_MS)
        val compiled = withContext(Dispatchers.Default) { compile_script(source, directory, strings) }
        checked = CheckedScript(source, directory, compiled)
    }

    fun over_limit(compiled: CompiledScript) = if (rules_known) {
        rules_over_limit(
            compiled.result.rules.size,
            live_script_rules.size,
            rules_state.rules.size,
            limits_state.limits?.limits?.get("max_custom_filters")?.limit ?: -1,
        )
    } else {
        null
    }

    val current_check = checked?.takeIf { it.source == field.text && it.directory === directory }
    val compiled = checked?.compiled
    val is_valid = compiled != null && compiled.result.problems.isEmpty()
    val has_no_rules = is_valid && compiled.result.rules.isEmpty()
    val limit = if (is_valid) over_limit(compiled) else null
    val is_out_of_date = script?.text != null && field.text == saved_draft.source && current_check != null &&
        rules_known && !script_matches_rules(current_check.compiled, live_script_rules)
    val can_save = is_ready && folders_ready && !is_busy && !is_empty && (is_changed || is_out_of_date) &&
        (current_check == null || (is_valid && !has_no_rules && limit == null))

    fun edit(value: TextFieldValue) {
        val next = if ('\r' in value.text) {
            val text = script_lf(value.text)
            TextFieldValue(text, TextRange(value.selection.end.coerceAtMost(text.length)))
        } else {
            value
        }
        if (next.text.length > MAX_EDITOR_CHARS) {
            failure = context.getString(R.string.rule_script_problem_too_large)
            return
        }
        if (next.text != field.text) failure = null
        field = next
    }

    fun go_to_line(line: Int) {
        val range = script_line_range(field.text, line)
        field = field.copy(selection = TextRange(range.first, range.last))
        focus_requester.requestFocus()
        keyboard?.show()
    }

    fun finish_save(outcome: RuleScriptOutcome, saved: ScriptDraft) {
        when (outcome) {
            RuleScriptOutcome.SAVED -> {
                app_toast.show(context.getString(R.string.rule_script_saved))
                on_back()
            }
            RuleScriptOutcome.HELD -> held_draft = saved
            else -> failure = context.getString(script_outcome_message(outcome))
        }
    }

    fun save() {
        if (!can_save) return
        failure = null
        is_preparing = true
        val saved = draft
        scope.launch {
            try {
                var active_directory = directory
                var current = withContext(Dispatchers.Default) {
                    compile_script(saved.source, active_directory, strings)
                }
                checked = CheckedScript(saved.source, active_directory, current)
                val first_problem = current.result.problems.firstOrNull()
                if (first_problem != null) {
                    describe_problem(first_problem, active_directory, script?.text?.folders.orEmpty(), strings)
                        .line?.let(::go_to_line)
                    return@launch
                }
                if (current.result.rules.isEmpty() || over_limit(current) != null) return@launch
                if (current.result.folders_to_create.isNotEmpty()) {
                    val created = create_script_folders(
                        current.result.folders_to_create,
                        settings_vm.state.value.labels,
                        build_directory,
                        settings_vm::create_script_folder,
                    )
                    val failed = created.failed
                    if (failed != null) {
                        failure = context.getString(R.string.rule_script_folder_failed, failed)
                        return@launch
                    }
                    active_directory = created.directory
                    current = withContext(Dispatchers.Default) {
                        compile_script(saved.source, active_directory, strings)
                    }
                    if (current.result.problems.isNotEmpty() || current.result.folders_to_create.isNotEmpty()) {
                        failure = context.getString(R.string.rule_script_save_failed)
                        return@launch
                    }
                }
                script_vm.save(
                    RuleScriptText(saved.source, current.folders),
                    saved.enabled,
                    current.result.rules,
                ) { finish_save(it, saved) }
            } finally {
                is_preparing = false
            }
        }
    }

    fun remove() {
        dialog = null
        failure = null
        is_deleting = true
        script_vm.remove { outcome ->
            is_deleting = false
            when (outcome) {
                RuleScriptOutcome.SAVED -> {
                    app_toast.show(context.getString(R.string.rule_script_deleted))
                    on_back()
                }
                RuleScriptOutcome.HELD -> Unit
                RuleScriptOutcome.CHANGED -> failure = context.getString(R.string.rule_script_changed_elsewhere)
                else -> failure = context.getString(R.string.rule_script_delete_failed)
            }
        }
    }

    fun request_close() {
        when {
            is_busy -> Unit
            is_changed -> dialog = ScriptDialog.DISCARD
            else -> on_back()
        }
    }

    fun apply_import(text: String) {
        edit(TextFieldValue(text))
        pending_import = null
    }

    val import_launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        failure = null
        scope.launch {
            when (val imported = import_script(context, uri)) {
                is ImportedScript.Text -> {
                    if (field.text.isBlank() || field.text == imported.source) {
                        apply_import(imported.source)
                    } else {
                        pending_import = imported.source
                    }
                }
                ImportedScript.TooLarge -> failure = context.getString(R.string.rule_script_problem_too_large)
                ImportedScript.Unreadable -> failure = context.getString(R.string.rule_script_import_failed)
            }
        }
    }

    val export_launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SIEVE_MIME_TYPE),
    ) { uri ->
        val text = script_vm.take_export()
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (text == null || !export_script(context, uri, text)) {
                failure = context.getString(R.string.something_went_wrong)
            }
        }
    }

    fun export(text: String, file_name: String) {
        script_vm.prepare_export(text)
        try {
            export_launcher.launch(file_name)
        } catch (_: android.content.ActivityNotFoundException) {
            script_vm.take_export()
            failure = context.getString(R.string.something_went_wrong)
        }
    }

    fun export_rules() {
        val exported = export_rules_as_sieve(other_rules, directory::export_name)
        if (exported.skipped.isEmpty()) export(exported.source, RULES_FILE_NAME) else pending_rules = exported
    }

    BackHandler(enabled = is_changed || is_busy) { request_close() }

    detail_scaffold(title = stringResource(R.string.rule_script_title), on_back = ::request_close) {
        when {
            script_state.status == RuleScriptStatus.UNAVAILABLE || script_state.status == RuleScriptStatus.FAILED -> {
                load_failed_card(stringResource(R.string.rule_script_load_failed)) { script_vm.load() }
                return@detail_scaffold
            }
            !is_opened -> {
                skeleton_card_list(rows = 2)
                return@detail_scaffold
            }
        }
        script_state.held?.let {
            GuardHeldBanner(it, Modifier.fillMaxWidth())
            v_gap()
        }
        settings_group {
            settings_toggle_row(
                title = stringResource(R.string.rule_script_turn_on),
                checked = enabled,
                enabled = !is_busy,
                test_tag = "rule_script_enabled",
                on_change = { enabled = it },
            )
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.rule_script_import),
                icon = TablerIcons.Upload,
                on_click = {
                    if (!is_busy) {
                        try {
                            import_launcher.launch(arrayOf("*/*"))
                        } catch (_: android.content.ActivityNotFoundException) {
                            failure = context.getString(R.string.something_went_wrong)
                        }
                    }
                },
            )
        }
        v_gap()
        if (is_unreadable) {
            AsterAlert(stringResource(R.string.rule_script_unreadable), severity = AsterAlertSeverity.warning)
            v_gap()
        }
        script_field(
            value = field,
            on_change = ::edit,
            enabled = !is_busy,
            shows_example = !is_unreadable,
            focus_requester = focus_requester,
        )
        v_gap()
        failure?.let {
            AsterAlert(it)
            v_gap()
        }
        if (folders_failed) {
            load_failed_card(null) {
                settings_vm.load_labels(force = true)
                settings_vm.load_tags()
            }
            v_gap()
        }
        if (compiled != null && !is_empty) {
            script_result(
                compiled = compiled,
                directory = checked?.directory ?: directory,
                saved_folders = script?.text?.folders.orEmpty(),
                has_no_rules = has_no_rules,
                on_line = ::go_to_line,
            )
        }
        limit?.let {
            AsterAlert(
                stringResource(R.string.rule_script_over_limit, it.needed.toString(), it.available.toString()),
                severity = AsterAlertSeverity.warning,
            )
            v_gap()
        }
        if (is_out_of_date) {
            AsterAlert(stringResource(R.string.rule_script_out_of_date), severity = AsterAlertSeverity.warning)
            v_gap()
        }
        script_notes(has_other_rules = other_rules.isNotEmpty())
        v_gap(AsterSpacing.lg)
        AsterButton(
            label = stringResource(R.string.save),
            onClick = ::save,
            enabled = can_save,
            is_loading = is_busy && !is_deleting,
            modifier = Modifier.fillMaxWidth().testTag("rule_script_save"),
        )
        if (script != null) {
            v_gap(AsterSpacing.sm)
            AsterDestructiveButton(
                label = stringResource(R.string.delete),
                onClick = { dialog = ScriptDialog.DELETE },
                enabled = !is_busy,
                is_loading = is_deleting,
                modifier = Modifier.fillMaxWidth().testTag("rule_script_delete"),
            )
        }
        if (!is_empty || other_rules.isNotEmpty()) {
            v_gap(AsterSpacing.lg)
            settings_group(title = stringResource(R.string.rule_script_export)) {
                if (!is_empty) {
                    detail_row(
                        title = stringResource(R.string.rule_script_export_this),
                        icon = TablerIcons.Download,
                        on_click = { export(script_crlf(field.text), SCRIPT_FILE_NAME) },
                    )
                }
                if (!is_empty && other_rules.isNotEmpty()) settings_row_gap()
                if (other_rules.isNotEmpty()) {
                    detail_row(
                        title = stringResource(R.string.rule_script_export_rules),
                        icon = TablerIcons.Download,
                        on_click = { if (settings_state.all_labels_fetched) export_rules() },
                    )
                }
            }
        }
        v_gap(AsterSpacing.xxl)
    }

    when (dialog) {
        ScriptDialog.DISCARD -> AsterDialog(
            on_dismiss = { dialog = null },
            title = stringResource(R.string.compose_discard_changes_title),
            footer = {
                AsterDialogOutlineButton(
                    label = stringResource(R.string.contact_keep_editing),
                    onClick = { dialog = null },
                )
                AsterDialogDestructiveButton(
                    label = stringResource(R.string.discard),
                    onClick = {
                        dialog = null
                        on_back()
                    },
                )
            },
        )
        ScriptDialog.DELETE -> AsterDialog(
            on_dismiss = { dialog = null },
            title = stringResource(R.string.rule_script_delete_title),
            message = stringResource(R.string.rule_script_delete_message),
            footer = {
                AsterDialogOutlineButton(label = stringResource(R.string.cancel), onClick = { dialog = null })
                AsterDialogDestructiveButton(label = stringResource(R.string.delete), onClick = ::remove)
            },
        )
        null -> Unit
    }
    pending_import?.let { text ->
        AsterDialog(
            on_dismiss = { pending_import = null },
            title = stringResource(R.string.rule_script_replace_title),
            message = stringResource(R.string.rule_script_replace_message),
            footer = {
                AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = { pending_import = null },
                )
                AsterDialogPrimaryButton(
                    label = stringResource(R.string.rule_script_replace_confirm),
                    onClick = { apply_import(text) },
                )
            },
        )
    }
    pending_rules?.let { exported ->
        skipped_rules_dialog(
            exported = exported,
            on_dismiss = { pending_rules = null },
            on_export = {
                pending_rules = null
                export(exported.source, RULES_FILE_NAME)
            },
        )
    }
}

@Composable
private fun script_field(
    value: TextFieldValue,
    on_change: (TextFieldValue) -> Unit,
    enabled: Boolean,
    shows_example: Boolean,
    focus_requester: FocusRequester,
) {
    val colors = AsterMaterial.colors
    val title = stringResource(R.string.rule_script_title)
    val interaction_source = remember { MutableInteractionSource() }
    val is_focused by interaction_source.collectIsFocusedAsState()
    val text_style = TextStyle(
        color = colors.text_primary,
        fontFamily = FontFamily.Monospace,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        textDirection = TextDirection.Ltr,
    )
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(
            value = value,
            onValueChange = on_change,
            enabled = enabled,
            textStyle = text_style,
            cursorBrush = SolidColor(colors.accent_blue),
            interactionSource = interaction_source,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Text,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = 300.dp)
                .focusRequester(focus_requester)
                .testTag("rule_script_source")
                .semantics { contentDescription = title },
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp)
                        .clip(AsterShapes.control)
                        .background(field_surface_color(colors))
                        .border(
                            width = 1.5.dp,
                            color = if (is_focused) colors.accent_blue else Color.Transparent,
                            shape = AsterShapes.control,
                        )
                        .padding(AsterSpacing.md),
                ) {
                    if (shows_example && value.text.isEmpty()) {
                        Text(text = EXAMPLE_SCRIPT, style = text_style, color = colors.text_muted)
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
private fun script_result(
    compiled: CompiledScript,
    directory: SieveFolderDirectory,
    saved_folders: Map<String, String>,
    has_no_rules: Boolean,
    on_line: (Int) -> Unit,
) {
    val colors = AsterMaterial.colors
    val strings = remember_script_strings()
    val problems = compiled.result.problems.map { describe_problem(it, directory, saved_folders, strings) }
    if (problems.isNotEmpty()) {
        problems.forEach { script_message(it, colors.danger, on_line, is_problem = true) }
        v_gap()
        return
    }
    if (has_no_rules) {
        script_note(stringResource(R.string.rule_script_no_effect))
    } else {
        Text(
            text = stringResource(R.string.rule_script_effects_title),
            color = colors.text_primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = AsterSpacing.xs, vertical = AsterSpacing.xs),
        )
        describe_effects(compiled, directory, strings).forEach { effect ->
            Text(
                text = effect,
                color = colors.text_secondary,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = AsterSpacing.xs, vertical = 2.dp),
            )
        }
    }
    compiled.result.warnings.forEach { script_message(describe_warning(it, strings), colors.text_secondary, on_line) }
    v_gap()
}

@Composable
private fun script_message(
    message: ScriptMessage,
    color: Color,
    on_line: (Int) -> Unit,
    is_problem: Boolean = false,
) {
    val line = message.line
    val text = if (line == null) {
        message.text
    } else {
        stringResource(R.string.rule_script_line, line.toString(), message.text)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (line == null) {
                    Modifier
                } else {
                    Modifier.clip(AsterShapes.control).clickable { on_line(line) }.heightIn(min = 48.dp)
                },
            )
            .padding(horizontal = AsterSpacing.xs, vertical = AsterSpacing.xs),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            if (is_problem) bimi_first_line_icon(TablerIcons.AlertCircle, color, 16.dp, 20.sp)
            Text(text = text, color = color, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun script_notes(has_other_rules: Boolean) {
    val title = stringResource(R.string.rule_script_notes_title)
    val notes = listOfNotNull(
        stringResource(R.string.rule_script_note_aster),
        stringResource(R.string.rule_script_note_spam),
        if (has_other_rules) stringResource(R.string.rule_script_note_other_rules) else null,
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = AsterSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.rule_script_server_notice),
            color = AsterMaterial.colors.text_tertiary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f, fill = false),
        )
        info_dialog_button(
            title = title,
            description = notes.joinToString("\n\n"),
            content_description = title,
        )
    }
}

@Composable
private fun script_note(text: String) {
    Text(
        text = text,
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = AsterSpacing.xs, vertical = 3.dp),
    )
}

@Composable
private fun skipped_rules_dialog(exported: SieveExport, on_dismiss: () -> Unit, on_export: () -> Unit) {
    val colors = AsterMaterial.colors
    val can_export = exported.exported_count > 0
    AsterDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.rule_script_skipped_title),
        message = stringResource(
            if (can_export) R.string.rule_script_skipped_message else R.string.rule_script_skipped_all,
        ),
        body = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
            ) {
                exported.skipped.forEach { rule ->
                    Text(
                        text = stringResource(
                            if (rule.reason == SkippedRuleReason.OFF) {
                                R.string.rule_script_skipped_off
                            } else {
                                R.string.rule_script_skipped_unsupported
                            },
                            rule.name,
                        ),
                        color = colors.text_secondary,
                        fontSize = 14.sp,
                    )
                }
            }
        },
        footer = {
            AsterDialogOutlineButton(
                label = stringResource(if (can_export) R.string.cancel else R.string.close),
                onClick = on_dismiss,
            )
            if (can_export) {
                AsterDialogPrimaryButton(label = stringResource(R.string.rule_script_export), onClick = on_export)
            }
        },
    )
}
