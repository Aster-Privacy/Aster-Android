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

import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import androidx.compose.foundation.text.KeyboardOptions
import androidx.hilt.navigation.compose.hiltViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.settings.ChangePasswordViewModel
import org.astermail.android.settings.host_activity
import org.astermail.android.settings.is_valid_totp_or_backup_code
import org.astermail.android.auth.request_passkey_json
import org.astermail.android.ui.common.app_toast
import androidx.compose.ui.platform.LocalContext

@Composable
fun ChangePasswordScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    view_model: ChangePasswordViewModel = hiltViewModel(),
) {
    org.astermail.android.ui.common.secure_screen()
    val colors = AsterMaterial.colors
    val state by view_model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val password_changed_message = stringResource(R.string.password_changed)
    val passwords_differ = state.confirm_password.isNotEmpty() &&
        state.confirm_password.length >= state.new_password.length &&
        state.confirm_password != state.new_password

    LaunchedEffect(state.success) {
        if (state.success) {
            app_toast.show(password_changed_message)
            on_back()
        }
    }

    detail_scaffold(title = stringResource(R.string.change_password), on_back = on_back) {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            detail_row(
                title = stringResource(R.string.update_your_password),
                subtitle = stringResource(R.string.change_password_description),
            )
        }
        v_gap(AsterSpacing.lg)

        password_field(
            label = stringResource(R.string.current_password),
            value = state.current_password,
            on_change = view_model::set_current,
            visible = state.show_current,
            on_toggle = view_model::toggle_show_current,
            enabled = !state.is_submitting,
            content_type = ContentType.Password,
        )
        v_gap(AsterSpacing.md)
        password_field(
            label = stringResource(R.string.new_password),
            value = state.new_password,
            on_change = view_model::set_new,
            visible = state.show_new,
            on_toggle = view_model::toggle_show_new,
            enabled = !state.is_submitting,
            content_type = ContentType.NewPassword,
            helper_text = stringResource(R.string.onboarding_password_subtitle).trimEnd('.', '。', '।'),
        )
        v_gap(AsterSpacing.md)
        password_field(
            label = stringResource(R.string.confirm_new_password),
            value = state.confirm_password,
            on_change = view_model::set_confirm,
            visible = state.show_confirm,
            on_toggle = view_model::toggle_show_confirm,
            enabled = !state.is_submitting,
            content_type = ContentType.NewPassword,
            error_text = if (passwords_differ) stringResource(R.string.new_password_mismatch) else null,
        )
        if (state.totp_enabled) {
            v_gap(AsterSpacing.md)
            AsterTextField(
                label = stringResource(R.string.totp_code_required_label),
                value = state.totp_code,
                onValueChange = view_model::set_totp_code,
                enabled = !state.is_submitting,
                singleLine = true,
                keyboard_options = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                ),
            )
        }

        state.held?.let { notice ->
            org.astermail.android.guard.GuardHeldBanner(notice)
            v_gap(AsterSpacing.md)
        }
        state.error?.let { err ->
            v_gap(AsterSpacing.md)
            Text(
                text = err,
                color = colors.danger,
                fontSize = 13.sp,
            )
        }

        v_gap(AsterSpacing.lg)
        AsterButton(
            label = if (state.is_submitting) stringResource(R.string.updating) else stringResource(R.string.update_password),
            onClick = {
                val host = context.host_activity() ?: context
                view_model.submit(get_credential = { json -> request_passkey_json(host, json) })
            },
            enabled = !state.is_submitting &&
                state.current_password.isNotBlank() &&
                state.new_password.length >= 12 &&
                state.new_password == state.confirm_password &&
                (!state.totp_enabled || is_valid_totp_or_backup_code(state.totp_code.trim())),
        )
        v_gap(AsterSpacing.lg)
        Text(
            text = stringResource(R.string.password_protection_note),
            color = colors.text_tertiary,
            fontSize = 12.sp,
        )

        state.notice?.let { notice ->
            v_gap(AsterSpacing.lg)
            Text(
                text = notice,
                color = colors.warning,
                fontSize = 13.sp,
            )
            v_gap(AsterSpacing.md)
            AsterSecondaryButton(
                label = stringResource(R.string.done),
                onClick = on_back,
            )
        }

        v_gap(AsterSpacing.xxl)
    }
}

@Composable
private fun password_field(
    label: String,
    value: String,
    on_change: (String) -> Unit,
    visible: Boolean,
    on_toggle: () -> Unit,
    enabled: Boolean,
    content_type: ContentType,
    helper_text: String? = null,
    error_text: String? = null,
) {
    val colors = AsterMaterial.colors
    AsterTextField(
        label = label,
        value = value,
        onValueChange = on_change,
        helper_text = helper_text,
        error_text = error_text,
        enabled = enabled,
        singleLine = true,
        visual_transformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        content_type = content_type,
        keyboard_options = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        trailing_icon = {
            Icon(
                imageVector = if (visible) TablerIcons.EyeOff else TablerIcons.Eye,
                contentDescription = if (visible) stringResource(R.string.hide_password) else stringResource(R.string.show_password),
                tint = colors.text_tertiary,
                modifier = Modifier.clickable(onClick = on_toggle),
            )
        },
    )
}
