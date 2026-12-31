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

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.auth.AuthUiState
import org.astermail.android.auth.AuthViewModel
import org.astermail.android.auth.SecurityKeyNfcStatus
import org.astermail.android.auth.SecurityKeySession
import org.astermail.android.auth.SecurityKeyUiState
import org.astermail.android.auth.SignInAddress
import org.astermail.android.auth.open_nfc_settings
import org.astermail.android.auth.open_passkey_settings
import org.astermail.android.auth.request_passkey_assertion
import org.astermail.android.auth.security_key_min_pin_length
import org.astermail.android.auth.security_key_transports
import org.astermail.android.debugtools.debug_build_banner
import org.astermail.android.design.AsterExpandVisibility
import org.astermail.android.design.AsterFadeThrough
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterGhostButton
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.AsterTopBar
import org.astermail.android.design.readable_on
import org.astermail.android.settings.host_activity
import org.astermail.android.ui.common.page_surface
import org.astermail.android.util.ascii_digits
import org.astermail.android.util.latest_code_input

@Composable
fun SignInScreen(
    on_back: () -> Unit,
    on_forgot_password: (email: String) -> Unit,
    on_signed_in: () -> Unit,
    on_register: () -> Unit,
    prefill_email: String = "",
    view_model: AuthViewModel = hiltViewModel(),
) {
    org.astermail.android.ui.common.secure_screen()
    val colors = AsterMaterial.colors
    val state by view_model.ui_state.collectAsStateWithLifecycle()
    val captcha_required by view_model.login_captcha_required.collectAsStateWithLifecycle()
    var captcha_token by remember { mutableStateOf<String?>(null) }
    var captcha_failed by remember { mutableStateOf(false) }
    var captcha_reset_trigger by remember { mutableStateOf(0) }
    var submitted_captcha_token by remember { mutableStateOf<String?>(null) }
    val captcha_relay = remember { SignInCaptchaRelay() }
    val fresh_captcha: suspend () -> String? = {
        captcha_relay.next {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                captcha_token = null
                captcha_reset_trigger += 1
            }
        }
    }

    val prefill = remember(prefill_email) {
        org.astermail.android.auth.SignInAddress.split_prefill(prefill_email)
    }
    var email by rememberSaveable(prefill_email) { mutableStateOf(prefill?.first ?: prefill_email) }
    var email_domain by rememberSaveable(prefill_email) { mutableStateOf(prefill?.second ?: "astermail.org") }
    var domain_explicit by rememberSaveable(prefill_email) { mutableStateOf(prefill != null) }
    var password by remember { mutableStateOf("") }
    var password_visible by remember { mutableStateOf(false) }
    var remember_me by rememberSaveable { mutableStateOf(true) }
    val email_focus = remember { FocusRequester() }
    val password_focus = remember { FocusRequester() }
    val keyboard_controller = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    var cached_totp_challenge by remember {
        mutableStateOf<org.astermail.android.auth.TotpChallenge?>(null)
    }
    var signed_in_fired by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        val spent_token = submitted_captcha_token
        if (state !is AuthUiState.Loading && spent_token != null) {
            submitted_captcha_token = null
            captcha_relay.fail()
            captcha_token = null
            captcha_reset_trigger += 1
        }
        when (state) {
            is AuthUiState.Success -> if (!signed_in_fired) { signed_in_fired = true; on_signed_in() }
            is AuthUiState.TotpChallenge -> cached_totp_challenge = (state as AuthUiState.TotpChallenge).challenge
            is AuthUiState.Error -> {
                if ((state as AuthUiState.Error).restart_login) {
                    cached_totp_challenge = null
                    password = ""
                }
                if (captcha_required && spent_token == null) {
                    captcha_token = null
                    captcha_reset_trigger += 1
                }
            }
            else -> Unit
        }
    }

    val is_loading = state is AuthUiState.Loading
    val error_message = (state as? AuthUiState.Error)?.message
    val captcha_ok = !captcha_required || !captcha_token.isNullOrBlank()
    val can_submit = email.isNotBlank() && password.isNotBlank() && captcha_ok && !is_loading

    val submit: () -> Unit = {
        if (can_submit) {
            keyboard_controller?.hide()
            val addresses = org.astermail.android.auth.SignInAddress.candidates(email, email_domain, domain_explicit)
            submitted_captcha_token = captcha_token
            view_model.submit_login(
                addresses.first(),
                password,
                captcha_token,
                remember_me,
                other_addresses = addresses.drop(1),
                fresh_captcha = fresh_captcha,
            )
        }
    }

    val open_forgot_password: () -> Unit = {
        on_forgot_password(SignInAddress.recovery_prefill(email, email_domain, domain_explicit))
    }

    if (state is AuthUiState.AccountSuspended) {
        account_suspended_screen(on_back = { view_model.reset_state() })
        return
    }

    val guard_view_model: org.astermail.android.ui.guard.GuardSignInViewModel = hiltViewModel()
    var guard_restored by remember { mutableStateOf(guard_view_model.restore_pending()) }
    val guard_challenge = (state as? AuthUiState.GuardRequired)?.challenge
    if (guard_challenge != null || guard_restored) {
        org.astermail.android.ui.guard.guard_sign_in_host(
            view_model = guard_view_model,
            challenge = guard_challenge,
            on_done = { view_model.guard_signed_in() },
            on_back = {
                guard_view_model.cancel()
                guard_restored = false
                if (guard_challenge != null) view_model.cancel_guard(guard_challenge) else view_model.reset_state()
            },
        )
        return
    }

    val active_totp_challenge = cached_totp_challenge
    BackHandler {
        if (active_totp_challenge != null) {
            if (view_model.cancel_totp(active_totp_challenge)) cached_totp_challenge = null
        } else {
            on_back()
        }
    }
    if (active_totp_challenge != null) {
        TotpVerifyScreen(
            challenge = active_totp_challenge,
            view_model = view_model,
            on_back = {
                if (view_model.cancel_totp(active_totp_challenge)) cached_totp_challenge = null
            },
            on_reset_with_recovery_code = {
                if (view_model.cancel_totp(active_totp_challenge)) cached_totp_challenge = null
                open_forgot_password()
            },
        )
        return
    }

    val fields = SignInFieldState(
        email = email,
        password = password,
        password_visible = password_visible,
        email_domain = email_domain,
        error_message = error_message,
        is_loading = is_loading,
        can_submit = can_submit,
        captcha_required = captcha_required,
        captcha_failed = captcha_failed,
        captcha_pending = captcha_required && !captcha_failed && captcha_token.isNullOrBlank(),
        captcha_reset_trigger = captcha_reset_trigger,
        remember_me = remember_me,
    )
    val callbacks = SignInCallbacks(
        on_email_change = { raw ->
            val at_index = raw.indexOf('@')
            val matched = if (at_index != -1) {
                val domain_part = raw.substring(at_index + 1).lowercase()
                when {
                    domain_part == "astermail.org" || domain_part.endsWith(".astermail.org") -> "astermail.org"
                    domain_part == "aster.cx" || domain_part.endsWith(".aster.cx") -> "aster.cx"
                    domain_part == "aster.me" || domain_part.endsWith(".aster.me") -> "aster.me"
                    else -> null
                }
            } else {
                null
            }
            if (matched != null) {
                email_domain = matched
                domain_explicit = true
                email = raw.substring(0, at_index)
            } else {
                email = raw
            }
            if (state is AuthUiState.Error) view_model.reset_state()
        },
        on_password_change = {
            password = it
            if (state is AuthUiState.Error) view_model.reset_state()
        },
        on_toggle_password_visible = { password_visible = !password_visible },
        on_toggle_remember_me = { remember_me = !remember_me },
        on_domain_select = {
            email_domain = it
            domain_explicit = true
        },
        on_submit = submit,
        on_captcha_token = {
            captcha_failed = false
            if (!captcha_relay.offer(it)) captcha_token = it
        },
        on_captcha_error = {
            captcha_token = null
            captcha_failed = true
            captcha_relay.fail()
        },
        on_captcha_expired = {
            captcha_token = null
            captcha_reset_trigger += 1
        },
        on_captcha_retry = {
            captcha_failed = false
            captcha_reset_trigger += 1
        },
        on_forgot_password = open_forgot_password,
        on_register = on_register,
    )

    sign_in_layout(fields, callbacks, email_focus, password_focus, on_back)
}

