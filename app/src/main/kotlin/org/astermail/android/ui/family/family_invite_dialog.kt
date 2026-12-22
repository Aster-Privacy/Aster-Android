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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogDestructiveButton
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterDialogPrimaryButton
import org.astermail.android.design.components.aster_spinner
import org.astermail.android.family.family_invite_prompt
import org.astermail.android.family.family_invite_states
import org.astermail.android.storage.StoredAccount

internal class family_invite_actions(
    val on_dismiss: () -> Unit,
    val on_confirm: () -> Unit,
    val on_retry: () -> Unit,
    val on_sign_in: () -> Unit,
    val on_create_account: () -> Unit,
    val on_use_account: (StoredAccount) -> Unit,
    val on_use_another: () -> Unit,
)

internal fun can_switch_for(state: String): Boolean =
    state == family_invite_states.other_account || state == family_invite_states.not_eligible

@Composable
internal fun family_invite_dialog(
    prompt: family_invite_prompt,
    other_accounts: List<StoredAccount>,
    actions: family_invite_actions,
) {
    var closes by remember { mutableIntStateOf(0) }
    key(closes) {
        AsterDialog(
            on_dismiss = {
                closes += 1
                actions.on_dismiss()
            },
            title = prompt_title(prompt),
            message = prompt_message(prompt),
            body = prompt_body(prompt, other_accounts, actions),
            is_busy = prompt is family_invite_prompt.working,
        ) {
            prompt_buttons(prompt, actions)
        }
    }
}

@Composable
private fun prompt_title(prompt: family_invite_prompt): String = when (prompt) {
    family_invite_prompt.checking -> stringResource(R.string.family_invite_checking)
    is family_invite_prompt.confirm -> stringResource(R.string.family_invite_confirm_title)
    is family_invite_prompt.confirm_decline -> stringResource(R.string.family_invite_decline_title)
    is family_invite_prompt.working -> stringResource(working_text(prompt.step))
    is family_invite_prompt.joined -> stringResource(R.string.family_invite_joined_title)
    is family_invite_prompt.blocked -> stringResource(blocked_title(prompt.invitation.state))
    is family_invite_prompt.retry -> stringResource(R.string.family_invite_failed_title)
    is family_invite_prompt.sign_in_needed -> invite_headline(prompt.preview?.inviter_name)
}

@Composable
private fun prompt_message(prompt: family_invite_prompt): String? = when (prompt) {
    family_invite_prompt.checking, is family_invite_prompt.working -> null
    is family_invite_prompt.confirm -> invite_headline(prompt.invitation.owner_name)
    is family_invite_prompt.confirm_decline -> stringResource(R.string.family_invite_decline_message)
    is family_invite_prompt.joined -> prompt.invitation?.owner_name?.takeIf { it.isNotBlank() }
        ?.let { stringResource(R.string.family_invite_joined_message, it) }
        ?: stringResource(R.string.family_invite_joined_message_unknown)
    is family_invite_prompt.blocked -> blocked_text(prompt.invitation)
    is family_invite_prompt.retry -> stringResource(failure_text(prompt.failure))
    is family_invite_prompt.sign_in_needed -> stringResource(R.string.family_invite_sign_in_message)
}

@Composable
private fun prompt_body(
    prompt: family_invite_prompt,
    other_accounts: List<StoredAccount>,
    actions: family_invite_actions,
): (@Composable () -> Unit)? = when (prompt) {
    family_invite_prompt.checking, is family_invite_prompt.working -> {
        {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                aster_spinner(
                    modifier = Modifier.size(24.dp),
                    color = AsterMaterial.colors.accent_blue,
                    stroke_width = 2.dp,
                )
            }
        }
    }
    is family_invite_prompt.confirm -> {
        {
            text_lines(
                listOfNotNull(
                    invite_plan_line(prompt.invitation.plan_name, prompt.invitation.allocated_storage_bytes),
                    prompt.invitation.account_address.takeIf { it.isNotBlank() }
                        ?.let { stringResource(R.string.family_invite_confirm_account, it) },
                ) + confirm_reasons(prompt.invitation),
            )
        }
    }
    is family_invite_prompt.joined -> if (prompt.invitation?.require_two_factor == true) {
        { text_lines(listOf(stringResource(R.string.family_invite_two_factor))) }
    } else {
        null
    }
    is family_invite_prompt.blocked -> if (can_switch_for(prompt.invitation.state) && other_accounts.isNotEmpty()) {
        { account_choices(other_accounts, actions.on_use_account) }
    } else {
        null
    }
    is family_invite_prompt.sign_in_needed -> prompt.preview?.let { preview ->
        {
            text_lines(
                listOfNotNull(
                    invite_plan_line(preview.plan_name, preview.allocated_storage_bytes),
                    if (preview.require_2fa) stringResource(R.string.family_invite_two_factor) else null,
                ),
            )
        }
    }
    else -> null
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.prompt_buttons(
    prompt: family_invite_prompt,
    actions: family_invite_actions,
) {
    when (prompt) {
        family_invite_prompt.checking ->
            AsterDialogOutlineButton(label = stringResource(R.string.cancel), onClick = actions.on_dismiss)
        is family_invite_prompt.working -> Unit
        is family_invite_prompt.confirm -> {
            AsterDialogOutlineButton(label = stringResource(R.string.cancel), onClick = actions.on_dismiss)
            AsterDialogPrimaryButton(label = stringResource(R.string.family_invite_join), onClick = actions.on_confirm)
        }
        is family_invite_prompt.confirm_decline -> {
            AsterDialogOutlineButton(label = stringResource(R.string.cancel), onClick = actions.on_dismiss)
            AsterDialogDestructiveButton(
                label = stringResource(R.string.family_invite_decline),
                onClick = actions.on_confirm,
            )
        }
        is family_invite_prompt.joined ->
            AsterDialogPrimaryButton(label = stringResource(R.string.done), onClick = actions.on_dismiss)
        is family_invite_prompt.blocked -> {
            if (can_switch_for(prompt.invitation.state)) {
                AsterDialogOutlineButton(label = stringResource(R.string.close), onClick = actions.on_dismiss)
                AsterDialogPrimaryButton(
                    label = stringResource(R.string.family_invite_use_another),
                    onClick = actions.on_use_another,
                )
            } else {
                AsterDialogPrimaryButton(label = stringResource(R.string.close), onClick = actions.on_dismiss)
            }
        }
        is family_invite_prompt.retry -> {
            AsterDialogOutlineButton(label = stringResource(R.string.family_invite_not_now), onClick = actions.on_dismiss)
            AsterDialogPrimaryButton(label = stringResource(R.string.retry), onClick = actions.on_retry)
        }
        is family_invite_prompt.sign_in_needed -> {
            AsterDialogOutlineButton(label = stringResource(R.string.create_account), onClick = actions.on_create_account)
            AsterDialogPrimaryButton(label = stringResource(R.string.sign_in), onClick = actions.on_sign_in)
        }
    }
}

@Composable
private fun text_lines(lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        lines.forEach { line ->
            Text(
                text = line,
                color = AsterMaterial.colors.text_primary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun account_choices(accounts: List<StoredAccount>, on_use_account: (StoredAccount) -> Unit) {
    val colors = AsterMaterial.colors
    Column {
        accounts.forEach { account ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AsterShapes.island)
                    .clickable(role = Role.Button) { on_use_account(account) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                account.display_name?.takeIf { it.isNotBlank() }?.let { name ->
                    Text(
                        text = name,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = account.email,
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
