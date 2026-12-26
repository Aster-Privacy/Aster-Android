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
package org.astermail.android.accountlink

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.settings.ReauthDemand
import org.astermail.android.settings.ReauthPrompt
import org.astermail.android.settings.Reauthorized
import org.astermail.android.settings.outcome_unless_reauth
import org.astermail.android.settings.reauth_demand_of
import org.astermail.android.settings.reauthorize

data class AccountLinkUiState(
    val linking: Boolean = false,
    val reauth: ReauthPrompt? = null,
    val finished: Boolean = false,
    val return_to_caller: Boolean = false,
)

@HiltViewModel
class AccountLinkViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val linker: AccountLinker,
    private val reauth: AccountLinkReauth,
) : ViewModel() {
    private val approvals = AccountLinkApprovals.shared
    private val _state = MutableStateFlow(AccountLinkUiState())
    val state: StateFlow<AccountLinkUiState> = _state.asStateFlow()

    fun confirm(request_id: String) {
        val current = _state.value
        if (current.linking || current.finished || current.reauth != null) return
        val request = approvals.request_for(request_id) ?: return expire()
        _state.value = AccountLinkUiState(linking = true)
        viewModelScope.launch {
            val failure = try {
                withContext(Dispatchers.IO) { linker.link(request) }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                t
            }
            val demand = failure?.let { reauth_demand_of(it) }
            if (demand == null) {
                finish(request_id, failure)
            } else {
                _state.value = AccountLinkUiState(
                    reauth = ReauthPrompt(needs_code = demand == ReauthDemand.totp_code),
                )
            }
        }
    }

    fun confirm_reauth(
        request_id: String,
        password: String,
        totp_code: String?,
        get_credential: suspend (String) -> String,
    ) {
        val prompt = _state.value.reauth?.takeIf { !it.busy } ?: return
        val request = approvals.request_for(request_id) ?: return expire()
        val busy = prompt.copy(busy = true, error = null)
        _state.value = AccountLinkUiState(linking = true, reauth = busy)
        viewModelScope.launch {
            val outcome = reauthorize(
                context = context,
                prompt = busy,
                password = password,
                totp_code = totp_code,
                derive_password_hash = { reauth.password_hash(request.account_id, it) },
                load_key_options = { reauth.key_options(request.account_id) },
                get_credential = get_credential,
                call = { proof ->
                    outcome_unless_reauth { withContext(Dispatchers.IO) { linker.link(request, proof) } }
                },
            )
            when (outcome) {
                is Reauthorized.Retry -> _state.value = AccountLinkUiState(reauth = outcome.prompt)
                is Reauthorized.Done -> finish(request_id, outcome.value.exceptionOrNull())
            }
        }
    }

    fun decline(request_id: String) {
        val current = _state.value
        if (current.linking || current.finished) return
        approvals.decline(request_id)
        _state.value = AccountLinkUiState(finished = true, return_to_caller = true)
    }

    private fun finish(request_id: String, failure: Throwable?) {
        approvals.finish(request_id, failure?.let { account_link_error_of(it) })
        _state.value = AccountLinkUiState(finished = true, return_to_caller = true)
    }

    private fun expire() {
        _state.value = AccountLinkUiState(finished = true)
    }
}
