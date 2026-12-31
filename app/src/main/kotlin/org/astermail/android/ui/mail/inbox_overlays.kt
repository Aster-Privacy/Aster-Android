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

package org.astermail.android.ui.mail

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterMotionSpec
import org.astermail.android.design.aster_fade_in
import org.astermail.android.design.aster_fade_out
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.mail.MailViewModel

internal fun scope_folder_total(
    folder: String,
    stats: org.astermail.android.api.mail.MailUserStatsResponse?,
    listed_total: Int,
    supports_scope: Boolean,
): Int = when (folder) {
    "inbox" -> stats?.inbox ?: 0
    "sent" -> stats?.let { it.sent_not_moved ?: it.sent } ?: 0
    "drafts" -> stats?.drafts ?: 0
    "starred" -> stats?.starred ?: 0
    "archive" -> stats?.archived ?: 0
    "scheduled" -> stats?.scheduled ?: 0
    "spam" -> stats?.spam ?: 0
    "trash" -> stats?.trash ?: 0
    else -> if (supports_scope) listed_total else 0
}

@Composable
internal fun BoxScope.inbox_bottom_chrome(
    select_mode: Boolean,
    select_bar: @Composable () -> Unit,
    fab: @Composable () -> Unit,
) {
    val reduce_motion = aster_reduce_motion()
    androidx.compose.animation.AnimatedVisibility(
        visible = select_mode,
        enter = if (reduce_motion) {
            aster_fade_in(true)
        } else {
            androidx.compose.animation.slideInVertically(
                initialOffsetY = { it },
                animationSpec = tween(AsterMotionSpec.fade_enter_ms, easing = AsterEasing.emphasized_decelerate),
            ) + aster_fade_in()
        },
        exit = if (reduce_motion) {
            aster_fade_out(true)
        } else {
            androidx.compose.animation.slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(AsterMotionSpec.icon_ms, easing = AsterEasing.emphasized_accelerate),
            ) + aster_fade_out()
        },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        select_bar()
    }

    androidx.compose.animation.AnimatedVisibility(
        visible = !select_mode,
        enter = if (reduce_motion) {
            aster_fade_in(true)
        } else {
            androidx.compose.animation.slideInHorizontally(
                animationSpec = tween(AsterMotionSpec.fade_enter_ms, easing = AsterEasing.emphasized_decelerate),
                initialOffsetX = { it },
            ) + aster_fade_in()
        },
        exit = if (reduce_motion) {
            aster_fade_out(true)
        } else {
            androidx.compose.animation.slideOutHorizontally(
                animationSpec = tween(AsterMotionSpec.icon_ms, easing = AsterEasing.emphasized_accelerate),
                targetOffsetX = { it },
            ) + aster_fade_out()
        },
        modifier = Modifier.align(Alignment.BottomEnd),
    ) {
        fab()
    }
}

@Composable
internal fun inbox_scheduled_sheet(
    item: org.astermail.android.mail.InboxItem,
    mail_vm: MailViewModel,
    on_close: () -> Unit,
    show_message_details: Boolean = true,
    on_leave: () -> Unit = {},
) {
    val picker_context = LocalContext.current
    val picker_theme = org.astermail.android.ui.common.picker_theme_res()
    var confirm_delete by remember(item.id) { mutableStateOf(false) }
    if (confirm_delete) {
        inbox_delete_permanent_dialog(
            is_scope = false,
            selection_count = 1,
            on_dismiss = {
                confirm_delete = false
                on_close()
            },
            on_confirm = {
                on_close()
                on_leave()
                mail_vm.delete_scheduled(item.id)
            },
        )
        return
    }
    scheduled_actions_sheet(
        item = item,
        on_close = on_close,
        on_send_now = {
            on_close()
            on_leave()
            mail_vm.send_scheduled_now(item.id)
        },
        on_reschedule = {
            on_close()
            show_reschedule_picker(
                context = picker_context,
                theme_res = picker_theme,
                initial_iso = item.timestamp,
                on_picked = { iso -> mail_vm.reschedule_scheduled(item.id, iso) },
                on_cancel = {},
                on_invalid = {
                    org.astermail.android.ui.common.app_toast.show(picker_context.getString(R.string.schedule_time_in_past).toString())
                },
                on_too_far_ahead = {
                    org.astermail.android.ui.common.app_toast.show(picker_context.getString(R.string.scheduled_too_far_ahead).toString())
                },
            )
        },
        on_delete = { confirm_delete = true },
        show_message_details = show_message_details,
    )
}

