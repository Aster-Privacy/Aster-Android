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
import org.astermail.android.ui.common.show_copy_failed_toast
import org.astermail.android.ui.common.write_to_clipboard
import compose.icons.tablericons.*

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.hilt.navigation.compose.hiltViewModel
import org.astermail.android.R
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.aster_shared_axis_slide_px
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterDestructiveButton
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.twofactor.TwoFactorMode
import org.astermail.android.twofactor.TwoFactorViewModel
import org.astermail.android.twofactor.render_qr_code
import org.astermail.android.settings.host_activity
import org.astermail.android.auth.request_passkey_json
import org.astermail.android.ui.settings.join_launched
import org.astermail.android.util.save_recovery_codes_file

private const val BACKUP_CODES_FILE_NAME = "aster-two-factor-backup-codes.txt"

private val two_factor_step_modes = setOf(
    TwoFactorMode.SetupReauth,
    TwoFactorMode.Setup,
    TwoFactorMode.Disable,
    TwoFactorMode.Regenerate,
)

@Composable
fun TwoFactorScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    vm: TwoFactorViewModel = hiltViewModel(),
) {
    org.astermail.android.ui.common.secure_screen()
    val colors = AsterMaterial.colors
    val state by vm.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.load_status() }

    val codes_on_screen = state.mode == TwoFactorMode.SetupComplete || state.mode == TwoFactorMode.RegenerateComplete
    var confirm_leave by rememberSaveable(codes_on_screen) { mutableStateOf(false) }
    BackHandler(enabled = codes_on_screen) { confirm_leave = true }
    if (confirm_leave && codes_on_screen) {
        AsterAlertDialog(
            on_dismiss = { confirm_leave = false },
            title = stringResource(R.string.backup_codes_leave_title),
            message = stringResource(R.string.backup_codes_leave_message),
            confirm_label = stringResource(R.string.backup_codes_leave_confirm),
            cancel_label = stringResource(R.string.go_back),
            on_confirm = {
                confirm_leave = false
                vm.acknowledge_backup_codes()
                on_back()
            },
            secure = true,
        )
    }

    detail_scaffold(
        title = stringResource(R.string.two_factor_authentication),
        on_back = { if (codes_on_screen) confirm_leave = true else on_back() },
        on_refresh = { vm.join_launched { vm.load_status(quiet = true) } },
        refresh_enabled = !state.is_loading && !state.is_busy && state.mode == TwoFactorMode.Idle,
    ) {
        if (state.is_loading) {
            settings_hero_skeleton(rows = 2)
            return@detail_scaffold
        }

        state.held?.let { notice ->
            org.astermail.android.guard.GuardHeldBanner(notice)
            v_gap(AsterSpacing.md)
        }
        state.error?.takeIf { state.mode !in two_factor_step_modes }?.let { err ->
            error_banner(err)
            v_gap(AsterSpacing.md)
        }

        val reduce_motion = aster_reduce_motion()
        val slide_px = aster_shared_axis_slide_px()
        AnimatedContent(
            targetState = state.mode,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                settings_sub_screen_axis_x(
                    forward = targetState.ordinal > initialState.ordinal,
                    slide_px = slide_px,
                    reduce_motion = reduce_motion,
                )
            },
            label = "two_factor_step",
        ) { mode ->
        Column(modifier = Modifier.fillMaxWidth()) {
        when (mode) {
            TwoFactorMode.Idle -> idle_panel(state, vm)
            TwoFactorMode.SetupReauth -> setup_reauth_panel(state, vm)
            TwoFactorMode.Setup -> setup_panel(state, vm)
            TwoFactorMode.SetupComplete -> backup_codes_panel(
                title = stringResource(R.string.two_factor_enabled_title),
                subtitle = stringResource(R.string.two_factor_enabled_subtitle),
                notice = stringResource(R.string.two_factor_other_devices_signed_out),
                codes = state.backup_codes,
                on_done = { vm.acknowledge_backup_codes() },
            )
            TwoFactorMode.Disable -> disable_panel(state, vm)
            TwoFactorMode.Regenerate -> regenerate_panel(state, vm)
            TwoFactorMode.RegenerateComplete -> backup_codes_panel(
                title = stringResource(R.string.new_backup_codes_title),
                subtitle = stringResource(R.string.new_backup_codes_subtitle),
                codes = state.backup_codes,
                on_done = { vm.acknowledge_backup_codes() },
            )
        }
        }
        }
        v_gap(AsterSpacing.xxl)
    }
}

