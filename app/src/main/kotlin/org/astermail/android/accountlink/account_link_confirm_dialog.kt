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

package org.astermail.android.accountlink

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.auth.request_passkey_json
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.settings.host_activity
import org.astermail.android.ui.settings.detail.reauth_dialog

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun account_link_confirm_dialog(
    request_id: String,
    on_done: () -> Unit,
    vm: AccountLinkViewModel = hiltViewModel(key = "account_link_$request_id"),
) {
    val prompt = remember(request_id) { AccountLinkApprovals.shared.prompt_for(request_id) }
    if (prompt == null) {
        LaunchedEffect(request_id) { on_done() }
        return
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = AsterMaterial.colors
    LaunchedEffect(state.finished) {
        if (!state.finished) return@LaunchedEffect
        on_done()
        if (state.return_to_caller) (context as? Activity)?.moveTaskToBack(true)
    }
    if (state.finished) return
    state.reauth?.let { reauth ->
        reauth_dialog(
            title = stringResource(R.string.confirm_its_you),
            message = stringResource(R.string.account_link_confirm_message, prompt.caller_label, prompt.account_email),
            confirm_label = stringResource(R.string.confirm),
            prompt = reauth,
            on_dismiss = { vm.decline(request_id) },
            on_confirm = { password, code ->
                vm.confirm_reauth(request_id, password, code) { json ->
                    request_passkey_json(context.host_activity() ?: context, json)
                }
            },
        )
        return
    }
    AsterDialog(
        on_dismiss = { vm.decline(request_id) },
        title = stringResource(R.string.account_link_confirm_title),
        message = stringResource(R.string.account_link_confirm_message, prompt.caller_label, prompt.account_email),
        footer = {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            ) {
                TextButton(
                    modifier = Modifier.testTag("account_link_cancel"),
                    enabled = !state.linking,
                    onClick = { vm.decline(request_id) },
                ) {
                    Text(
                        text = stringResource(R.string.cancel),
                        color = if (state.linking) colors.text_muted else colors.text_secondary,
                        fontSize = 14.sp,
                    )
                }
                TextButton(
                    modifier = Modifier.testTag("account_link_confirm"),
                    enabled = !state.linking,
                    onClick = { vm.confirm(request_id) },
                ) {
                    Text(
                        text = stringResource(R.string.confirm),
                        color = if (state.linking) colors.text_muted else colors.accent_blue,
                        fontSize = 14.sp,
                    )
                }
            }
        },
    )
}
