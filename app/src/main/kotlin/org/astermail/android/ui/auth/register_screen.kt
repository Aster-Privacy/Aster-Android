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
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import org.astermail.android.auth.AuthUiState
import org.astermail.android.auth.AuthViewModel
import org.astermail.android.auth.signup_domain_selection
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.aster_shared_axis_slide_px
import org.astermail.android.design.aster_shared_axis_x
import org.astermail.android.ui.common.page_surface

@Composable
fun RegisterScreen(
    on_back: () -> Unit,
    on_registered: (destination: String?) -> Unit,
    on_sign_in: () -> Unit,
    on_terms_click: () -> Unit,
    on_privacy_click: () -> Unit,
    on_upgrade: () -> Unit = on_sign_in,
    view_model: AuthViewModel = hiltViewModel(),
) {
    val colors = AsterMaterial.colors
    val state = remember_register_flow_state()
    val context = LocalContext.current
    val auth_state by view_model.ui_state.collectAsStateWithLifecycle()
    val recovery_codes by view_model.recovery_codes.collectAsStateWithLifecycle()
    val recovery_backup_failed by view_model.recovery_backup_failed.collectAsStateWithLifecycle()
    val is_retrying_recovery_backup by view_model.is_retrying_recovery_backup.collectAsStateWithLifecycle()
    val is_checking_username by view_model.is_checking_username.collectAsStateWithLifecycle()
    val extended_wait by view_model.registration_extended_wait.collectAsStateWithLifecycle()

    val signup_domains by view_model.signup_domains.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { view_model.load_signup_domains() }

    LaunchedEffect(signup_domains, state.step.value) {
        if (state.step.value == RegisterStep.email) {
            state.email_domain.value = signup_domain_selection(
                state.email_domain.value,
                state.email_domain_chosen.value,
                signup_domains,
            )
        }
    }

    LaunchedEffect(recovery_codes) {
        if (recovery_codes != null && state.step.value == RegisterStep.generating) {
            mark_signed_up_now(context)
            state.step.value = RegisterStep.recovery_key
        }
    }

    LaunchedEffect(auth_state) {
        val failure = auth_state as? AuthUiState.Error
        if (failure != null && state.step.value == RegisterStep.generating) {
            state.captcha_token.value = null
            state.step.value = when {
                failure.install_limit -> RegisterStep.install_limit
                failure.username_taken -> RegisterStep.email
                else -> RegisterStep.password
            }
        }
    }

    LaunchedEffect(Unit) {
        snapshotFlow { state.username.value to state.email_domain.value }
            .drop(1)
            .collect {
                if ((view_model.ui_state.value as? AuthUiState.Error)?.username_taken == true) {
                    view_model.reset_state()
                }
            }
    }

    LaunchedEffect(Unit) {
        if (state.step.value == RegisterStep.recovery_key && recovery_codes == null) {
            state.step.value = RegisterStep.plan
        }
        val orphaned_generating = state.step.value == RegisterStep.generating &&
            auth_state !is AuthUiState.Loading &&
            recovery_codes == null
        if (orphaned_generating) {
            state.captcha_token.value = null
            view_model.reset_state()
            state.step.value = RegisterStep.password
        }
    }

    val is_loading = auth_state is AuthUiState.Loading
    val error_message = (auth_state as? AuthUiState.Error)?.takeIf { !it.install_limit }?.message
    val username_error_message = (auth_state as? AuthUiState.Error)?.takeIf { it.username_taken }?.message
    val previous_step = previous_register_step(state.step.value)
    val can_go_back = state.step.value == RegisterStep.email || previous_step != null

    val handle_back: () -> Unit = {
        when (state.step.value) {
            RegisterStep.email -> on_back()
            RegisterStep.password -> {
                view_model.reset_state()
                state.step.value = RegisterStep.email
            }
            RegisterStep.install_limit -> {
                view_model.reset_state()
                state.step.value = RegisterStep.password
            }
            else -> previous_register_step(state.step.value)?.let { state.step.value = it }
        }
    }

    BackHandler(enabled = can_go_back && !is_loading) { handle_back() }
    BackHandler(enabled = !can_go_back || is_loading) { }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            onboarding_header(
                show_back = can_go_back && !is_loading,
                on_back = handle_back,
            )

            val reduce_motion = aster_reduce_motion()
            val slide_px = aster_shared_axis_slide_px()
            AnimatedContent(
                targetState = state.step.value,
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                transitionSpec = {
                    aster_shared_axis_x(
                        forward = targetState.ordinal > initialState.ordinal,
                        slide_px = slide_px,
                        reduce_motion = reduce_motion,
                    )
                },
                label = "register_step",
            ) { step ->
                when (step) {
                    RegisterStep.email -> RegisterUsernameStep(
                        state = state,
                        domain_options = signup_domains,
                        error_message = username_error_message,
                        is_checking = is_checking_username,
                        on_next = {
                            state.email_domain_chosen.value = true
                            view_model.check_username_availability(
                                state.username.value,
                                state.email_domain.value,
                            ) {
                                state.step.value = RegisterStep.password
                            }
                        },
                        on_sign_in = on_sign_in,
                    )
                    RegisterStep.password -> RegisterPasswordStep(
                        state = state,
                        error_message = error_message,
                        is_loading = is_loading,
                        on_next = {
                            val full_email = "${state.username.value.trim().trim('.')}@${state.email_domain.value}"
                            state.step.value = RegisterStep.generating
                            view_model.submit_register(
                                full_email,
                                state.password.value,
                                state.confirm_password.value,
                                state.captcha_token.value,
                                state.remember_me.value,
                                state.display_name.value.trim().takeIf { it.isNotEmpty() },
                            )
                        },
                        on_sign_in = on_sign_in,
                        on_terms_click = on_terms_click,
                        on_privacy_click = on_privacy_click,
                    )
                    RegisterStep.generating -> RegisterGeneratingStep(extended_wait = extended_wait)
                    RegisterStep.recovery_key -> RegisterRecoveryStep(
                        codes = recovery_codes.orEmpty(),
                        account_email = "${state.username.value.trim().trim('.')}@${state.email_domain.value}",
                        backup_failed = recovery_backup_failed,
                        is_retrying_backup = is_retrying_recovery_backup,
                        on_retry_backup = { view_model.retry_recovery_backup() },
                        on_continue = {
                            view_model.consume_recovery_codes()
                            state.step.value = RegisterStep.plan
                        },
                    )
                    RegisterStep.plan -> RegisterPlanStep(
                        on_continue = { on_registered(null) },
                    )
                    RegisterStep.install_limit -> InstallAccountLimitScreen(
                        on_sign_in = {
                            view_model.reset_state()
                            on_sign_in()
                        },
                        on_upgrade = {
                            view_model.reset_state()
                            on_upgrade()
                        },
                        on_back = handle_back,
                    )
                }
            }
        }
    }
}
