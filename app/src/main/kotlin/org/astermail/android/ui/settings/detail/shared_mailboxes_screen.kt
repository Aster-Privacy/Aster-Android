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

package org.astermail.android.ui.settings.detail

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.*
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.api.family.SharedMailboxInfo
import org.astermail.android.auth.AuthUiState
import org.astermail.android.auth.AuthViewModel
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.shared_mailbox.SharedGrantReview
import org.astermail.android.shared_mailbox.SharedMailboxBlock
import org.astermail.android.shared_mailbox.SharedMailboxOpenFailure
import org.astermail.android.shared_mailbox.SharedMailboxesViewModel
import org.astermail.android.shared_mailbox.shared_mailbox_address
import org.astermail.android.shared_mailbox.shared_mailbox_block

@Composable
fun SharedMailboxesScreen(
    on_back: () -> Unit,
    on_signed_in: () -> Unit,
) {
    val vm: SharedMailboxesViewModel = hiltViewModel()
    val auth_vm: AuthViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val auth_state by auth_vm.ui_state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val busy = auth_state is AuthUiState.Loading || state.opening

    state.review?.let { review ->
        key(review) { shared_grant_dialog(review) }
    }

    LaunchedEffect(auth_state) {
        if (auth_state is AuthUiState.Success) {
            auth_vm.reset_state()
            on_signed_in()
        }
    }

    detail_scaffold(
        title = stringResource(R.string.shared_mailboxes),
        on_back = on_back,
        on_refresh = { vm.load() },
    ) {
        val sign_in_error = (auth_state as? AuthUiState.Error)?.message
        when {
            state.is_loading && state.mailboxes.isEmpty() -> {
                skeleton_card_list(rows = 2, leading_circle = true, trailing_width = 72.dp)
            }
            state.load_failed && state.mailboxes.isEmpty() -> {
                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    detail_row(title = stringResource(R.string.shared_mailboxes_load_failed))
                }
                v_gap(AsterSpacing.md)
                AsterButton(label = stringResource(R.string.retry), onClick = { vm.load() })
            }
            state.mailboxes.isEmpty() -> {
                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    detail_row(
                        title = stringResource(R.string.shared_mailboxes_empty_title),
                        subtitle = stringResource(R.string.shared_mailboxes_empty_body),
                        subtitle_min_lines = 2,
                    )
                }
            }
            else -> {
                section_label(stringResource(R.string.shared_mailboxes_intro))
                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    state.mailboxes.forEach { info ->
                        shared_mailbox_row(
                            info = info,
                            busy = busy,
                            on_open = {
                                vm.clear_open_failure()
                                auth_vm.reset_state()
                                scope.launch {
                                    vm.open(info) { email, secret ->
                                        auth_vm.submit_login(email, secret)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        val failure_text = state.open_failure?.let { stringResource(shared_mailbox_open_failure_res(it)) }
            ?: sign_in_error
        if (failure_text != null) {
            v_gap(AsterSpacing.md)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                detail_row(title = failure_text, subtitle_min_lines = 1)
            }
        }
    }
}

@Composable
private fun shared_grant_dialog(review: SharedGrantReview) {
    val changed = review.previous != null
    val title = if (changed) R.string.shared_granter_changed_title else R.string.shared_granter_prompt_title
    val prompt = if (changed) R.string.shared_granter_changed_message else R.string.shared_granter_prompt_message
    val accept = if (changed) R.string.shared_granter_changed_accept else R.string.shared_granter_prompt_accept
    val message = stringResource(prompt, review.granter, review.mailbox)
    val details = if (review.previous == null) {
        listOf(
            stringResource(R.string.shared_granter_prompt_fingerprint, review.granter),
            review.fingerprint.chunked(4).joinToString(" "),
            stringResource(R.string.shared_granter_prompt_scope),
        )
    } else {
        listOf(
            stringResource(R.string.shared_granter_previous_fingerprint),
            review.previous.chunked(4).joinToString(" "),
            stringResource(R.string.shared_granter_new_fingerprint),
            review.fingerprint.chunked(4).joinToString(" "),
        )
    }
    AsterAlertDialog(
        title = stringResource(title),
        message = (listOf(message) + details).joinToString("\n\n"),
        confirm_label = stringResource(accept),
        cancel_label = stringResource(R.string.shared_granter_prompt_decline),
        on_confirm = { review.respond(true) },
        on_dismiss = { review.respond(false) },
    )
}

@Composable
private fun shared_mailbox_row(
    info: SharedMailboxInfo,
    busy: Boolean,
    on_open: () -> Unit,
) {
    val block = shared_mailbox_block(info)
    detail_row(
        title = shared_mailbox_address(info),
        subtitle = block?.let { stringResource(shared_mailbox_block_res(it)) },
        subtitle_min_lines = 1,
        icon = TablerIcons.Mail,
        muted = block != null,
        on_click = if (block == null && !busy) on_open else null,
    )
}

private fun shared_mailbox_block_res(block: SharedMailboxBlock): Int = when (block) {
    SharedMailboxBlock.NEEDS_ROTATION -> R.string.shared_mailboxes_needs_rotation
    SharedMailboxBlock.NOT_ACTIVE -> R.string.shared_mailboxes_not_active
    SharedMailboxBlock.NO_GRANT -> R.string.shared_mailboxes_no_grant
}

private fun shared_mailbox_open_failure_res(failure: SharedMailboxOpenFailure): Int = when (failure) {
    SharedMailboxOpenFailure.UNREADABLE -> R.string.shared_mailboxes_grant_unreadable
    SharedMailboxOpenFailure.WRONG_MAILBOX -> R.string.shared_mailboxes_grant_wrong
    SharedMailboxOpenFailure.KEYS_LOCKED -> R.string.shared_mailboxes_keys_locked
}
