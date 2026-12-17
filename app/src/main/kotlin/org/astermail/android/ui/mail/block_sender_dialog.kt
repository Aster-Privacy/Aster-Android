//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.mail

import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.DialogConfirmStyle
import org.astermail.android.mail.MailViewModel
import org.astermail.android.settings.BlockMode
import org.astermail.android.settings.NormalizedSender
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.normalize_block_sender
import org.astermail.android.ui.settings.detail.choice_option_row

data class BlockSenderChoice(
    val mode: BlockMode,
    val move_to_trash: Boolean,
    val report_spam: Boolean,
)

@Composable
fun block_sender_dialog(
    target: NormalizedSender,
    default_mode: BlockMode,
    existing_count: Int?,
    on_dismiss: () -> Unit,
    on_confirm: (BlockSenderChoice) -> Unit,
) {
    var chosen_mode by rememberSaveable(target.value) { mutableStateOf<BlockMode?>(null) }
    val mode = chosen_mode ?: default_mode
    var move_to_trash by rememberSaveable(target.value) { mutableStateOf(true) }
    var report_spam by rememberSaveable(target.value) { mutableStateOf(false) }
    AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.block_sender_title_named, target.value),
        confirm_label = stringResource(R.string.block),
        cancel_label = stringResource(R.string.cancel),
        confirm_style = DialogConfirmStyle.destructive,
        on_confirm = { on_confirm(BlockSenderChoice(mode, move_to_trash, report_spam)) },
        extra_content = {
            Column(modifier = Modifier.fillMaxWidth()) {
                choice_option_row(
                    label = stringResource(R.string.block_mode_block_title),
                    subtitle = stringResource(R.string.block_mode_block_body),
                    selected = mode == BlockMode.block,
                    test_tag = "block_mode_block",
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(org.astermail.android.design.AsterRadius.item),
                    bordered = true,
                    on_click = { chosen_mode = BlockMode.block },
                )
                Spacer(Modifier.height(8.dp))
                choice_option_row(
                    label = stringResource(R.string.block_mode_spam_title),
                    subtitle = stringResource(R.string.block_mode_spam_body),
                    selected = mode == BlockMode.spam,
                    test_tag = "block_mode_spam",
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(org.astermail.android.design.AsterRadius.item),
                    bordered = true,
                    on_click = { chosen_mode = BlockMode.spam },
                )
                Spacer(Modifier.height(8.dp))
                block_dialog_checkbox(
                    label = if (existing_count != null && existing_count > 0) {
                        pluralStringResource(R.plurals.block_move_existing_count, existing_count, existing_count)
                    } else {
                        stringResource(R.string.block_move_existing)
                    },
                    helper = stringResource(R.string.block_move_existing_helper),
                    checked = move_to_trash,
                    test_tag = "block_move_existing",
                    on_change = { move_to_trash = it },
                )
                block_dialog_checkbox(
                    label = stringResource(R.string.block_report_spam),
                    helper = null,
                    checked = report_spam,
                    test_tag = "block_report_spam",
                    on_change = { report_spam = it },
                )
            }
        },
    )
}

@Composable
private fun block_dialog_checkbox(
    label: String,
    helper: String?,
    checked: Boolean,
    test_tag: String,
    on_change: (Boolean) -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(org.astermail.android.design.AsterRadius.item))
            .toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = on_change)
            .testTag(test_tag)
            .padding(horizontal = org.astermail.android.design.AsterSpacing.lg, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                modifier = Modifier.padding(top = 1.dp).size(20.dp),
                colors = CheckboxDefaults.colors(
                    checkedColor = colors.accent_blue,
                    uncheckedColor = colors.text_secondary,
                ),
            )
        }
        Spacer(Modifier.width(org.astermail.android.design.AsterSpacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = colors.text_primary, fontSize = 14.sp)
            if (helper != null) {
                Text(
                    text = helper,
                    color = colors.text_secondary,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
fun block_sender_flow(
    raw_sender: String,
    settings_vm: SettingsViewModel,
    mail_vm: MailViewModel?,
    on_dismiss: () -> Unit,
    on_result: (Boolean, NormalizedSender) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val target = remember(raw_sender) { normalize_block_sender(raw_sender) }
    if (target == null) {
        LaunchedEffect(raw_sender) {
            on_dismiss()
            org.astermail.android.ui.common.app_toast.show(context.getString(R.string.failed_block_sender))
        }
        return
    }
    val settings_state by settings_vm.state.collectAsState()
    LaunchedEffect(Unit) { settings_vm.load_blocked_sender_preferences() }
    var existing_count by remember(target.value) { mutableStateOf<Int?>(null) }
    LaunchedEffect(target.value, mail_vm) {
        existing_count = mail_vm?.find_blocked_sender_messages(target)?.ids?.size
    }
    block_sender_dialog(
        target = target,
        default_mode = settings_state.blocked_senders_default_mode,
        existing_count = existing_count,
        on_dismiss = on_dismiss,
        on_confirm = { choice ->
            on_dismiss()
            settings_vm.block_sender(target.value, choice.mode) { ok ->
                if (ok) mail_vm?.apply_block_follow_up(target, choice.move_to_trash, choice.report_spam)
                on_result(ok, target)
            }
        },
    )
}