@Composable
private fun idle_panel(state: org.astermail.android.twofactor.TwoFactorUiState, vm: TwoFactorViewModel) {
    val colors = AsterMaterial.colors
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = TablerIcons.ShieldCheck,
                    contentDescription = null,
                    tint = colors.text_secondary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.size(AsterSpacing.sm))
                Text(
                    text = stringResource(R.string.two_step_verification_title),
                    color = colors.text_primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.size(AsterSpacing.sm))
                two_factor_status_pill(enabled = state.enabled)
            }
            Spacer(Modifier.size(AsterSpacing.xs))
            Text(
                text = if (state.enabled) {
                    stringResource(R.string.two_step_verification_on_description)
                } else {
                    stringResource(R.string.two_step_verification_off_description)
                },
                color = colors.text_tertiary,
                fontSize = 13.sp,
            )
            if (state.enabled) {
                Spacer(Modifier.size(AsterSpacing.xs))
                Text(
                    text = pluralStringResource(
                        R.plurals.backup_codes_remaining,
                        state.backup_codes_remaining,
                        state.backup_codes_remaining,
                    ),
                    color = colors.text_muted,
                    fontSize = 12.sp,
                )
            }
        }
    }
    v_gap(AsterSpacing.lg)
    if (state.enabled) {
        AsterDestructiveButton(label = stringResource(R.string.turn_off_two_factor), onClick = { vm.start_disable() })
        v_gap(AsterSpacing.md)
        AsterSecondaryButton(label = stringResource(R.string.generate_new_backup_codes), onClick = { vm.start_regenerate() })
    } else {
        AsterButton(label = stringResource(R.string.setup_two_factor), onClick = { vm.start_setup() })
    }
}

@Composable
private fun two_factor_status_pill(enabled: Boolean) {
    val colors = AsterMaterial.colors
    org.astermail.android.ui.settings.device_badge(
        label = if (enabled) stringResource(R.string.enabled) else stringResource(R.string.disabled),
        color = if (enabled) org.astermail.android.design.AsterColors.success else colors.text_tertiary,
    )
}

