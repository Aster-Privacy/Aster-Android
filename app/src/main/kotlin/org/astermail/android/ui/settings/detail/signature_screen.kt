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
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import compose.icons.TablerIcons
import compose.icons.tablericons.Check
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.field_surface_color
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.aster_shared_axis_slide_px
import org.astermail.android.design.components.AsterActionRow
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.settings.DecryptedSignature
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.settings.SignatureAddress
import org.astermail.android.settings.SignatureDraft
import org.astermail.android.settings.build_signature_addresses
import org.astermail.android.settings.signature_address_groups
import org.astermail.android.settings.signature_address_owner
import org.astermail.android.settings.signature_address_selected
import org.astermail.android.settings.signature_assignment
import org.astermail.android.settings.signature_can_set_default
import org.astermail.android.settings.signature_default_checked
import org.astermail.android.settings.signature_used_by
import org.astermail.android.settings.toggle_signature_address
import org.astermail.android.settings.toggle_signature_domain
import org.astermail.android.ui.settings.join_launched

@Composable
fun SignatureScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit,
) {
    val colors = AsterMaterial.colors
    val vm: SettingsViewModel = shared_settings_view_model()
    val plan_vm: PlanLimitsViewModel = hiltViewModel()
    val signatures by vm.signatures.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val plan_state by plan_vm.state.collectAsStateWithLifecycle()
    val is_paid: Boolean? = plan_state.limits?.let { it.plan_code != "free" }
    var editing by remember { mutableStateOf<DecryptedSignature?>(null) }
    var editing_id by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var duplicate_of by rememberSaveable { mutableStateOf<String?>(null) }
    var pending_delete by remember { mutableStateOf<DecryptedSignature?>(null) }
    val multi by vm.signature_multi.collectAsStateWithLifecycle()
    val addresses = remember(state.user?.email, state.aliases, state.custom_domain_addresses, state.domains, state.ghost_aliases) {
        build_signature_addresses(
            primary_email = state.user?.email,
            aliases = state.aliases,
            domain_addresses = state.custom_domain_addresses,
            domains = state.domains,
            ghosts = state.ghost_aliases,
        )
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val save_scope = androidx.compose.runtime.rememberCoroutineScope()
    var fitting_signature by remember { mutableStateOf(false) }
    var saving_signature by remember { mutableStateOf(false) }
    var editor_session by remember { mutableStateOf(0) }
    fun close_editor() {
        editor_session++
        saving_signature = false
        editing = null
        editing_id = null
        creating = false
        duplicate_of = null
    }

    LaunchedEffect(state.save_status) {
        if (state.save_status == org.astermail.android.settings.SaveStatus.ERROR) {
            val message = state.error ?: context.getString(R.string.settings_save_failed_banner)
            org.astermail.android.ui.common.app_toast.show(org.astermail.android.ui.common.TopToastState(message = message.toString(), duration_ms = org.astermail.android.ui.common.toast_action_duration_ms))
            vm.reset_transient_state()
        }
    }

    LaunchedEffect(editing_id, signatures) {
        val id = editing_id ?: return@LaunchedEffect
        if (editing == null) editing = signatures.firstOrNull { it.id == id }
    }

    LaunchedEffect(Unit) {
        vm.load_profile()
        vm.load_custom_domain_addresses()
        vm.load_domains(prefetch_dns = false)
        vm.load_ghost_aliases()
        vm.load_aliases()
        vm.load_signature()
        vm.load_preferences()
    }

    val reduce_motion = aster_reduce_motion()
    val slide_px = aster_shared_axis_slide_px()
    AnimatedContent(
        targetState = editing != null || creating,
        transitionSpec = { settings_sub_screen_axis_x(forward = targetState, slide_px = slide_px, reduce_motion = reduce_motion) },
        label = "signature_editor",
    ) { editor_open ->
    if (editor_open) {
        val held_initial = remember { editing }
        val duplicate_source = remember(duplicate_of, signatures.isEmpty()) {
            signatures.firstOrNull { it.id == duplicate_of }
        }
        val copy_name = duplicate_source?.let { stringResource(R.string.signature_copy_name, it.name) }
        signature_edit_modal(
            initial = held_initial,
            seed = held_initial ?: duplicate_source,
            seed_name = copy_name ?: held_initial?.name.orEmpty(),
            is_open = editing != null || creating,
            addresses = addresses,
            all_signatures = signatures,
            multi = multi,
            is_saving = saving_signature,
            on_cancel = { close_editor() },
            on_save = save@{ draft, chosen_default ->
                if (fitting_signature || saving_signature) return@save
                val target = editing
                if (editing_id != null && target == null) return@save
                fitting_signature = true
                saving_signature = true
                val session = editor_session
                val on_result: (Boolean) -> Unit = { saved ->
                    if (session == editor_session) {
                        if (saved) close_editor() else saving_signature = false
                    }
                }
                save_scope.launch {
                    val content = if (draft.is_html) {
                        vm.fit_signature_for_save(draft.content)
                    } else {
                        draft.content.takeIf { org.astermail.android.settings.signature_fits(it) }
                    }
                    fitting_signature = false
                    if (session != editor_session) return@launch
                    if (content == null) {
                        saving_signature = false
                        org.astermail.android.ui.common.app_toast.show(org.astermail.android.ui.common.TopToastState(message = context.getString(R.string.signature_too_large).toString(), duration_ms = org.astermail.android.ui.common.toast_action_duration_ms))
                        return@launch
                    }
                    val assignment = signature_assignment(
                        original = held_initial ?: target,
                        all = signatures,
                        selected = draft.address_ids,
                        chosen = chosen_default,
                        multi = multi,
                        duplicate = duplicate_of != null,
                    )
                    if (target != null) {
                        vm.update_signature(
                            id = target.id,
                            name = draft.name,
                            content = content,
                            is_html = draft.is_html,
                            alias_id = assignment.alias_id.takeIf { assignment.send_alias },
                            placement = draft.placement,
                            clear_alias = assignment.send_alias && assignment.alias_id == null,
                            address_ids = assignment.address_ids,
                            make_default = assignment.make_default,
                            on_result = on_result,
                        )
                    } else {
                        vm.create_signature(
                            name = draft.name,
                            content = content,
                            is_default = assignment.make_default,
                            is_html = draft.is_html,
                            alias_id = assignment.alias_id,
                            placement = draft.placement,
                            address_ids = assignment.address_ids,
                            on_result = on_result,
                        )
                    }
                }
            },
            on_delete = { if (!saving_signature) pending_delete = editing },
        )
    } else {
    detail_scaffold(
        title = stringResource(R.string.signature),
        on_back = on_back,
        on_refresh = {
            vm.join_launched {
                vm.load_aliases(force = true)
                vm.load_custom_domain_addresses(force = true)
                vm.load_ghost_aliases()
                vm.load_signature()
                vm.load_preferences(force = true)
            }
        },
        refresh_enabled = !fitting_signature && state.save_status != org.astermail.android.settings.SaveStatus.SAVING,
    ) {
        preferences_save_error_banner()
        section_label(stringResource(R.string.your_signature))
        if (signatures.isEmpty()) {
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AsterSpacing.lg),
                ) {
                    Text(
                        text = stringResource(R.string.signature_placeholder),
                        color = colors.text_muted,
                        fontSize = 14.sp,
                    )
                }
            }
        } else {
            val sorted = signatures.sortedWith(
                compareByDescending<DecryptedSignature> { it.is_default }.thenBy { it.name.lowercase() },
            )
            sorted.forEachIndexed { index, sig ->
                if (index > 0) v_gap(AsterSpacing.sm)
                signature_list_row(
                    signature = sig,
                    used_by = signature_used_by(sig, addresses),
                    can_set_default = signature_can_set_default(sig, multi),
                    on_set_default = { vm.set_default_signature(sig.id) },
                    on_edit = { editing = sig; editing_id = sig.id },
                    on_duplicate = { duplicate_of = sig.id; creating = true },
                    on_delete = { pending_delete = sig },
                )
            }
        }
        v_gap(AsterSpacing.md)
        AsterSecondaryButton(
            label = stringResource(R.string.add_signature),
            onClick = { creating = true },
        )
        v_gap(AsterSpacing.xxl)
        section_label(stringResource(R.string.show_aster_branding))
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.show_aster_branding_description),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(AsterSpacing.md))
                AsterSwitch(
                    checked = state.preferences?.show_aster_branding == true,
                    enabled = is_paid == true && state.preferences != null && state.preferences_authoritative,
                    onCheckedChange = { checked ->
                        val base = state.preferences ?: return@AsterSwitch
                        vm.save_preferences(base.copy(show_aster_branding = checked))
                    },
                )
            }
        }
        if (is_paid == false) {
            v_gap(AsterSpacing.md)
            Text(
                text = stringResource(R.string.show_aster_branding_free_note),
                color = colors.text_muted,
                fontSize = 12.sp,
            )
            v_gap(AsterSpacing.sm)
            AsterButton(
                label = stringResource(R.string.upgrade),
                onClick = { on_open("billing") },
            )
        }
        v_gap(AsterSpacing.xxl)
    }
    }
    }
    val delete_target = pending_delete
    if (delete_target != null) {
        org.astermail.android.design.components.AsterAlertDialog(
            on_dismiss = { pending_delete = null },
            title = stringResource(R.string.delete_signature),
            message = stringResource(
                R.string.delete_signature_message,
                delete_target.name.ifBlank { stringResource(R.string.signature) },
            ),
            confirm_label = stringResource(R.string.delete),
            cancel_label = stringResource(R.string.cancel),
            confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
            on_confirm = {
                pending_delete = null
                vm.delete_signature(delete_target.id)
                close_editor()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun signature_list_row(
    signature: DecryptedSignature,
    used_by: List<String>,
    can_set_default: Boolean,
    on_set_default: () -> Unit,
    on_edit: () -> Unit,
    on_duplicate: () -> Unit,
    on_delete: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val preview = remember(signature.content, signature.is_html) {
        val text = if (signature.is_html) {
            org.astermail.android.mail.strip_body_html(signature.content)
        } else {
            signature.content
        }
        text.trim()
    }
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = on_edit)
                .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = signature.name.ifBlank { stringResource(R.string.signature) },
                    color = colors.text_primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (signature.is_default) {
                    Spacer(Modifier.width(AsterSpacing.sm))
                    Text(
                        text = stringResource(R.string.default_signature_name),
                        color = colors.accent_blue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (preview.isNotEmpty()) {
                Text(
                    text = preview,
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (signature.is_default) {
                signature_usage_line(stringResource(R.string.signature_used_for_other_addresses))
            }
            if (used_by.isNotEmpty()) {
                signature_usage_line(stringResource(R.string.signature_used_by, used_by.joinToString(", ")))
            } else if (!signature.is_default) {
                signature_usage_line(stringResource(R.string.signature_not_used_automatically))
            }
            FlowRow {
                if (can_set_default) {
                    TextButton(onClick = on_set_default) {
                        Text(stringResource(R.string.signature_set_as_default), color = colors.accent_blue)
                    }
                }
                TextButton(onClick = on_edit) {
                    Text(stringResource(R.string.edit), color = colors.accent_blue)
                }
                TextButton(onClick = on_duplicate) {
                    Text(stringResource(R.string.mail_rules_duplicate), color = colors.accent_blue)
                }
                TextButton(onClick = on_delete) {
                    Text(stringResource(R.string.delete), color = colors.danger)
                }
            }
        }
    }
}

@Composable
private fun signature_usage_line(text: String) {
    Text(
        text = text,
        color = AsterMaterial.colors.text_secondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(top = AsterSpacing.xs),
    )
}

@Composable
private fun signature_check_row(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    notes: List<String>,
    on_toggle: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { on_toggle() })
            .heightIn(min = 48.dp)
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(AsterSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (enabled) colors.text_primary else colors.text_muted,
                fontSize = 15.sp,
            )
            notes.forEach { note ->
                Text(text = note, color = colors.text_secondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun signature_apply_to(
    original: DecryptedSignature?,
    addresses: List<SignatureAddress>,
    all_signatures: List<DecryptedSignature>,
    selected: List<String>,
    chosen_default: Boolean?,
    multi: Boolean,
    on_change: (selected: List<String>, chosen_default: Boolean?) -> Unit,
) {
    val colors = AsterMaterial.colors
    val default_checked = signature_default_checked(original, all_signatures, selected, chosen_default, multi)
    val default_locked = original?.is_default == true && default_checked
    val groups = signature_address_groups(
        addresses = addresses,
        assigned = original?.address_ids.orEmpty() + selected,
        include_primary = multi,
    )
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            signature_check_row(
                label = stringResource(R.string.signature_all_other_addresses),
                checked = default_checked,
                enabled = !default_locked,
                notes = if (default_locked) listOf(stringResource(R.string.signature_default_locked_hint)) else emptyList(),
                on_toggle = {
                    if (multi) {
                        on_change(selected, !default_checked)
                    } else {
                        on_change(emptyList(), true)
                    }
                },
            )
            groups.forEach { group ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = group.domain,
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (multi) {
                        TextButton(onClick = { on_change(toggle_signature_domain(selected, group), chosen_default) }) {
                            Text(stringResource(R.string.select_all), color = colors.accent_blue)
                        }
                    }
                }
                group.addresses.forEach { address ->
                    val checked = signature_address_selected(selected, address.id)
                    val owner = signature_address_owner(all_signatures, original?.id, address.id)
                    val notes = mutableListOf<String>()
                    if (address.is_primary) notes.add(stringResource(R.string.primary_address))
                    if (!address.enabled) notes.add(stringResource(R.string.signature_turned_off))
                    if (owner != null) {
                        val owner_name = owner.name.ifBlank { stringResource(R.string.signature) }
                        notes.add(
                            if (checked) {
                                stringResource(R.string.signature_moves_from, owner_name)
                            } else {
                                stringResource(R.string.signature_used_by, owner_name)
                            },
                        )
                    }
                    signature_check_row(
                        label = address.email,
                        checked = checked,
                        enabled = multi || checked || owner == null,
                        notes = notes,
                        on_toggle = {
                            on_change(toggle_signature_address(selected, address.id, multi), chosen_default)
                        },
                    )
                }
            }
        }
    }
}

private val signature_content_saver = Saver<MutableState<String>, String>(
    save = { state -> state.value.takeIf { org.astermail.android.settings.signature_fits(it) } },
    restore = { mutableStateOf(it) },
)

internal fun same_signature_content(current: String, saved: String, is_html: Boolean): Boolean {
    if (current == saved) return true
    if (!is_html) return false
    fun comparable(html: String): String =
        org.jsoup.Jsoup.parseBodyFragment(sanitize_signature_html(html).replace(signature_filler_char, ""))
            .apply { outputSettings().prettyPrint(false) }
            .body()
            .html()
    return comparable(current) == comparable(saved)
}

@Composable
internal fun signature_edit_modal(
    initial: DecryptedSignature?,
    seed: DecryptedSignature?,
    seed_name: String,
    is_open: Boolean,
    addresses: List<SignatureAddress>,
    all_signatures: List<DecryptedSignature>,
    multi: Boolean,
    on_cancel: () -> Unit,
    on_save: (draft: SignatureDraft, chosen_default: Boolean?) -> Unit,
    on_delete: () -> Unit,
    is_saving: Boolean = false,
) {
    val colors = AsterMaterial.colors
    var name by rememberSaveable { mutableStateOf(seed_name) }
    var content by rememberSaveable(saver = signature_content_saver) { mutableStateOf(seed?.content.orEmpty()) }
    var selected by rememberSaveable { mutableStateOf(initial?.address_ids.orEmpty()) }
    var chosen_default by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var placement by rememberSaveable { mutableStateOf(seed?.placement) }
    var is_html by rememberSaveable { mutableStateOf(seed?.is_html ?: false) }
    val editor_controller = remember { signature_editor_controller() }
    var show_discard by rememberSaveable { mutableStateOf(false) }

    fun has_changes(): Boolean =
        name != seed_name ||
            selected != initial?.address_ids.orEmpty() ||
            chosen_default != null ||
            placement != seed?.placement ||
            is_html != (seed?.is_html ?: false) ||
            !same_signature_content(content, seed?.content.orEmpty(), is_html)

    val request_close: () -> Unit = {
        if (has_changes()) show_discard = true else on_cancel()
    }

    BackHandler(enabled = is_open) { request_close() }

    if (show_discard && is_open) {
        discard_changes_dialog(
            on_keep = { show_discard = false },
            on_discard = {
                show_discard = false
                on_cancel()
            },
        )
    }

    fun commit(latest_content: String) {
        val prepared = if (is_html) {
            sanitize_signature_html(latest_content)
        } else {
            latest_content
        }
        if (prepared.isBlank()) return
        on_save(
            SignatureDraft(name, prepared, is_html, placement, selected),
            chosen_default,
        )
    }

    detail_scaffold(
        title = if (initial == null) stringResource(R.string.add_signature) else stringResource(R.string.signature),
        on_back = request_close,
    ) {
        section_label(stringResource(R.string.signature_name))
        AsterTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
        )
        v_gap(AsterSpacing.lg)
        section_label(stringResource(R.string.your_signature))
        if (is_html) {
            signature_format_toolbar(controller = editor_controller)
            v_gap(AsterSpacing.sm)
            signature_rich_editor(
                initial_html = content,
                controller = editor_controller,
                on_html_change = { content = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AsterShapes.control)
                    .background(field_surface_color(colors))
                    .height(220.dp),
            )
            v_gap(AsterSpacing.sm)
            AsterSecondaryButton(
                label = stringResource(R.string.signature_edit_as_plain),
                onClick = {
                    content = signature_html_to_plain_text(content)
                    is_html = false
                },
            )
        } else {
            AsterTextField(
                value = content,
                onValueChange = { content = it },
                placeholder = stringResource(R.string.signature_placeholder),
                singleLine = false,
                min_height = 160.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            v_gap(AsterSpacing.sm)
            AsterSecondaryButton(
                label = stringResource(R.string.signature_add_formatting),
                onClick = {
                    content = plain_signature_to_html(content)
                    is_html = true
                },
            )
        }
        v_gap(AsterSpacing.lg)
        section_label(stringResource(R.string.signature_apply_to))
        signature_apply_to(
            original = initial,
            addresses = addresses,
            all_signatures = all_signatures,
            selected = selected,
            chosen_default = chosen_default,
            multi = multi,
            on_change = { next, chosen ->
                selected = next
                chosen_default = chosen
            },
        )
        v_gap(AsterSpacing.lg)
        section_label(stringResource(R.string.signature_placement))
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Column {
                dropdown_row(
                    label = stringResource(R.string.signature_placement_inherit),
                    selected = placement == null,
                    on_click = { placement = null },
                )
                dropdown_row(
                    label = stringResource(R.string.signature_placement_above),
                    selected = placement == 1,
                    on_click = { placement = 1 },
                )
                dropdown_row(
                    label = stringResource(R.string.signature_placement_below),
                    selected = placement == 0,
                    on_click = { placement = 0 },
                )
            }
        }
        v_gap(AsterSpacing.lg)
        val can_save = content.isNotBlank()
        if (!can_save) {
            Text(
                text = stringResource(R.string.signature_hint_content),
                color = colors.text_secondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = AsterSpacing.sm),
            )
        }
        AsterActionRow(
            modifier = Modifier.fillMaxWidth(),
            spacing = AsterSpacing.md,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                AsterSecondaryButton(
                    label = stringResource(R.string.cancel),
                    onClick = request_close,
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                AsterButton(
                    label = stringResource(R.string.save),
                    enabled = can_save,
                    is_loading = is_saving,
                    onClick = {
                        if (is_html) {
                            editor_controller.request_html { latest ->
                                commit(latest?.takeIf { it.isNotBlank() } ?: content)
                            }
                        } else {
                            commit(content)
                        }
                    },
                )
            }
        }
        if (initial != null) {
            v_gap(AsterSpacing.md)
            org.astermail.android.design.components.AsterDestructiveButton(
                label = stringResource(R.string.delete_signature),
                onClick = on_delete,
            )
        }
        v_gap(AsterSpacing.xxl)
    }
}

@Composable
private fun dropdown_row(
    label: String,
    selected: Boolean,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = on_click)
            .heightIn(min = 48.dp)
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (selected) colors.accent_blue else colors.text_primary,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Spacer(Modifier.width(AsterSpacing.sm))
            Icon(
                imageVector = TablerIcons.Check,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
