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

import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterExpandVisibility
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.design.components.AsterTextField

@Composable
fun RegisterPasswordStep(
    state: RegisterFlowState,
    error_message: String?,
    is_loading: Boolean,
    on_next: () -> Unit,
    on_sign_in: () -> Unit,
    on_terms_click: () -> Unit = {},
    on_privacy_click: () -> Unit = {},
) {
    val autofill_manager = LocalAutofillManager.current
    val submit: () -> Unit = {
        autofill_manager?.commit()
        on_next()
    }
    org.astermail.android.ui.common.secure_screen()
    val colors = AsterMaterial.colors
    var password_visible by remember { mutableStateOf(false) }
    var confirm_visible by remember { mutableStateOf(false) }
    var captcha_reset_trigger by remember { mutableStateOf(0) }
    var captcha_failed by remember { mutableStateOf(false) }
    val confirm_focus = remember { androidx.compose.ui.focus.FocusRequester() }

    val password = state.password.value
    val length_ok = password.length >= 12
    val upper_ok = password.any { it.isUpperCase() }
    val lower_ok = password.any { it.isLowerCase() }
    val number_ok = password.any { it.isDigit() }
    val match_ok = password.isNotEmpty() && password == state.confirm_password.value
    val captcha_ok = !state.captcha_token.value.isNullOrBlank()
    val can_submit = length_ok && upper_ok && lower_ok && number_ok && match_ok && captcha_ok && !is_loading

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.onboarding_password_title),
            subtitle = stringResource(R.string.onboarding_password_subtitle),
        )

        AsterExpandVisibility(
            visible = error_message != null,
        ) {
            Column {
                error_banner(message = error_message ?: "")
                Spacer(Modifier.height(AsterSpacing.md))
            }
        }

        AsterTextField(
            value = password,
            onValueChange = { state.password.value = it },
            label = stringResource(R.string.password),
            placeholder = stringResource(R.string.new_password),
            enabled = !is_loading,
            visual_transformation = if (password_visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            keyboard_actions = KeyboardActions(onNext = { confirm_focus.requestFocus() }),
            trailing_icon = {
                AsterIconButton(
                    icon = if (password_visible) TablerIcons.EyeOff else TablerIcons.Eye,
                    content_description = if (password_visible) stringResource(R.string.hide_password) else stringResource(R.string.show_password),
                    onClick = { password_visible = !password_visible },
                    tint = colors.text_muted,
                )
            },
            content_type = ContentType.NewPassword,
        )

        Spacer(Modifier.height(AsterSpacing.md))

        AsterTextField(
            value = state.confirm_password.value,
            onValueChange = { state.confirm_password.value = it },
            label = stringResource(R.string.confirm_password),
            placeholder = stringResource(R.string.confirm_password_label),
            enabled = !is_loading,
            visual_transformation = if (confirm_visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboard_actions = KeyboardActions(onDone = { if (can_submit) submit() }),
            trailing_icon = {
                AsterIconButton(
                    icon = if (confirm_visible) TablerIcons.EyeOff else TablerIcons.Eye,
                    content_description = if (confirm_visible) stringResource(R.string.hide_password) else stringResource(R.string.show_password),
                    onClick = { confirm_visible = !confirm_visible },
                    tint = colors.text_muted,
                )
            },
            content_type = ContentType.NewPassword,
            modifier = Modifier.focusRequester(confirm_focus),
        )

        password_hint(password = password, confirm = state.confirm_password.value)

        Spacer(Modifier.height(AsterSpacing.md))

        TurnstileWidget(
            on_token = {
                state.captcha_token.value = it
                captcha_failed = false
            },
            on_error = {
                state.captcha_token.value = null
                captcha_failed = true
            },
            on_expired = {
                state.captcha_token.value = null
                captcha_reset_trigger += 1
            },
            reset_trigger = captcha_reset_trigger,
            show_fallback = false,
        )

        captcha_status_row(
            failed = captcha_failed,
            pending = !captcha_failed && !captcha_ok,
            on_retry = {
                captcha_failed = false
                captcha_reset_trigger += 1
            },
        )

        Spacer(Modifier.height(AsterSpacing.md))

        AsterButton(
            label = stringResource(R.string.continue_action),
            onClick = submit,
            enabled = can_submit,
            is_loading = is_loading,
        )

        Spacer(Modifier.height(AsterSpacing.lg))

        Text(
            text = stringResource(R.string.onboarding_password_note),
            color = colors.text_tertiary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(AsterSpacing.sm))

        terms_agreement_text(
            on_terms_click = on_terms_click,
            on_privacy_click = on_privacy_click,
        )
    }
}

@Composable
internal fun password_hint(password: String, confirm: String) {
    if (password.isEmpty()) return
    val colors = AsterMaterial.colors
    val needs_work = colors.warning
    val (text, icon, tint) = when {
        password.length < 12 -> Triple(R.string.password_hint_length, Icons.Filled.Error, needs_work)
        !password.any { it.isUpperCase() } || !password.any { it.isLowerCase() } ->
            Triple(R.string.password_hint_case, Icons.Filled.Error, needs_work)
        !password.any { it.isDigit() } -> Triple(R.string.password_hint_number, Icons.Filled.Error, needs_work)
        confirm == password -> Triple(R.string.password_hint_good, Icons.Filled.CheckCircle, colors.success)
        password.startsWith(confirm) -> Triple(R.string.password_hint_confirm, Icons.Filled.Info, colors.text_secondary)
        else -> Triple(R.string.error_passwords_no_match, Icons.Filled.Cancel, colors.danger)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text = stringResource(text), color = tint, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun terms_agreement_text(
    on_terms_click: () -> Unit,
    on_privacy_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val template = stringResource(R.string.register_agree_terms)
    val terms = stringResource(R.string.terms_of_service)
    val privacy = stringResource(R.string.privacy_policy)
    val muted_style = SpanStyle(color = colors.text_tertiary)
    val link_style = SpanStyle(color = colors.accent_blue, fontWeight = FontWeight.Medium)

    val annotated = buildAnnotatedString {
        var cursor = 0
        Regex("%([12])\\\$s").findAll(template).forEach { match ->
            withStyle(muted_style) { append(template.substring(cursor, match.range.first)) }
            val is_terms = match.groupValues[1] == "1"
            withLink(
                LinkAnnotation.Clickable(
                    tag = if (is_terms) "terms" else "privacy",
                    styles = TextLinkStyles(style = link_style),
                    linkInteractionListener = { if (is_terms) on_terms_click() else on_privacy_click() },
                ),
            ) {
                append(if (is_terms) terms else privacy)
            }
            cursor = match.range.last + 1
        }
        withStyle(muted_style) { append(template.substring(cursor)) }
    }

    Text(
        text = annotated,
        style = androidx.compose.ui.text.TextStyle(
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun captcha_status_row(
    failed: Boolean,
    pending: Boolean,
    on_retry: () -> Unit,
) {
    val colors = AsterMaterial.colors
    AsterExpandVisibility(
        visible = failed || pending,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(AsterSpacing.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (failed) {
                        stringResource(R.string.captcha_unavailable)
                    } else {
                        stringResource(R.string.captcha_verifying)
                    },
                    color = if (failed) colors.danger else colors.text_tertiary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
                if (failed) {
                    Text(
                        text = stringResource(R.string.captcha_retry),
                        color = colors.accent_blue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = on_retry),
                    )
                }
            }
        }
    }
}