@Composable
internal fun inbox_folder_picker_sheet(
    labels: List<org.astermail.android.api.labels.LabelItem>,
    on_close: () -> Unit,
    on_pick: (label_token: String, display: String) -> Unit,
    on_move_to_inbox: (() -> Unit)? = null,
    system_targets: List<String> = emptyList(),
    on_system_target: (String) -> Unit = {},
) {
    val unnamed_folder_label = stringResource(R.string.unnamed_folder)
    val folder_decrypt_failed_label = stringResource(R.string.folder_decrypt_failed)
    val folder_nodes = org.astermail.android.folders.flatten_folder_tree(labels)
    val folder_items = folder_nodes
        .map { node ->
            val label = node.label
            val readable = org.astermail.android.labels.readable_label_name(label)
            label.copy(encrypted_name = readable ?: folder_decrypt_failed_label)
        }
    label_picker_sheet(
        title = stringResource(R.string.move_to_folder),
        empty_message = stringResource(R.string.no_folders_yet_create),
        items = folder_items,
        depths = folder_nodes.associate { it.label.label_token to it.depth },
        on_close = on_close,
        on_pick = { picked ->
            val display = picked.encrypted_name?.takeIf { it.isNotBlank() }
                ?: unnamed_folder_label
            on_pick(picked.label_token, display)
        },
        on_move_to_inbox = on_move_to_inbox,
        system_targets = system_targets,
        on_system_target = on_system_target,
    )
}

internal fun confirm_action_label(action: String): Int = when (action) {
    "archive" -> R.string.swipe_archive
    "spam" -> R.string.report_spam
    "delete_permanent" -> R.string.swipe_delete_forever
    else -> R.string.swipe_delete
}

internal fun confirm_action_style(action: String): org.astermail.android.design.components.DialogConfirmStyle =
    if (action == "archive") {
        org.astermail.android.design.components.DialogConfirmStyle.primary
    } else {
        org.astermail.android.design.components.DialogConfirmStyle.destructive
    }

@Composable
internal fun inbox_delete_permanent_dialog(
    is_scope: Boolean,
    selection_count: Int,
    on_dismiss: () -> Unit,
    on_confirm: () -> Unit,
) {
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.confirm_delete_permanent_title),
        message = if (is_scope) {
            stringResource(R.string.empty_trash_confirm)
        } else {
            stringResource(
                R.string.confirm_delete_permanent_message_count,
                pluralStringResource(
                    R.plurals.common_messages_count,
                    selection_count,
                    selection_count,
                ),
            )
        },
        confirm_label = stringResource(R.string.swipe_delete_forever),
        cancel_label = stringResource(R.string.cancel),
        confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
        on_confirm = on_confirm,
    )
}

@Composable
internal fun inbox_delete_old_dialog(
    thread_count: Int,
    on_dismiss: () -> Unit,
    on_confirm: () -> Unit,
) {
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.delete_emails_older_than_30_days),
        message = pluralStringResource(
            R.plurals.quick_action_delete_old_confirm,
            thread_count,
            thread_count,
        ),
        confirm_label = stringResource(R.string.delete),
        cancel_label = stringResource(R.string.cancel),
        confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
        on_confirm = on_confirm,
    )
}

@Composable
internal fun inbox_discard_drafts_dialog(
    selection_count: Int,
    on_dismiss: () -> Unit,
    on_confirm: () -> Unit,
) {
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = pluralStringResource(
            R.plurals.discard_drafts_confirm_title,
            selection_count,
            selection_count,
        ),
        message = stringResource(R.string.discard_drafts_confirm_message),
        confirm_label = stringResource(R.string.discard),
        cancel_label = stringResource(R.string.cancel),
        confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
        on_confirm = on_confirm,
    )
}

@Composable
internal fun inbox_empty_folder_dialog(
    action: empty_folder_action,
    on_dismiss: () -> Unit,
    on_confirm: () -> Unit,
) {
    org.astermail.android.design.components.AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = stringResource(action.label),
        message = stringResource(action.confirm_message),
        confirm_label = stringResource(R.string.delete_all),
        cancel_label = stringResource(R.string.cancel),
        confirm_style = org.astermail.android.design.components.DialogConfirmStyle.destructive,
        on_confirm = on_confirm,
    )
}