@Composable
private fun setup_panel(state: org.astermail.android.twofactor.TwoFactorUiState, vm: TwoFactorViewModel) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    section_label(stringResource(R.string.scan_or_import))
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            val uri = state.setup_otpauth_uri
            if (uri != null) {
                val qr_pixels = with(androidx.compose.ui.platform.LocalDensity.current) { 204.dp.roundToPx() }
                val bitmap = remember(uri, qr_pixels) { render_qr_code(uri, qr_pixels) }
                if (bitmap != null) {
                    androidx.compose.runtime.DisposableEffect(bitmap) {
                        onDispose { runCatching { bitmap.recycle() } }
                    }
                    Box(
                        modifier = Modifier
                            .size(220.dp)
                            .clip(SquircleShape(18.dp))
                            .background(androidx.compose.ui.graphics.Color.White)
                            .padding(8.dp),
                    ) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.two_factor_qr_code),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.size(AsterSpacing.md))
                }
            }
            Text(
                text = stringResource(R.string.secret),
                color = colors.text_secondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.size(AsterSpacing.xs))
            Text(
                text = state.setup_secret ?: "",
                color = colors.text_primary,
                fontSize = 16.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.size(AsterSpacing.md))
            Row {
                AsterGhostButton(
                    label = stringResource(R.string.copy_secret),
                    onClick = {
                        val text = state.setup_secret.orEmpty()
                        if (text.isNotEmpty()) copy_to_clipboard(context, "TOTP secret", text)
                    },
                )
                Spacer(Modifier.size(AsterSpacing.sm))
                if (state.setup_otpauth_uri != null) {
                    AsterGhostButton(
                        label = stringResource(R.string.open_in_app),
                        onClick = {
                            val view_intent =
                                Intent(Intent.ACTION_VIEW, Uri.parse(state.setup_otpauth_uri))
                            val has_handler = runCatching {
                                context.packageManager.queryIntentActivities(view_intent, 0).isNotEmpty()
                            }.getOrDefault(false)
                            val opened = has_handler && runCatching {
                                context.startActivity(
                                    Intent.createChooser(
                                        view_intent,
                                        context.getString(R.string.open_in_app),
                                    ),
                                )
                                true
                            }.getOrDefault(false)
                            if (!opened) {
                                copy_to_clipboard(context, "TOTP setup link", state.setup_otpauth_uri)
                            }
                        },
                    )
                }
            }
        }
    }
    v_gap(AsterSpacing.lg)
    section_label(stringResource(R.string.enter_6_digit_code))
    AsterTextField(
        value = state.code_input,
        onValueChange = { vm.update_code(it) },
        placeholder = stringResource(R.string.code_placeholder),
        error_text = state.error,
        keyboard_options = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    v_gap(AsterSpacing.lg)
    AsterButton(
        label = if (state.is_busy) stringResource(R.string.verifying) else stringResource(R.string.verify_and_enable),
        onClick = { vm.verify_setup() },
        is_loading = state.is_busy,
    )
    v_gap(AsterSpacing.sm)
    AsterSecondaryButton(label = stringResource(R.string.cancel), onClick = { vm.cancel_action() })
}

