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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.auth.request_passkey_json
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterRadius
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterSwitch
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.DialogConfirmStyle
import org.astermail.android.settings.SaveStatus
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.host_activity
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.util.ascii_digits
import org.astermail.android.util.latest_code_input
import org.astermail.android.ui.settings.join_launched

@Composable
fun RecoveryEmailScreen(on_back: () -> Unit) {
    val vm: SettingsViewModel = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        vm.load_recovery_email()
        vm.load_security_status()
        vm.load_preferences()
    }

    var email by rememberSaveable { mutableStateOf("") }
    var show_step_up by rememberSaveable { mutableStateOf(false) }
    var step_up_is_remove by rememberSaveable { mutableStateOf(false) }
    var step_up_password by remember { mutableStateOf("") }
    var step_up_code by remember { mutableStateOf("") }
    var resend_pending by rememberSaveable { mutableStateOf(false) }
    var email_save_pending by rememberSaveable { mutableStateOf(false) }

    val editor = rememberTextFieldState(initialText = email)
    var focused by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(editor) {
        snapshotFlow { editor.text.toString() }.collect { email = it }
    }

    LaunchedEffect(state.recovery_email_address) {
        if (!focused && editor.text.isEmpty()) {
            state.recovery_email_address?.let { editor.setTextAndPlaceCursorAtEnd(it) }
        }
    }

    LaunchedEffect(state.recovery_email_step_up_required, state.save_status) {
        if (state.recovery_email_step_up_required &&
            state.save_status == SaveStatus.ERROR &&
            !show_step_up
        ) {
            step_up_is_remove = false
            step_up_password = ""
            step_up_code = ""
            show_step_up = true
        }
    }

    LaunchedEffect(state.save_status) {
        when (
            recovery_email_save_outcome(
                state.save_status,
                email_save_pending,
                state.recovery_email_step_up_required,
            )
        ) {
            RecoveryEmailSaveOutcome.EMAIL_SAVED -> {
                email_save_pending = false
                show_step_up = false
                step_up_password = ""
                step_up_code = ""
                org.astermail.android.ui.common.app_toast.show(context.getString(R.string.recovery_email_saved).toString())
                vm.reset_save_status()
            }
            RecoveryEmailSaveOutcome.OTHER_SAVED -> vm.reset_save_status()
            RecoveryEmailSaveOutcome.EMAIL_FAILED -> email_save_pending = false
            RecoveryEmailSaveOutcome.NONE -> Unit
        }
        if (state.save_status == SaveStatus.ERROR && show_step_up) {
            step_up_code = ""
        }
    }

    LaunchedEffect(state.action_result) {
        state.action_result?.let {
            resend_pending = false
            org.astermail.android.ui.common.app_toast.show(it.toString())
            vm.clear_action_result()
        }
    }

    LaunchedEffect(state.recovery_email_held) {
        if (state.recovery_email_held != null) {
            show_step_up = false
            step_up_password = ""
            step_up_code = ""
        }
    }

    val recovery_email_dirty = email.isNotBlank() && email != state.recovery_email_address.orEmpty()
    detail_scaffold(
        title = stringResource(R.string.recovery_email),
        on_back = on_back,
        on_refresh = {
            vm.join_launched {
                vm.load_recovery_email()
                vm.load_security_status()
            }
        },
        refresh_enabled = !recovery_email_dirty && !show_step_up && state.save_status != SaveStatus.SAVING,
    ) {
        Text(
            text = stringResource(R.string.backup_email_description),
            color = colors.text_tertiary,
            fontSize = 14.sp,
        )
        v_gap(AsterSpacing.lg)

        if (state.recovery_email_set) {
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Icon(
                            imageVector = if (state.recovery_email_verified) {
                                TablerIcons.CircleCheck
                            } else {
                                TablerIcons.AlertCircle
                            },
                            contentDescription = null,
                            tint = if (state.recovery_email_verified) colors.success else colors.warning,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(AsterSpacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = state.recovery_email_address
                                        ?: stringResource(R.string.recovery_email_hidden),
                                    color = colors.text_primary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(AsterSpacing.sm))
                                recovery_status_badge(
                                    text = if (state.recovery_email_verified) {
                                        stringResource(R.string.verified)
                                    } else {
                                        stringResource(R.string.recovery_email_not_verified_badge)
                                    },
                                    tint = if (state.recovery_email_verified) colors.success else colors.warning,
                                )
                            }
                            Spacer(Modifier.height(AsterSpacing.xs))
                            Text(
                                text = if (state.recovery_email_verified) {
                                    stringResource(R.string.recovery_email_verified_note)
                                } else {
                                    stringResource(R.string.recovery_email_pending_note)
                                },
                                color = colors.text_tertiary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                            )
                            if (state.recovery_email_needs_server_copy) {
                                Spacer(Modifier.height(AsterSpacing.xs))
                                Text(
                                    text = stringResource(R.string.recovery_email_delivery_description),
                                    color = colors.text_tertiary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(AsterSpacing.md))
                    settings_row_gap(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.recovery_email_needs_server_copy) {
                            recovery_action_button(
                                label = stringResource(R.string.recovery_email_delivery_allow),
                                tint = colors.accent_blue,
                                enabled = !state.allowing_recovery_email_delivery,
                                onClick = { vm.allow_recovery_email_delivery() },
                            )
                            Spacer(Modifier.width(AsterSpacing.xs))
                        }
                        if (!state.recovery_email_verified) {
                            recovery_action_button(
                                label = stringResource(R.string.recovery_email_action_resend),
                                tint = colors.accent_blue,
                                enabled = !resend_pending,
                                onClick = {
                                    resend_pending = true
                                    vm.resend_recovery_verification()
                                },
                            )
                            Spacer(Modifier.width(AsterSpacing.xs))
                        }
                        recovery_action_button(
                            label = stringResource(R.string.recovery_email_action_remove),
                            tint = colors.danger,
                            enabled = state.save_status != SaveStatus.SAVING,
                            onClick = {
                                step_up_is_remove = true
                                step_up_password = ""
                                step_up_code = ""
                                show_step_up = true
                            },
                        )
                    }
                }
            }
            v_gap(AsterSpacing.lg)
        }

        state.recovery_email_held?.let {
            org.astermail.android.guard.GuardHeldBanner(it)
            v_gap(AsterSpacing.lg)
        }
        state.error?.let {
            error_banner(it)
            v_gap(AsterSpacing.lg)
        }

        AsterTextField(
            editor = editor,
            on_focus = { focused = true },
            label = stringResource(R.string.recovery_email),
            placeholder = stringResource(R.string.recovery_email_placeholder),
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Done,
            ),
            keyboard_actions = KeyboardActions(
                onDone = {
                    if (email.trim().contains("@") && state.save_status != SaveStatus.SAVING) {
                        if (state.recovery_email_step_up_required) {
                            step_up_is_remove = false
                            step_up_password = ""
                            step_up_code = ""
                            show_step_up = true
                        } else {
                            email_save_pending = true
                            vm.save_recovery_email(
                                editor.text.toString(),
                                null,
                                null,
                                get_credential = { json -> request_passkey_json(context.host_activity() ?: context, json) },
                            )
                        }
                    }
                },
            ),
            leading_icon = {
                Icon(TablerIcons.Mail, null, tint = colors.text_muted)
            },
        )
        Spacer(Modifier.height(AsterSpacing.xs))
        Text(
            text = stringResource(R.string.recovery_email_readable_notice),
            color = colors.text_tertiary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        v_gap(AsterSpacing.lg)

        AsterButton(
            label = if (state.recovery_email_set) {
                stringResource(R.string.update_recovery_email)
            } else {
                stringResource(R.string.save_recovery_email)
            },
            onClick = {
                if (state.recovery_email_step_up_required) {
                    step_up_is_remove = false
                    step_up_password = ""
                    step_up_code = ""
                    show_step_up = true
                } else {
                    email_save_pending = true
                    vm.save_recovery_email(
                        editor.text.toString(),
                        null,
                        null,
                        get_credential = { json -> request_passkey_json(context.host_activity() ?: context, json) },
                    )
                }
            },
            enabled = editor.text.trim().contains("@") && state.save_status != SaveStatus.SAVING,
            is_loading = state.save_status == SaveStatus.SAVING,
        )

        val reminder_prefs = state.preferences
        if (state.recovery_email_known && !state.recovery_email_set &&
            reminder_prefs != null && state.preferences_authoritative
        ) {
            v_gap(AsterSpacing.lg)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.recovery_email_reminder),
                            color = colors.text_primary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(R.string.recovery_email_reminder_description),
                            color = colors.text_tertiary,
                            fontSize = 13.sp,
                        )
                    }
                    Spacer(Modifier.width(AsterSpacing.md))
                    AsterSwitch(
                        checked = !reminder_prefs.hide_recovery_email_reminder,
                        onCheckedChange = { on ->
                            vm.save_preferences(reminder_prefs.copy(hide_recovery_email_reminder = !on))
                        },
                    )
                }
            }
        }

        v_gap(AsterSpacing.xxl)
    }

    if (show_step_up) {
        val totp_on = state.security_status?.totp_enabled == true || state.recovery_email_totp_required
        val can_confirm = step_up_password.isNotBlank() &&
            (!totp_on || step_up_code.length == 6) &&
            state.save_status != SaveStatus.SAVING
        AsterAlertDialog(
            on_dismiss = { show_step_up = false },
            title = if (step_up_is_remove) {
                stringResource(R.string.recovery_email_remove)
            } else {
                stringResource(R.string.recovery_email)
            },
            message = stringResource(R.string.recovery_step_up_description),
            confirm_label = if (step_up_is_remove) {
                stringResource(R.string.recovery_email_remove)
            } else {
                stringResource(R.string.save_recovery_email)
            },
            cancel_label = stringResource(R.string.cancel),
            confirm_style = if (step_up_is_remove) {
                DialogConfirmStyle.destructive
            } else {
                DialogConfirmStyle.primary
            },
            confirm_enabled = can_confirm,
            is_busy = state.save_status == SaveStatus.SAVING,
            on_confirm = {
                val code = if (totp_on) step_up_code else null
                val host = context.host_activity() ?: context
                val get_credential: suspend (String) -> String = { json -> request_passkey_json(host, json) }
                if (step_up_is_remove) {
                    email_save_pending = true
                    vm.remove_recovery_email(step_up_password, code, get_credential = get_credential)
                } else {
                    email_save_pending = true
                    vm.save_recovery_email(email, step_up_password, code, get_credential = get_credential)
                }
            },
            extra_content = {
                androidx.compose.foundation.layout.Column {
                    if (state.save_status == SaveStatus.ERROR) {
                        state.error?.let {
                            error_banner(it)
                            v_gap(AsterSpacing.md)
                        }
                    }
                    AsterTextField(
                        value = step_up_password,
                        onValueChange = { step_up_password = it },
                        label = stringResource(R.string.password),
                        placeholder = stringResource(R.string.enter_your_password),
                        visual_transformation = PasswordVisualTransformation(),
                        content_type = ContentType.Password,
                        keyboard_options = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                        ),
                    )
                    if (totp_on) {
                        v_gap(AsterSpacing.md)
                        AsterTextField(
                            value = step_up_code,
                            onValueChange = { input ->
                                step_up_code = latest_code_input(ascii_digits(input), 6)
                            },
                            label = stringResource(R.string.authenticator_code),
                            placeholder = "000000",
                            keyboard_options = KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done,
                            ),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun recovery_status_badge(text: String, tint: Color) {
    val colors = AsterMaterial.colors
    val background = org.astermail.android.ui.mail.chip_background(tint, colors.bg_primary, colors.is_dark)
    Box(
        modifier = Modifier
            .background(background, RoundedCornerShape(8.dp))
            .padding(horizontal = AsterSpacing.sm, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = org.astermail.android.ui.mail.chip_content(tint, background, colors.is_dark),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun recovery_action_button(
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(AsterRadius.field),
        modifier = Modifier.defaultMinSize(minWidth = 88.dp, minHeight = 44.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = tint,
            disabledContentColor = AsterMaterial.colors.text_muted,
        ),
        contentPadding = PaddingValues(
            horizontal = AsterSpacing.lg,
            vertical = AsterSpacing.sm,
        ),
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
        )
    }
}

internal enum class RecoveryEmailSaveOutcome { NONE, EMAIL_SAVED, OTHER_SAVED, EMAIL_FAILED }

internal fun recovery_email_save_outcome(
    status: SaveStatus,
    email_save_pending: Boolean,
    step_up_required: Boolean,
): RecoveryEmailSaveOutcome = when {
    status == SaveStatus.SAVED && email_save_pending -> RecoveryEmailSaveOutcome.EMAIL_SAVED
    status == SaveStatus.SAVED -> RecoveryEmailSaveOutcome.OTHER_SAVED
    status == SaveStatus.ERROR && email_save_pending && !step_up_required -> RecoveryEmailSaveOutcome.EMAIL_FAILED
    else -> RecoveryEmailSaveOutcome.NONE
}
