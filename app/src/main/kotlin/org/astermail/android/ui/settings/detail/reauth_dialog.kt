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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.auth.SecurityKeyUiState
import org.astermail.android.auth.open_nfc_settings
import org.astermail.android.auth.security_key_min_pin_length
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.DialogConfirmStyle
import org.astermail.android.settings.KeySessionRunner
import org.astermail.android.settings.ReauthPrompt
import org.astermail.android.settings.host_activity
import org.astermail.android.ui.auth.security_key_max_pin_input
import org.astermail.android.ui.auth.security_key_status
import org.astermail.android.util.ascii_digits
import org.astermail.android.util.latest_code_input

private const val authenticator_code_length = 6
private const val max_reauth_code_length = 14

class ReauthSubmission(
    val password: String,
    val totp_code: String?,
    val use_key: Boolean,
    val key_session: KeySessionRunner?,
)

@Composable
fun reauth_dialog(
    title: String,
    message: String,
    confirm_label: String,
    prompt: ReauthPrompt,
    on_dismiss: () -> Unit,
    on_retry_keys: () -> Unit,
    on_confirm: (ReauthSubmission) -> Unit,
    confirm_style: DialogConfirmStyle = DialogConfirmStyle.primary,
    authenticator_codes_only: Boolean = false,
    key_reader: ReauthKeyReader = remember_reauth_key_reader(),
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val key_state by key_reader.state.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var prefers_key by remember { mutableStateOf(false) }
    var error_cleared by remember { mutableStateOf(false) }
    val can_choose_key = prompt.needs_code && prompt.key_available
    val key_choice_failed = prompt.needs_code && !prompt.key_available && prompt.keys_load_failed
    val use_key = can_choose_key && prefers_key
    val asks_code = prompt.needs_code && !use_key
    val key_active = key_state != SecurityKeyUiState.Idle
    val needs_pin = key_state is SecurityKeyUiState.NeedPin
    val code_ready = if (authenticator_codes_only) code.length == authenticator_code_length else code.isNotBlank()
    val submit_pin: () -> Unit = {
        if (pin.length >= security_key_min_pin_length) {
            key_reader.submit_pin(pin.toCharArray())
            pin = ""
        }
    }

    LaunchedEffect(key_state) {
        if (key_state !is SecurityKeyUiState.NeedPin) pin = ""
    }
    LaunchedEffect(prompt.busy) {
        if (prompt.busy) {
            error_cleared = false
        } else if (authenticator_codes_only && prompt.error != null) {
            code = ""
        }
    }

    AsterAlertDialog(
        on_dismiss = on_dismiss,
        title = title,
        message = message,
        confirm_label = if (needs_pin) stringResource(R.string.action_continue) else confirm_label,
        cancel_label = stringResource(R.string.cancel),
        confirm_style = if (needs_pin) DialogConfirmStyle.primary else confirm_style,
        confirm_enabled = if (needs_pin) {
            pin.length >= security_key_min_pin_length
        } else {
            password.isNotBlank() && (!asks_code || code_ready) && !prompt.busy
        },
        is_busy = prompt.busy && !needs_pin,
        dismiss_on_confirm = false,
        on_cancel = key_reader.cancel.takeIf { key_active },
        on_confirm = {
            if (needs_pin) {
                submit_pin()
            } else {
                on_confirm(
                    ReauthSubmission(
                        password = password,
                        totp_code = code.trim().takeIf { asks_code && it.isNotEmpty() },
                        use_key = use_key,
                        key_session = key_reader.run,
                    ),
                )
            }
        },
        extra_content = {
            Column {
                if (key_active) {
                    security_key_status(
                        state = key_state,
                        pin = pin,
                        on_pin_change = { value -> pin = value.take(security_key_max_pin_input) },
                        on_submit_pin = submit_pin,
                        on_open_nfc_settings = { open_nfc_settings(context.host_activity() ?: context) },
                    )
                    return@Column
                }
                prompt.error?.takeIf { !error_cleared }?.let {
                    Text(
                        text = it,
                        color = colors.danger,
                        fontSize = 13.sp,
                        modifier = Modifier.testTag("reauth_error"),
                    )
                    Spacer(Modifier.height(AsterSpacing.md))
                }
                AsterTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    placeholder = stringResource(R.string.enter_your_password),
                    visual_transformation = PasswordVisualTransformation(),
                    content_type = ContentType.Password,
                    keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("reauth_password"),
                )
                if (asks_code) {
                    Spacer(Modifier.height(AsterSpacing.md))
                    AsterTextField(
                        value = code,
                        onValueChange = { value ->
                            code = if (authenticator_codes_only) {
                                latest_code_input(ascii_digits(value), authenticator_code_length)
                            } else {
                                value.filter { it.isLetterOrDigit() || it == '-' }.take(max_reauth_code_length)
                            }
                        },
                        singleLine = true,
                        label = stringResource(R.string.authenticator_code),
                        placeholder = stringResource(R.string.code_placeholder),
                        keyboard_options = KeyboardOptions(
                            keyboardType = if (authenticator_codes_only) KeyboardType.NumberPassword else KeyboardType.Ascii,
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("reauth_code"),
                    )
                }
                if (key_choice_failed) {
                    Spacer(Modifier.height(AsterSpacing.xs))
                    keys_load_failed_row(enabled = !prompt.busy, on_retry = on_retry_keys)
                }
                if (can_choose_key) {
                    Spacer(Modifier.height(AsterSpacing.xs))
                    AsterGhostButton(
                        label = stringResource(
                            if (use_key) R.string.totp_use_authenticator else R.string.totp_use_security_key,
                        ),
                        onClick = {
                            prefers_key = !prefers_key
                            code = ""
                            error_cleared = true
                        },
                        enabled = !prompt.busy,
                        modifier = Modifier.fillMaxWidth().testTag("reauth_method_switch"),
                    )
                }
            }
        },
    )
}

@Composable
private fun keys_load_failed_row(enabled: Boolean, on_retry: () -> Unit) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier.fillMaxWidth().testTag("reauth_keys_failed"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.passkeys_security_keys),
                color = colors.text_primary,
                fontSize = 14.sp,
            )
            Text(
                text = stringResource(R.string.failed_to_load),
                color = colors.text_muted,
                fontSize = 13.sp,
            )
        }
        AsterGhostButton(
            label = stringResource(R.string.retry),
            onClick = on_retry,
            enabled = enabled,
            modifier = Modifier.testTag("reauth_keys_retry"),
        )
    }
}