@Composable
internal fun sign_in_layout(
    fields: SignInFieldState,
    callbacks: SignInCallbacks,
    email_focus: FocusRequester,
    password_focus: FocusRequester,
    on_back: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AsterTopBar(
                title = "",
                on_back = on_back,
            )

            auth_centered_column {
                Image(
                    painter = org.astermail.android.ui.common.cached_raster_painter(R.drawable.aster_wordmark),
                    contentDescription = null,
                    modifier = Modifier.height(auth_logo_height),
                )

                Spacer(Modifier.height(AsterSpacing.xxxl))

                aster_variant_body(fields, callbacks, email_focus, password_focus)
            }
        }

        debug_build_banner()
    }
}

internal data class SignInFieldState(
    val email: String,
    val password: String,
    val password_visible: Boolean,
    val email_domain: String,
    val error_message: String?,
    val is_loading: Boolean,
    val can_submit: Boolean,
    val captcha_required: Boolean,
    val captcha_failed: Boolean,
    val captcha_pending: Boolean,
    val captcha_reset_trigger: Int,
    val remember_me: Boolean,
)

internal class SignInCallbacks(
    val on_email_change: (String) -> Unit,
    val on_password_change: (String) -> Unit,
    val on_toggle_password_visible: () -> Unit,
    val on_toggle_remember_me: () -> Unit,
    val on_domain_select: (String) -> Unit,
    val on_submit: () -> Unit,
    val on_forgot_password: () -> Unit,
    val on_register: () -> Unit,
    val on_captcha_token: (String) -> Unit,
    val on_captcha_error: (String) -> Unit,
    val on_captcha_expired: () -> Unit,
    val on_captcha_retry: () -> Unit,
)

