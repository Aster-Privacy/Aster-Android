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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.Check
import compose.icons.tablericons.Fingerprint
import compose.icons.tablericons.Key
import org.astermail.android.R
import org.astermail.android.auth.request_passkey_json
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterAlert
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.devices.LinkDeviceError
import org.astermail.android.devices.LinkDeviceStep
import org.astermail.android.devices.LinkDeviceViewModel
import org.astermail.android.settings.host_activity
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.write_sensitive_to_clipboard
import org.astermail.android.ui.settings.device_badge
import org.astermail.android.ui.settings.link_device_icon
import org.astermail.android.util.schedule_sensitive_clipboard_clear

private const val MAX_MACHINE_NAME_CHARS = 64
private const val step_fill_ms = 260
private val step_track_height = 4.dp
private val hero_badge_size = 72.dp
private val hero_icon_size = 48.dp

private val link_device_step_titles = listOf(
    R.string.link_device_step_code,
    R.string.link_device_step_confirm,
    R.string.link_device_step_done,
)

@Composable
fun LinkDeviceScreen(
    on_back: () -> Unit,
    vm: LinkDeviceViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val link_signer = org.astermail.android.ui.guard.guard_prompt_signer(
        org.astermail.android.ui.guard.find_fragment_activity(context),
        org.astermail.android.guard.guard_prompt_text(
            stringResource(R.string.guard_prompt_title),
            stringResource(R.string.link_device_prompt_subtitle),
        ),
    )
    val colors = AsterMaterial.colors
    val step_index = when (state.step) {
        LinkDeviceStep.INPUT -> 0
        LinkDeviceStep.CONFIRM -> 1
        LinkDeviceStep.SUCCESS -> 2
    }

    state.reauth?.let { prompt ->
        reauth_dialog(
            title = stringResource(R.string.confirm_its_you),
            message = stringResource(R.string.recovery_step_up_description),
            confirm_label = stringResource(R.string.link_device_confirm_action),
            prompt = prompt,
            on_dismiss = { vm.dismiss_reauth() },
            on_confirm = { password, code ->
                vm.confirm_reauth(password, code) { json ->
                    request_passkey_json(context.host_activity() ?: context, json)
                }
            },
        )
    }

    detail_scaffold(title = stringResource(R.string.link_device_title), on_back = on_back) {
        link_device_progress(step_index)
        v_gap(AsterSpacing.xl)

        when (state.step) {
            LinkDeviceStep.INPUT -> link_device_hero(
                icon = TablerIcons.Key,
                tint = colors.accent_blue,
                title = stringResource(R.string.link_device_hero_title),
                description = stringResource(R.string.link_device_description),
            )

            LinkDeviceStep.CONFIRM -> link_device_hero(
                icon = link_device_icon(state.pending_device?.device_type.orEmpty()),
                tint = colors.accent_blue,
                title = stringResource(R.string.link_device_confirm_title),
                description = stringResource(R.string.link_device_confirm_description),
            )

            LinkDeviceStep.SUCCESS -> link_device_hero(
                icon = TablerIcons.Check,
                tint = colors.success,
                title = stringResource(R.string.link_device_success_title),
                description = stringResource(
                    R.string.link_device_success_description,
                    state.linked_device_name.take(MAX_MACHINE_NAME_CHARS).ifBlank {
                        stringResource(R.string.link_device_unnamed)
                    },
                ),
            )
        }
        v_gap(AsterSpacing.xl)

        state.error?.let {
            AsterAlert(
                message = stringResource(link_device_error_res(it)),
                title = stringResource(R.string.link_device_error_title),
            )
            if (state.request_failed) {
                v_gap(AsterSpacing.sm)
                Text(
                    text = stringResource(R.string.link_device_failed_hint),
                    color = AsterMaterial.colors.text_tertiary,
                    fontSize = 13.sp,
                    modifier = Modifier.testTag("link_device_failed_hint"),
                )
            }
            v_gap(AsterSpacing.lg)
        }

        when (state.step) {
            LinkDeviceStep.INPUT -> {
                AsterTextField(
                    value = state.code_input,
                    onValueChange = { vm.on_code_change(it) },
                    label = stringResource(R.string.link_device_code_label),
                    placeholder = stringResource(R.string.link_device_code_placeholder),
                    enabled = !state.is_verifying,
                    keyboard_options = org.astermail.android.ui.auth.code_keyboard_options(
                        KeyboardCapitalization.Characters,
                    ),
                    keyboard_actions = KeyboardActions(
                        onDone = {
                            if (state.is_code_complete && !state.is_verifying) vm.verify_code()
                        },
                    ),
                    leading_icon = { Icon(TablerIcons.Key, null, tint = colors.text_muted) },
                )
                v_gap(AsterSpacing.lg)

                AsterButton(
                    label = stringResource(R.string.link_device_continue),
                    onClick = { vm.verify_code() },
                    enabled = state.is_code_complete && !state.is_verifying,
                    is_loading = state.is_verifying,
                )
            }

            LinkDeviceStep.CONFIRM -> {
                val device = state.pending_device
                val device_type = device?.device_type.orEmpty()

                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AsterSpacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = link_device_icon(device_type),
                            contentDescription = null,
                            tint = colors.text_tertiary,
                            modifier = Modifier
                                .size(44.dp)
                                .padding(11.dp),
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = AsterSpacing.md),
                        ) {
                            Text(
                                text = shown_device_name(device?.machine_name)
                                    ?: stringResource(R.string.link_device_unnamed),
                                color = colors.text_primary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(link_device_type_res(device_type)),
                                color = colors.text_tertiary,
                                fontSize = 13.sp,
                            )
                        }
                        device_badge(
                            label = stringResource(R.string.link_device_pending_badge),
                            color = colors.accent_blue,
                        )
                    }
                }
                v_gap(AsterSpacing.lg)

                AsterTextField(
                    value = state.fingerprint_input,
                    onValueChange = { vm.on_fingerprint_change(it) },
                    label = stringResource(R.string.link_device_fingerprint_label),
                    placeholder = stringResource(R.string.link_device_fingerprint_placeholder),
                    helper_text = stringResource(R.string.link_device_fingerprint_hint),
                    error_text = if (state.fingerprint_rejected) {
                        stringResource(R.string.link_device_error_codes_not_confirmed)
                    } else {
                        null
                    },
                    enabled = !state.is_confirming,
                    keyboard_options = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                    ),
                    keyboard_actions = KeyboardActions(
                        onDone = {
                            if (state.fingerprint_matches && !state.is_confirming) vm.confirm_link(link_signer)
                        },
                    ),
                    leading_icon = { Icon(TablerIcons.Fingerprint, null, tint = colors.text_muted) },
                )
                v_gap(AsterSpacing.md)

                Text(
                    text = stringResource(R.string.link_device_confirm_warning),
                    color = colors.warning,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                v_gap(AsterSpacing.lg)

                AsterButton(
                    label = stringResource(R.string.link_device_confirm_action),
                    onClick = { vm.confirm_link(link_signer) },
                    enabled = state.fingerprint_matches && !state.is_confirming,
                    is_loading = state.is_confirming,
                )
                v_gap(AsterSpacing.sm)
                AsterGhostButton(
                    label = stringResource(R.string.cancel),
                    onClick = { vm.cancel_confirm() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.is_confirming,
                )
            }

            LinkDeviceStep.SUCCESS -> {
                org.astermail.android.guard.guard_parse_instant(state.pending_activates_at)?.let { at ->
                    AsterAlert(
                        message = stringResource(
                            R.string.link_device_mail_app_pending,
                            org.astermail.android.guard.guard_format_instant(at),
                        ),
                        severity = org.astermail.android.design.components.AsterAlertSeverity.info,
                    )
                    v_gap(AsterSpacing.lg)
                }
                state.proof_code?.let { proof_code ->
                    link_proof_card(proof_code)
                    v_gap(AsterSpacing.lg)
                }
                AsterButton(
                    label = stringResource(R.string.done),
                    onClick = on_back,
                )
                v_gap(AsterSpacing.sm)
                AsterGhostButton(
                    label = stringResource(R.string.link_device_link_another),
                    onClick = { vm.start_over() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        v_gap(AsterSpacing.xxl)
    }
}

@Composable
internal fun link_proof_card(code: String) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val clipboard_label = stringResource(R.string.link_device_proof_label)
    val copied_text = stringResource(R.string.copied_to_clipboard)

    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AsterSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = clipboard_label,
                color = colors.text_tertiary,
                fontSize = 13.sp,
            )
            v_gap(AsterSpacing.xs)
            Text(
                text = code,
                color = colors.text_primary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                style = TextStyle(textDirection = TextDirection.Ltr),
                modifier = Modifier.testTag("link_device_proof_code"),
            )
            v_gap(AsterSpacing.sm)
            Text(
                text = stringResource(R.string.link_device_proof_hint),
                color = colors.text_tertiary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            v_gap(AsterSpacing.sm)
            AsterGhostButton(
                label = stringResource(R.string.copy),
                onClick = {
                    if (write_sensitive_to_clipboard(context, clipboard_label, code)) {
                        schedule_sensitive_clipboard_clear(context)
                        app_toast.show(copied_text)
                    }
                },
            )
        }
    }
}

