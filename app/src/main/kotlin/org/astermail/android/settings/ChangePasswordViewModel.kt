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

package org.astermail.android.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.api.totp.TotpApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.mail.LockedSentMailStore
import org.astermail.android.storage.SessionKeyStore

data class ChangePasswordUiState(
    val current_password: String = "",
    val new_password: String = "",
    val confirm_password: String = "",
    val totp_code: String = "",
    val totp_enabled: Boolean = false,
    val show_current: Boolean = false,
    val show_new: Boolean = false,
    val show_confirm: Boolean = false,
    val is_submitting: Boolean = false,
    val error: String? = null,
    val success: Boolean = false,
    val notice: String? = null,
    val held: org.astermail.android.guard.guard_held_notice? = null,
)

@HiltViewModel
class ChangePasswordViewModel @Inject constructor(
    private val auth_repository: AuthRepository,
    private val session_key_store: SessionKeyStore,
    private val locked_sent_mail_store: LockedSentMailStore,
    @ApplicationContext private val context: Context,
    private val totp_api: TotpApi,
    private val security_api: org.astermail.android.api.security.SecurityApi,
) : ViewModel() {

    private val _state = MutableStateFlow(ChangePasswordUiState())
    val state: StateFlow<ChangePasswordUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { totp_api.status() }.onSuccess { status ->
                if (status.enabled) _state.value = _state.value.copy(totp_enabled = true)
            }
        }
    }

    fun set_totp_code(value: String) {
        _state.value = _state.value.copy(
            totp_code = value.uppercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() || it == '-' }.take(14),
            error = null,
            success = false,
        )
    }

    fun set_current(value: String) {
        _state.value = _state.value.copy(current_password = value, error = null, success = false)
    }

    fun set_new(value: String) {
        _state.value = _state.value.copy(new_password = value, error = null, success = false)
    }

    fun set_confirm(value: String) {
        _state.value = _state.value.copy(confirm_password = value, error = null, success = false)
    }

    fun toggle_show_current() {
        _state.value = _state.value.copy(show_current = !_state.value.show_current)
    }

    fun toggle_show_new() {
        _state.value = _state.value.copy(show_new = !_state.value.show_new)
    }

    fun toggle_show_confirm() {
        _state.value = _state.value.copy(show_confirm = !_state.value.show_confirm)
    }

    fun submit(get_credential: (suspend (String) -> String)? = null) {
        val s = _state.value
        if (s.is_submitting) return

        if (s.current_password.isBlank()) {
            _state.value = s.copy(error = context.getString(R.string.enter_current_password))
            return
        }
        if (s.new_password.length < 12) {
            _state.value = s.copy(error = context.getString(R.string.new_password_min_length))
            return
        }
        if (!org.astermail.android.auth.meets_password_rules(s.new_password)) {
            _state.value = s.copy(error = context.getString(R.string.onboarding_password_subtitle))
            return
        }
        if (s.new_password.length > 128) {
            _state.value = s.copy(error = context.getString(R.string.new_password_max_length))
            return
        }
        if (s.new_password != s.confirm_password) {
            _state.value = s.copy(error = context.getString(R.string.new_password_mismatch))
            return
        }
        if (s.new_password == s.current_password) {
            _state.value = s.copy(error = context.getString(R.string.new_password_must_differ))
            return
        }

        val code = s.totp_code.trim()
        if (s.totp_enabled && !is_valid_totp_or_backup_code(code)) {
            _state.value = s.copy(error = context.getString(R.string.totp_code_required_error))
            return
        }

        _state.value = s.copy(is_submitting = true, error = null, success = false, held = null)
        viewModelScope.launch {
            val result = auth_repository.change_password(
                s.current_password,
                s.new_password,
                code.takeIf { s.totp_enabled && it.isNotEmpty() },
                get_credential?.let { credential ->
                    { collect_step_up_assertion({ security_api.step_up_assertion_options() }, credential) }
                },
            )
            result.onSuccess { summary ->
                session_key_store.get_user_id()?.let {
                    locked_sent_mail_store.record(it, summary.locked_after_reseal(), summary.is_complete)
                }
                val notice = when {
                    summary.failed > 0 -> context.getString(R.string.password_change_background_reencrypt_failed)
                    summary.unreadable > 0 -> context.resources.getQuantityString(
                        R.plurals.password_change_sent_mail_locked,
                        summary.unreadable,
                        summary.unreadable,
                    )
                    else -> null
                }
                _state.value = ChangePasswordUiState(success = notice == null, notice = notice)
            }.onFailure { t ->
                val held = org.astermail.android.guard.guard_held_of(t)
                if (held != null) {
                    _state.value = _state.value.copy(is_submitting = false, held = held, error = null)
                    return@onFailure
                }
                val needs_code = reauth_demand_of(t) == ReauthDemand.totp_code
                _state.value = _state.value.copy(
                    totp_enabled = _state.value.totp_enabled || needs_code,
                    totp_code = "",
                    is_submitting = false,
                    error = if (t is org.astermail.android.api.ApiError.Conflict && t.code == "VAULT_CHANGED") {
                        context.getString(R.string.error_key_continuity_required)
                    } else {
                        key_check_error_text(context, t)
                            ?: org.astermail.android.localized_api_error(context, t, context.getString(R.string.failed_change_password))
                    },
                )
            }
        }
    }

    fun reset() {
        _state.value = ChangePasswordUiState()
    }
}