@Composable
private fun aster_variant_body(
    fields: SignInFieldState,
    cb: SignInCallbacks,
    email_focus: FocusRequester,
    password_focus: FocusRequester,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.sign_in_title),
            color = colors.text_primary,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.3).sp,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(AsterSpacing.sm))

        Text(
            text = fields.error_message ?: stringResource(R.string.sign_in_subtitle),
            color = if (fields.error_message != null) colors.danger else colors.text_secondary,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )

        Spacer(Modifier.height(AsterSpacing.xl))

        AsterTextField(
            value = fields.email,
            onValueChange = cb.on_email_change,
            label = stringResource(R.string.username),
            placeholder = stringResource(R.string.username_placeholder),
            enabled = !fields.is_loading,
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
            keyboard_actions = KeyboardActions(
                onNext = { password_focus.requestFocus() },
            ),
            trailing_icon = {
                domain_picker(
                    selected = fields.email_domain,
                    options = SignInAddress.menu_domains,
                    on_select = cb.on_domain_select,
                )
            },
            content_type = ContentType.Username,
            modifier = Modifier.focusRequester(email_focus),
        )

        Spacer(Modifier.height(AsterSpacing.lg))

        AsterTextField(
            value = fields.password,
            onValueChange = cb.on_password_change,
            label = stringResource(R.string.password),
            placeholder = stringResource(R.string.password_placeholder),
            enabled = !fields.is_loading,
            visual_transformation = if (fields.password_visible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboard_options = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboard_actions = KeyboardActions(
                onDone = { cb.on_submit() },
            ),
            trailing_icon = {
                AsterIconButton(
                    icon = if (fields.password_visible) TablerIcons.EyeOff else TablerIcons.Eye,
                    content_description = stringResource(if (fields.password_visible) R.string.hide_password else R.string.show_password),
                    onClick = cb.on_toggle_password_visible,
                    tint = colors.text_muted,
                )
            },
            content_type = ContentType.Password,
            modifier = Modifier.focusRequester(password_focus),
        )

        Spacer(Modifier.height(AsterSpacing.xs))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            val forgot_press = remember { MutableInteractionSource() }
            val is_forgot_pressed by forgot_press.collectIsPressedAsState()
            Text(
                text = stringResource(R.string.forgot_password),
                textDecoration = if (is_forgot_pressed) TextDecoration.Underline else null,
                color = colors.text_secondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable(
                        interactionSource = forgot_press,
                        indication = null,
                        enabled = !fields.is_loading,
                        onClick = cb.on_forgot_password,
                    )
                    .padding(horizontal = AsterSpacing.xs, vertical = AsterSpacing.md),
            )
        }

        keep_signed_in_row(
            checked = fields.remember_me,
            enabled = !fields.is_loading,
            on_toggle = cb.on_toggle_remember_me,
        )

        Spacer(Modifier.height(AsterSpacing.lg))

        if (fields.captcha_required) {
            TurnstileWidget(
                on_token = cb.on_captcha_token,
                on_error = cb.on_captcha_error,
                on_expired = cb.on_captcha_expired,
                reset_trigger = fields.captcha_reset_trigger,
                show_fallback = false,
            )
            captcha_status_row(
                failed = fields.captcha_failed,
                pending = fields.captcha_pending,
                on_retry = cb.on_captcha_retry,
            )
            Spacer(Modifier.height(AsterSpacing.md))
        }

        AsterButton(
            label = stringResource(R.string.sign_in),
            onClick = cb.on_submit,
            enabled = fields.can_submit,
            is_loading = fields.is_loading,
        )

        Spacer(Modifier.height(AsterSpacing.lg))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Text(
                text = stringResource(R.string.no_account_prompt),
                color = colors.text_tertiary,
                fontSize = 14.sp,
            )
            Text(
                text = stringResource(R.string.sign_up),
                color = colors.accent_blue,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(enabled = !fields.is_loading, onClick = cb.on_register),
            )
        }

        Spacer(Modifier.height(AsterSpacing.xxl))
    }
}