@Composable
private fun link_device_hero(
    icon: ImageVector,
    tint: Color,
    title: String,
    description: String,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(hero_badge_size),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(hero_icon_size),
            )
        }
        v_gap(AsterSpacing.lg)
        Text(
            text = title,
            color = colors.text_primary,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        v_gap(AsterSpacing.xs)
        Text(
            text = description,
            color = colors.text_tertiary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun link_device_progress(current: Int) {
    val colors = AsterMaterial.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth()) {
            link_device_step_titles.indices.forEach { index ->
                val filled by animateFloatAsState(
                    targetValue = if (index <= current) 1f else 0f,
                    animationSpec = tween(step_fill_ms),
                    label = "link_device_step_fill",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = if (index < link_device_step_titles.lastIndex) AsterSpacing.xs else 0.dp)
                        .height(step_track_height)
                        .background(colors.border_secondary, CircleShape),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(filled)
                            .height(step_track_height)
                            .background(colors.accent_blue, CircleShape),
                    )
                }
            }
        }
        v_gap(AsterSpacing.sm)
        Text(
            text = stringResource(
                R.string.link_device_step_progress,
                current + 1,
                link_device_step_titles.size,
                stringResource(link_device_step_titles[current]),
            ),
            color = colors.text_tertiary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun link_device_error_res(error: LinkDeviceError): Int = when (error) {
    LinkDeviceError.INVALID_CODE -> R.string.link_device_error_invalid
    LinkDeviceError.INVALID_DEVICE_KEYS -> R.string.link_device_error_invalid_keys
    LinkDeviceError.FINGERPRINT_MISMATCH -> R.string.link_device_error_codes_not_confirmed
    LinkDeviceError.EXPIRED_CODE -> R.string.link_device_error_expired
    LinkDeviceError.ALREADY_LINKED -> R.string.link_device_error_already_linked
    LinkDeviceError.UPGRADE_REQUIRED -> R.string.link_device_error_upgrade_required
    LinkDeviceError.RATE_LIMITED -> R.string.link_device_error_rate_limited
    LinkDeviceError.SESSION_EXPIRED -> R.string.link_device_error_session
    LinkDeviceError.UNAVAILABLE -> R.string.link_device_error_unavailable
    LinkDeviceError.KEYS_MISMATCH -> R.string.link_device_error_keys_mismatch
    LinkDeviceError.GUARD_DEVICE_REQUIRED -> R.string.link_device_error_guard_device_required
    LinkDeviceError.FAILED -> R.string.link_device_error_failed
}

private fun link_device_type_res(device_type: String): Int = when (device_type.lowercase()) {
    "bridge" -> R.string.link_device_type_bridge
    "desktop" -> R.string.link_device_type_desktop
    else -> R.string.link_device_type_other
}

internal fun shown_device_name(machine_name: String?): String? =
    machine_name
        ?.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")
        ?.trim()
        ?.take(MAX_MACHINE_NAME_CHARS)
        ?.takeIf { it.isNotBlank() }
        ?.let { "\u201C$it\u201D" }