@Composable
private fun step_error(message: String?) {
    if (message == null) return
    Text(
        text = message,
        color = AsterMaterial.colors.danger,
        fontSize = 13.sp,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    v_gap(AsterSpacing.sm)
}

@Composable
private fun setup_reauth_panel(state: org.astermail.android.twofactor.TwoFactorUiState, vm: TwoFactorViewModel) {
    val context = LocalContext.current
    section_label(stringResource(R.string.confirm_its_you))
    Text(
        text = stringResource(R.string.totp_setup_reauth_description),
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
    )
    v_gap(AsterSpacing.md)
    AsterTextField(
        value = state.password_input,
        onValueChange = { vm.update_password(it) },
        label = stringResource(R.string.password),
        placeholder = stringResource(R.string.password_dots),
        visual_transformation = PasswordVisualTransformation(),
        content_type = ContentType.Password,
        keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    v_gap(AsterSpacing.lg)
    step_error(state.error)
    AsterButton(
        label = stringResource(R.string.continue_action),
        onClick = {
            val host = context.host_activity() ?: context
            vm.confirm_setup_reauth(get_credential = { json -> request_passkey_json(host, json) })
        },
        is_loading = state.is_busy,
    )
    v_gap(AsterSpacing.sm)
    AsterSecondaryButton(label = stringResource(R.string.cancel), onClick = { vm.cancel_action() })
}

@Composable
private fun disable_panel(state: org.astermail.android.twofactor.TwoFactorUiState, vm: TwoFactorViewModel) {
    section_label(stringResource(R.string.confirm_disable))
    Text(
        text = stringResource(R.string.confirm_disable_description),
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
    )
    v_gap(AsterSpacing.md)
    AsterTextField(
        value = state.password_input,
        onValueChange = { vm.update_password(it) },
        label = stringResource(R.string.password),
        placeholder = stringResource(R.string.password_dots),
        visual_transformation = PasswordVisualTransformation(),
        content_type = ContentType.Password,
        keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    v_gap(AsterSpacing.md)
    AsterTextField(
        value = state.code_input,
        onValueChange = { vm.update_code(it) },
        label = stringResource(R.string.totp_code_required_label),
        placeholder = stringResource(R.string.code_placeholder),
        keyboard_options = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
        ),
    )
    v_gap(AsterSpacing.lg)
    step_error(state.error)
    AsterDestructiveButton(
        label = if (state.is_busy) stringResource(R.string.disabling) else stringResource(R.string.disable_two_factor),
        onClick = { vm.confirm_disable() },
        is_loading = state.is_busy,
    )
    v_gap(AsterSpacing.sm)
    AsterSecondaryButton(label = stringResource(R.string.cancel), onClick = { vm.cancel_action() })
}

@Composable
private fun regenerate_panel(state: org.astermail.android.twofactor.TwoFactorUiState, vm: TwoFactorViewModel) {
    section_label(stringResource(R.string.generate_new_backup_codes_section))
    Text(
        text = stringResource(R.string.generate_backup_codes_description),
        color = AsterMaterial.colors.text_tertiary,
        fontSize = 13.sp,
    )
    v_gap(AsterSpacing.md)
    AsterTextField(
        value = state.password_input,
        onValueChange = { vm.update_password(it) },
        label = stringResource(R.string.password),
        placeholder = stringResource(R.string.password_dots),
        visual_transformation = PasswordVisualTransformation(),
        content_type = ContentType.Password,
        keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    v_gap(AsterSpacing.md)
    AsterTextField(
        value = state.code_input,
        onValueChange = { vm.update_code(it) },
        label = stringResource(R.string.authenticator_code),
        placeholder = stringResource(R.string.code_placeholder),
        keyboard_options = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    v_gap(AsterSpacing.lg)
    step_error(state.error)
    AsterButton(
        label = if (state.is_busy) stringResource(R.string.generating) else stringResource(R.string.generate_codes),
        onClick = { vm.confirm_regenerate() },
        is_loading = state.is_busy,
    )
    v_gap(AsterSpacing.sm)
    AsterSecondaryButton(label = stringResource(R.string.cancel), onClick = { vm.cancel_action() })
}

@Composable
private fun backup_codes_panel(
    title: String,
    subtitle: String,
    codes: List<String>,
    on_done: () -> Unit,
    notice: String? = null,
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    section_label(title)
    Text(text = subtitle, color = colors.text_tertiary, fontSize = 13.sp)
    if (notice != null) {
        v_gap(AsterSpacing.xs)
        Text(text = notice, color = colors.text_tertiary, fontSize = 13.sp)
    }
    v_gap(AsterSpacing.md)
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            codes.forEach { code ->
                Text(
                    text = code,
                    color = colors.text_primary,
                    fontSize = 16.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.size(AsterSpacing.xs))
            }
        }
    }
    v_gap(AsterSpacing.md)
    AsterGhostButton(
        label = stringResource(R.string.copy_all_codes),
        onClick = {
            val joined = codes.joinToString("\n")
            if (joined.isNotEmpty()) copy_to_clipboard(context, context.getString(R.string.backup_codes_clipboard_label), joined)
        },
    )
    v_gap(AsterSpacing.sm)
    AsterGhostButton(
        label = stringResource(R.string.guard_setup_save_file),
        onClick = {
            if (codes.isNotEmpty()) {
                save_recovery_codes_file(context, BACKUP_CODES_FILE_NAME, codes) { saved ->
                    org.astermail.android.ui.common.app_toast.show(
                        if (saved) {
                            context.getString(R.string.saved_file, BACKUP_CODES_FILE_NAME)
                        } else {
                            context.getString(R.string.failed_to_save)
                        },
                    )
                }
            }
        },
    )
    v_gap(AsterSpacing.sm)
    AsterButton(label = stringResource(R.string.done), onClick = on_done)
}

private fun copy_to_clipboard(context: Context, label: String, value: String) {
    val clip = ClipData.newPlainText(label, value)
    clip.description.extras = android.os.PersistableBundle().apply {
        putBoolean("android.content.extra.IS_SENSITIVE", true)
    }
    if (!write_to_clipboard(context, clip)) {
        show_copy_failed_toast(context)
        return
    }
    org.astermail.android.util.schedule_sensitive_clipboard_clear(context)
    org.astermail.android.ui.common.app_toast.show(context.getString(R.string.copied_to_clipboard).toString())
}