@Composable
internal fun TotpVerifyScreen(
    challenge: org.astermail.android.auth.TotpChallenge,
    view_model: AuthViewModel,
    on_back: () -> Unit,
    on_reset_with_recovery_code: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val state by view_model.ui_state.collectAsStateWithLifecycle()
    val totp_available = challenge.available_methods.isEmpty() ||
        challenge.available_methods.contains(second_factor_method_totp)
    val passkey_available = challenge.available_methods.contains(second_factor_method_webauthn)
    val host_activity = remember(context) { context.host_activity() }
    val key_transports = remember(context) { security_key_transports(context) }
    val key_session = remember(host_activity) { host_activity?.let { SecurityKeySession(it) } }
    val idle_key_state = remember { MutableStateFlow<SecurityKeyUiState>(SecurityKeyUiState.Idle) }
    val key_state by (key_session?.state ?: idle_key_state).collectAsStateWithLifecycle()
    val security_key_available = passkey_available && key_session != null && key_transports.any
    var method by rememberSaveable {
        mutableStateOf(default_second_factor_method(totp_available, passkey_available))
    }
    val use_backup = method == second_factor_ui_method_backup
    val use_passkey = method == second_factor_ui_method_passkey
    val use_security_key = method == second_factor_ui_method_security_key && security_key_available
    val key_active = key_state != SecurityKeyUiState.Idle
    var code by remember { mutableStateOf("") }
    var key_pin by remember { mutableStateOf("") }
    var trust_device by remember { mutableStateOf(false) }
    val is_loading = state is AuthUiState.Loading
    val error_message = (state as? AuthUiState.Error)?.message
    val code_focus = remember { FocusRequester() }
    val is_recovery_code = use_backup && looks_like_recovery_code(code)
    val code_ready = if (use_backup) {
        is_backup_code_length(code.count { it.isLetterOrDigit() })
    } else {
        code.length == 6
    }
    val submit_code: () -> Unit = {
        if (code_ready && !is_loading) {
            view_model.submit_totp(code, challenge, trust_device, use_backup_code = use_backup)
        }
    }
    val submit_security_key: (Boolean) -> Unit = { from_fallback ->
        val session = key_session
        if (session != null) {
            view_model.submit_security_key(challenge, trust_device) { prepare, origin ->
                session.assert(prepare, origin, from_fallback)
            }
        }
    }
    val submit_key_pin: () -> Unit = {
        if (key_pin.length >= security_key_min_pin_length) {
            key_session?.submit_pin(key_pin.toCharArray())
            key_pin = ""
        }
    }
    val submit_passkey: () -> Unit = {
        if (!is_loading) {
            val fallback: (() -> Unit)? = if (security_key_available) {
                {
                    method = second_factor_ui_method_security_key
                    submit_security_key(true)
                }
            } else {
                null
            }
            view_model.submit_passkey(challenge, trust_device, on_unavailable = fallback) { options ->
                request_passkey_assertion(host_activity ?: context, options)
            }
        }
    }
    val switch_method: (String) -> Unit = { next ->
        if (state is AuthUiState.Error) view_model.reset_state()
        method = next
    }

    LaunchedEffect(method) {
        code = ""
        if (method == second_factor_ui_method_totp || method == second_factor_ui_method_backup) {
            runCatching { code_focus.requestFocus() }
        }
    }

    LaunchedEffect(key_state) {
        if (key_state !is SecurityKeyUiState.NeedPin) key_pin = ""
    }

    DisposableEffect(key_session) {
        onDispose { key_session?.cancel() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AsterTopBar(title = "", on_back = on_back)

            auth_centered_column(horizontal_alignment = Alignment.Start) {
                Text(
                    text = stringResource(R.string.totp_verify_title),
                    color = colors.text_primary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                AsterFadeThrough(
                    target_state = when {
                        use_passkey -> R.string.totp_passkey_subtitle
                        use_security_key -> R.string.totp_security_key_subtitle
                        use_backup -> R.string.totp_backup_code_subtitle
                        else -> R.string.totp_verify_subtitle
                    },
                    label = "second_factor_subtitle",
                ) { subtitle_res ->
                    Text(
                        text = stringResource(subtitle_res),
                        color = colors.text_tertiary,
                        fontSize = 14.sp,
                    )
                }

                Spacer(Modifier.height(AsterSpacing.xl))

                var held_error by remember { mutableStateOf(error_message) }
                LaunchedEffect(error_message) { if (error_message != null) held_error = error_message }
                AsterExpandVisibility(visible = error_message != null) {
                    Column {
                        error_banner(error_message ?: held_error.orEmpty())
                        if (use_passkey && (state as? AuthUiState.Error)?.passkey_settings == true) {
                            second_factor_method_switch(
                                label = stringResource(R.string.passkey_open_settings),
                                visible = true,
                                enabled = !is_loading,
                                on_click = { open_passkey_settings(context.host_activity() ?: context) },
                            )
                        }
                        Spacer(Modifier.height(AsterSpacing.md))
                    }
                }

                AsterFadeThrough(
                    target_state = when {
                        use_passkey -> second_factor_ui_method_passkey
                        use_security_key -> second_factor_ui_method_security_key
                        else -> second_factor_ui_method_totp
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = "second_factor_method",
                ) { method_area ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (method_area != second_factor_ui_method_totp) {
                            Icon(
                                imageVector = if (method_area == second_factor_ui_method_security_key) TablerIcons.Key else TablerIcons.Fingerprint,
                                contentDescription = null,
                                tint = colors.accent_blue,
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .size(56.dp),
                            )
                            Spacer(Modifier.height(AsterSpacing.md))
                            if (method_area == second_factor_ui_method_security_key && key_active) {
                                security_key_status(
                                    state = key_state,
                                    pin = key_pin,
                                    on_pin_change = { value -> key_pin = value.take(security_key_max_pin_input) },
                                    on_submit_pin = submit_key_pin,
                                    on_open_nfc_settings = { open_nfc_settings(host_activity ?: context) },
                                )
                                Spacer(Modifier.height(AsterSpacing.md))
                            }
                        } else {
                            AsterTextField(
                                value = code,
                                onValueChange = { v ->
                                    code = if (use_backup) {
                                        latest_code_input(v.filter { it.isLetterOrDigit() || it == '-' }, max_code_input_length)
                                    } else {
                                        latest_code_input(ascii_digits(v), 6)
                                    }
                                    if (state is AuthUiState.Error) view_model.reset_state()
                                },
                                label = if (use_backup) {
                                    stringResource(R.string.totp_backup_code_label)
                                } else {
                                    stringResource(R.string.totp_code_label)
                                },
                                keyboard_options = if (use_backup) {
                                    code_keyboard_options()
                                } else {
                                    KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done)
                                },
                                keyboard_actions = KeyboardActions(
                                    onDone = { submit_code() },
                                ),
                                leading_icon = {
                                    Icon(
                                        imageVector = TablerIcons.Lock,
                                        contentDescription = null,
                                        tint = colors.text_muted,
                                    )
                                },
                                modifier = Modifier.focusRequester(code_focus),
                            )

                            AsterExpandVisibility(visible = is_recovery_code) {
                                Column {
                                    Spacer(Modifier.height(AsterSpacing.sm))
                                    Text(
                                        text = stringResource(R.string.totp_recovery_code_detected),
                                        color = colors.danger,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                            AsterExpandVisibility(visible = use_backup && !is_recovery_code) {
                                Column {
                                    Spacer(Modifier.height(AsterSpacing.sm))
                                    Text(
                                        text = stringResource(R.string.totp_backup_code_hint),
                                        color = colors.text_tertiary,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(AsterSpacing.md))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !is_loading) { trust_device = !trust_device },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                        Checkbox(
                            checked = trust_device,
                            onCheckedChange = { trust_device = it },
                            enabled = !is_loading,
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.accent_blue,
                                uncheckedColor = colors.text_muted,
                            ),
                        )
                    }
                    Spacer(Modifier.width(AsterSpacing.sm))
                    Text(
                        text = stringResource(R.string.totp_trust_device),
                        color = colors.text_secondary,
                        fontSize = 14.sp,
                    )
                }

                Spacer(Modifier.height(AsterSpacing.md))

                if (use_passkey) {
                    AsterButton(
                        label = stringResource(R.string.totp_passkey_button),
                        onClick = submit_passkey,
                        enabled = !is_loading,
                        is_loading = is_loading,
                    )
                } else if (use_security_key && key_state is SecurityKeyUiState.NeedPin) {
                    AsterButton(
                        label = stringResource(R.string.action_continue),
                        onClick = submit_key_pin,
                        enabled = key_pin.length >= security_key_min_pin_length,
                    )
                    Spacer(Modifier.height(AsterSpacing.sm))
                    AsterSecondaryButton(
                        label = stringResource(R.string.cancel),
                        onClick = { key_session.cancel() },
                    )
                } else if (use_security_key && key_active) {
                    AsterSecondaryButton(
                        label = stringResource(R.string.cancel),
                        onClick = { key_session.cancel() },
                    )
                } else if (use_security_key) {
                    AsterButton(
                        label = stringResource(R.string.totp_security_key_button),
                        onClick = { if (!is_loading) submit_security_key(false) },
                        enabled = !is_loading,
                        is_loading = is_loading,
                    )
                } else if (is_recovery_code) {
                    AsterButton(
                        label = stringResource(R.string.totp_reset_with_recovery_code),
                        onClick = on_reset_with_recovery_code,
                        enabled = !is_loading,
                    )
                } else {
                    AsterButton(
                        label = stringResource(R.string.totp_verify_button),
                        onClick = submit_code,
                        enabled = code_ready && !is_loading,
                        is_loading = is_loading,
                    )
                }

                second_factor_method_switch(
                    label = stringResource(R.string.totp_use_passkey),
                    visible = passkey_available && !use_passkey,
                    enabled = !is_loading,
                    on_click = { switch_method(second_factor_ui_method_passkey) },
                )
                second_factor_method_switch(
                    label = stringResource(R.string.totp_use_security_key),
                    visible = security_key_available && !use_security_key,
                    enabled = !is_loading && !key_active,
                    on_click = { switch_method(second_factor_ui_method_security_key) },
                )
                second_factor_method_switch(
                    label = stringResource(R.string.totp_use_authenticator),
                    visible = totp_available && method != second_factor_ui_method_totp,
                    enabled = !is_loading,
                    on_click = { switch_method(second_factor_ui_method_totp) },
                )
                second_factor_method_switch(
                    label = stringResource(R.string.totp_use_backup_code),
                    visible = totp_available && !use_backup,
                    enabled = !is_loading,
                    on_click = { switch_method(second_factor_ui_method_backup) },
                )

                if (!totp_available) {
                    Spacer(Modifier.height(AsterSpacing.lg))
                    Text(
                        text = stringResource(R.string.totp_passkey_only_recovery_hint),
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                    )
                    second_factor_method_switch(
                        label = stringResource(R.string.totp_reset_with_recovery_code),
                        visible = true,
                        enabled = !is_loading,
                        on_click = on_reset_with_recovery_code,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.security_key_status(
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
private fun ColumnScope.second_factor_method_switch(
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

private const val second_factor_method_totp = "totp"
private const val second_factor_method_webauthn = "webauthn"
private const val second_factor_ui_method_passkey = "passkey"
private const val second_factor_ui_method_security_key = "security_key"
private const val security_key_max_pin_input = 63
private const val second_factor_ui_method_totp = "totp"
private const val second_factor_ui_method_backup = "backup"

internal fun default_second_factor_method(totp_available: Boolean, passkey_available: Boolean): String = when {
    totp_available -> second_factor_ui_method_totp
    passkey_available -> second_factor_ui_method_passkey
    else -> second_factor_ui_method_backup
}

private const val recovery_code_prefix = "ASTER"
private const val max_code_input_length = 32

private fun is_backup_code_length(length: Int): Boolean = length == 8 || length == 12

internal fun looks_like_recovery_code(value: String): Boolean {
    val normalized = value.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
    return normalized.startsWith(recovery_code_prefix) && normalized.length > 12
}

@Composable
internal fun error_banner(message: String) {
    val colors = AsterMaterial.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = colors.danger,
                shape = AsterShapes.island,
            )
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
    ) {
        Text(
            text = message,
            color = readable_on(colors.danger),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun keep_signed_in_row(
    checked: Boolean,
    enabled: Boolean,
    on_toggle: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = { on_toggle() },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = androidx.compose.material3.CheckboxDefaults.colors(
                checkedColor = colors.accent_blue,
                uncheckedColor = colors.text_muted,
            ),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(
            text = stringResource(R.string.keep_me_signed_in),
            color = colors.text_secondary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
