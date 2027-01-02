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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import org.astermail.android.R
import org.astermail.android.auth.request_passkey_json
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.settings.DeleteAccountUiState
import org.astermail.android.settings.DeleteAccountViewModel
import org.astermail.android.settings.host_activity
import org.astermail.android.settings.is_valid_totp_or_backup_code
import org.astermail.android.settings.matches_delete_confirm_word

@Composable
fun DeleteAccountScreen(
    on_back: () -> Unit,
    on_deleted: () -> Unit,
    view_model: DeleteAccountViewModel = hiltViewModel(),
) {
    val state by view_model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(state.success) {
        if (state.success) on_deleted()
    }

    delete_account_content(
        state = state,
        on_back = on_back,
        on_password_change = view_model::set_password,
        on_toggle_show_password = view_model::toggle_show_password,
        on_totp_change = view_model::set_totp_code,
        on_retry_totp_status = view_model::load_totp_status,
        on_confirm_phrase_change = view_model::set_confirm_phrase,
        on_submit = {
            val host = context.host_activity() ?: context
            view_model.submit(get_credential = { json -> request_passkey_json(host, json) })
        },
    )
}

@Composable
internal fun delete_account_content(
    state: DeleteAccountUiState,
    on_back: () -> Unit,
    on_password_change: (String) -> Unit,
    on_toggle_show_password: () -> Unit,
    on_totp_change: (String) -> Unit,
    on_retry_totp_status: () -> Unit,
    on_confirm_phrase_change: (String) -> Unit,
    on_submit: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val second_factor_resolved = !state.totp_status_loading
    val second_factor_required = state.totp_enabled
    val required_phrase = stringResource(R.string.delete_account_confirm_word)

    detail_scaffold(title = stringResource(R.string.delete_account), on_back = on_back) {
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            detail_row(
                title = stringResource(R.string.delete_account_warning_title),
                subtitle = stringResource(R.string.delete_account_warning_body),
            )
        }
        v_gap(AsterSpacing.lg)

        AsterTextField(
            label = stringResource(R.string.confirm_password),
            value = state.password,
            onValueChange = on_password_change,
            enabled = !state.is_submitting,
            singleLine = true,
            visual_transformation = if (state.show_password) VisualTransformation.None else PasswordVisualTransformation(),
            content_type = ContentType.Password,
            keyboard_options = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
            ),
            trailing_icon = {
                Icon(
                    imageVector = if (state.show_password) TablerIcons.EyeOff else TablerIcons.Eye,
                    contentDescription = if (state.show_password) stringResource(R.string.hide_password) else stringResource(R.string.show_password),
                    tint = colors.text_tertiary,
                    modifier = Modifier.clickable(onClick = on_toggle_show_password),
                )
            },
        )
        v_gap(AsterSpacing.md)
        AsterTextField(
            label = if (second_factor_required) {
                stringResource(R.string.totp_code_required_label)
            } else {
                stringResource(R.string.totp_code_optional)
            },
            value = state.totp_code,
            onValueChange = on_totp_change,
            enabled = !state.is_submitting,
            singleLine = true,
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
            ),
        )
        if (state.totp_status_unknown) {
            v_gap(AsterSpacing.sm)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = stringResource(R.string.failed_to_load), color = colors.danger, fontSize = 13.sp)
                Spacer(Modifier.width(AsterSpacing.sm))
                Text(
                    text = stringResource(R.string.retry),
                    color = colors.accent_blue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable(onClick = on_retry_totp_status),
                )
            }
        }
        v_gap(AsterSpacing.md)
        AsterTextField(
            label = stringResource(R.string.delete_account_confirm_phrase, required_phrase),
            value = state.confirm_phrase,
            onValueChange = on_confirm_phrase_change,
            enabled = !state.is_submitting,
            singleLine = true,
            keyboard_options = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
            ),
        )

        state.error?.let { err ->
            v_gap(AsterSpacing.md)
            Text(text = err, color = colors.danger, fontSize = 13.sp)
        }

        v_gap(AsterSpacing.lg)
        val can_submit = !state.is_submitting &&
            second_factor_resolved &&
            state.password.isNotBlank() &&
            matches_delete_confirm_word(state.confirm_phrase, required_phrase) &&
            (!second_factor_required || is_valid_totp_or_backup_code(state.totp_code.trim()))
        AsterButton(
            label = if (state.is_submitting) stringResource(R.string.deleting_account) else stringResource(R.string.delete_account_button),
            onClick = on_submit,
            enabled = can_submit,
        )
        v_gap(AsterSpacing.lg)
        Text(
            text = stringResource(R.string.delete_account_grace_note),
            color = colors.text_tertiary,
            fontSize = 12.sp,
        )
        v_gap(AsterSpacing.xxl)
    }
}
