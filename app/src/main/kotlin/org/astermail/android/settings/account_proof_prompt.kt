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
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.ui.settings.detail.reauth_dialog

class account_proof_ask(
    val account: String?,
    val purpose: String,
    val call: suspend (ReauthProofRequest) -> Unit,
)

object account_proof_prompts {
    private val waiting = MutableStateFlow<List<account_proof_ask>>(emptyList())
    private val dismissed = java.util.Collections.synchronizedSet(mutableSetOf<Pair<String?, String>>())
    val pending: StateFlow<List<account_proof_ask>> = waiting

    fun ask(account: String?, purpose: String, call: suspend (ReauthProofRequest) -> Unit) {
        if ((account to purpose) in dismissed) return
        val next = account_proof_ask(account, purpose, call)
        waiting.update { queue -> queue.filterNot { it.account == account && it.purpose == purpose } + next }
    }

    fun drop(account: String?, purpose: String) {
        waiting.update { queue -> queue.filterNot { it.account == account && it.purpose == purpose } }
    }

    suspend fun serve(account: String?, proof: ReauthProofRequest) {
        while (true) {
            val next = waiting.value.firstOrNull { it.account == account } ?: return
            next.call(proof)
            waiting.update { queue -> queue.filterNot { it === next } }
        }
    }

    fun dismiss(account: String?) {
        waiting.value.filter { it.account == account }.forEach { dismissed.add(account to it.purpose) }
        waiting.update { queue -> queue.filterNot { it.account == account } }
    }

    fun clear() {
        dismissed.clear()
        waiting.value = emptyList()
    }
}

@HiltViewModel
class AccountProofViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth_repository: AuthRepository,
    private val security_api: SecurityApi,
) : ViewModel() {
    private val mutable_prompt = MutableStateFlow(ReauthPrompt())
    val prompt: StateFlow<ReauthPrompt> = mutable_prompt

    fun dismiss() {
        account_proof_prompts.pending.value.firstOrNull()?.let { account_proof_prompts.dismiss(it.account) }
        mutable_prompt.value = ReauthPrompt()
    }

    fun confirm(password: String, totp_code: String?, get_credential: suspend (String) -> String) {
        val current = mutable_prompt.value
        val account = (account_proof_prompts.pending.value.firstOrNull() ?: return).account
        if (current.busy) return
        mutable_prompt.value = current.copy(busy = true, error = null)
        viewModelScope.launch {
            val reauthorized = reauthorize(
                context = context,
                prompt = current,
                password = password,
                totp_code = totp_code,
                derive_password_hash = { auth_repository.derive_password_hash_b64(it) },
                load_key_options = { security_api.step_up_assertion_options() },
                get_credential = get_credential,
                call = { proof -> account_proof_prompts.serve(account, proof) },
            )
            when (reauthorized) {
                is Reauthorized.Retry -> mutable_prompt.update { reauthorized.prompt }
                is Reauthorized.Done -> mutable_prompt.value = ReauthPrompt()
            }
        }
    }
}

@Composable
fun account_proof_prompt_host() {
    if (account_proof_prompts.pending.collectAsStateWithLifecycle().value.isEmpty()) return
    val vm: AccountProofViewModel = hiltViewModel()
    val prompt = vm.prompt.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    reauth_dialog(
        title = stringResource(R.string.confirm_its_you),
        message = stringResource(R.string.enter_account_password),
        confirm_label = stringResource(R.string.continue_action),
        prompt = prompt,
        on_dismiss = { vm.dismiss() },
        on_confirm = { password, code ->
            val host = context.host_activity() ?: context
            vm.confirm(
                password = password,
                totp_code = code,
                get_credential = { json -> org.astermail.android.auth.request_passkey_json(host, json) },
            )
        },
    )
}
