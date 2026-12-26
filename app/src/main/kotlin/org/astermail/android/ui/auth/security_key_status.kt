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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Lock
import org.astermail.android.R
import org.astermail.android.auth.SecurityKeyNfcStatus
import org.astermail.android.auth.SecurityKeyUiState
import org.astermail.android.design.AsterExpandVisibility
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterTextField

internal const val security_key_max_pin_input = 63

@Composable
internal fun ColumnScope.security_key_status(
    state: SecurityKeyUiState,
    pin: String,
    on_pin_change: (String) -> Unit,
    on_submit_pin: () -> Unit,
    on_open_nfc_settings: () -> Unit,
) {
    val colors = AsterMaterial.colors
    when (state) {
        is SecurityKeyUiState.Waiting -> {
            if (state.from_fallback && !state.tap_again) {
                Text(
                    text = stringResource(R.string.security_key_fallback),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(AsterSpacing.sm))
            }
            val transports = state.transports
            val message = when {
                state.tap_again -> R.string.security_key_tap_again
                transports.nfc == SecurityKeyNfcStatus.ready && transports.usb -> R.string.security_key_waiting
                transports.nfc == SecurityKeyNfcStatus.ready -> R.string.security_key_waiting_nfc
                transports.nfc == SecurityKeyNfcStatus.off && transports.usb -> R.string.security_key_waiting_nfc_off
                transports.nfc == SecurityKeyNfcStatus.off -> R.string.security_key_waiting_nfc_off_only
                else -> R.string.security_key_waiting_usb
            }
            Text(
                text = stringResource(message),
                color = colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (transports.nfc == SecurityKeyNfcStatus.off) {
                second_factor_method_switch(
                    label = stringResource(R.string.security_key_turn_on_nfc),
                    visible = true,
                    enabled = true,
                    on_click = on_open_nfc_settings,
                )
            }
        }
        SecurityKeyUiState.Working -> Text(
            text = stringResource(R.string.security_key_working),
            color = colors.text_primary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
        is SecurityKeyUiState.NeedPin -> {
            val retries = state.retries
            Text(
                text = when {
                    state.wrong && retries != null -> stringResource(R.string.security_key_pin_wrong, retries)
                    state.wrong -> stringResource(R.string.security_key_pin_wrong_unknown)
                    else -> stringResource(R.string.security_key_pin_prompt)
                },
                color = if (state.wrong) colors.danger else colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(AsterSpacing.sm))
            AsterTextField(
                value = pin,
                onValueChange = on_pin_change,
                label = stringResource(R.string.security_key_pin_label),
                keyboard_options = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboard_actions = KeyboardActions(onDone = { on_submit_pin() }),
                visual_transformation = PasswordVisualTransformation(),
                leading_icon = {
                    Icon(
                        imageVector = TablerIcons.Lock,
                        contentDescription = null,
                        tint = colors.text_muted,
                    )
                },
            )
        }
        SecurityKeyUiState.Idle -> Unit
    }
}

@Composable
internal fun ColumnScope.second_factor_method_switch(
    label: String,
    visible: Boolean,
    enabled: Boolean,
    on_click: () -> Unit,
) {
    AsterExpandVisibility(visible = visible) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(AsterSpacing.xs))
            AsterGhostButton(
                label = label,
                onClick = on_click,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
