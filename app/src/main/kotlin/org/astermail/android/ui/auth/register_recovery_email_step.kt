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

package org.astermail.android.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField

private const val verification_check_ms = 5_000L
private const val resend_wait_seconds = 60

internal fun can_skip_recovery_email(required: Boolean): Boolean = !required

@Composable
fun RegisterRecoveryEmailStep(
    state: RegisterFlowState,
    error_message: String?,
    is_saving: Boolean,
    check_verified: suspend () -> Boolean,
    on_resend: suspend (String) -> Boolean,
    on_edit: () -> Unit,
    on_continue: () -> Unit,
    on_done: () -> Unit,
) {
    val sent_to = state.saved_recovery_email.value
    val can_skip = can_skip_recovery_email(state.recovery_email_required.value)

    if (sent_to.isNotEmpty()) {
        recovery_email_sent(
            address = sent_to,
            can_skip = can_skip,
            check_verified = check_verified,
            on_resend = on_resend,
            on_change = { state.saved_recovery_email.value = "" },
            on_done = on_done,
        )
        return
    }

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.password_recovery_email_title),
            subtitle = stringResource(R.string.recovery_email_step_desc),
        )

        if (!can_skip) {
            onboarding_note(
                icon = Icons.Filled.Info,
                text = stringResource(R.string.register_recovery_required),
            )
            Spacer(Modifier.height(AsterSpacing.lg))
        }

        AsterTextField(
            value = state.recovery_email.value,
            onValueChange = {
                on_edit()
                state.recovery_email.value = it
            },
            label = stringResource(R.string.recovery_email),
            placeholder = stringResource(R.string.recovery_email_placeholder),
            error_text = error_message,
            enabled = !is_saving,
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Done,
            ),
            keyboard_actions = KeyboardActions(
                onDone = {
                    if (state.recovery_email.value.isNotBlank() && !is_saving) on_continue()
                },
            ),
        )

        Spacer(Modifier.height(AsterSpacing.xl))

        AsterButton(
            label = stringResource(R.string.continue_action),
            onClick = on_continue,
            enabled = state.recovery_email.value.isNotBlank() && !is_saving,
            is_loading = is_saving,
        )

        if (can_skip) {
            Spacer(Modifier.height(AsterSpacing.sm))
            onboarding_text_link(
                label = stringResource(R.string.skip_for_now),
                on_click = on_done,
                enabled = !is_saving,
            )
        }
    }
}

@Composable
private fun recovery_email_sent(
    address: String,
    can_skip: Boolean,
    check_verified: suspend () -> Boolean,
    on_resend: suspend (String) -> Boolean,
    on_change: () -> Unit,
    on_done: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(on_done)
    var wait_seconds by remember { mutableIntStateOf(resend_wait_seconds) }
    var is_resending by remember { mutableStateOf(false) }
    val sent_message = stringResource(R.string.recovery_email_resent)
    val failed_message = stringResource(R.string.error_send_recovery)

    LaunchedEffect(address) {
        while (!check_verified()) delay(verification_check_ms)
        done()
    }
    LaunchedEffect(wait_seconds) {
        if (wait_seconds > 0) {
            delay(1_000L)
            wait_seconds -= 1
        }
    }

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.register_recovery_sent_title),
            subtitle = stringResource(R.string.register_recovery_sent_desc, address),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            org.astermail.android.design.components.aster_spinner(
                color = colors.text_tertiary,
                modifier = Modifier.size(16.dp),
                stroke_width = 2.dp,
            )
            Text(
                text = stringResource(R.string.register_recovery_waiting),
                color = colors.text_secondary,
                fontSize = 14.sp,
            )
        }

        Spacer(Modifier.height(AsterSpacing.md))
        Text(
            text = stringResource(R.string.register_recovery_check_spam),
            color = colors.text_tertiary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(AsterSpacing.xl))

        AsterSecondaryButton(
            label = if (wait_seconds > 0) {
                stringResource(R.string.resend_reset_link_in, wait_seconds)
            } else {
                stringResource(R.string.resend_verification_email)
            },
            onClick = {
                is_resending = true
                scope.launch {
                    val was_sent = on_resend(address)
                    is_resending = false
                    if (was_sent) wait_seconds = resend_wait_seconds
                    org.astermail.android.ui.common.app_toast.show(if (was_sent) sent_message else failed_message)
                }
            },
            enabled = wait_seconds == 0 && !is_resending,
            is_loading = is_resending,
        )
        Spacer(Modifier.height(AsterSpacing.sm))
        AsterSecondaryButton(
            label = stringResource(R.string.register_recovery_change),
            onClick = on_change,
        )
        if (can_skip) {
            Spacer(Modifier.height(AsterSpacing.sm))
            onboarding_text_link(label = stringResource(R.string.skip_for_now), on_click = on_done)
        }
    }
}
