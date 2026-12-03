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

package org.astermail.android.shared_mailbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.SharedMailboxInfo
import org.astermail.android.crypto.SharedMailboxGrant
import org.astermail.android.crypto.SharedMailboxGrantFailure
import org.astermail.android.crypto.SharedMailboxGrantResult
import org.astermail.android.storage.SessionKeyStore

enum class SharedMailboxBlock { NEEDS_ROTATION, NOT_ACTIVE, NO_GRANT }

fun shared_mailbox_block(info: SharedMailboxInfo): SharedMailboxBlock? = when {
    info.status != "active" -> SharedMailboxBlock.NOT_ACTIVE
    info.rotation_required -> SharedMailboxBlock.NEEDS_ROTATION
    info.my_grant == null -> SharedMailboxBlock.NO_GRANT
    else -> null
}

fun shared_mailbox_address(info: SharedMailboxInfo): String = "${info.username}@${info.email_domain}"

enum class SharedMailboxOpenFailure { UNREADABLE, WRONG_MAILBOX, PENDING_SETUP, KEYS_LOCKED }

data class SharedMailboxesState(
    val is_loading: Boolean = true,
    val load_failed: Boolean = false,
    val mailboxes: List<SharedMailboxInfo> = emptyList(),
    val open_failure: SharedMailboxOpenFailure? = null,
)

@HiltViewModel
class SharedMailboxesViewModel @Inject constructor(
    private val family_api: FamilyApi,
    private val session_key_store: SessionKeyStore,
) : ViewModel() {

    private val _state = MutableStateFlow(SharedMailboxesState())
    val state: StateFlow<SharedMailboxesState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = _state.value.copy(is_loading = true, load_failed = false)
        viewModelScope.launch {
            val result = try {
                family_api.list_shared_mailboxes()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            _state.value = if (result == null) {
                _state.value.copy(is_loading = false, load_failed = true)
            } else {
                _state.value.copy(
                    is_loading = false,
                    load_failed = false,
                    mailboxes = result.mailboxes.filter { it.my_grant != null || shared_mailbox_block(it) != null },
                )
            }
        }
    }

    fun clear_open_failure() {
        _state.value = _state.value.copy(open_failure = null)
    }

    fun open(info: SharedMailboxInfo, on_ready: (email: String, login_secret: String) -> Unit) {
        val grant = info.my_grant ?: return
        viewModelScope.launch {
            val identity_key = session_key_store.get_identity_key()
            val passphrase = session_key_store.get_passphrase()
            if (identity_key == null || passphrase == null) {
                passphrase?.fill(0)
                _state.value = _state.value.copy(open_failure = SharedMailboxOpenFailure.KEYS_LOCKED)
                return@launch
            }
            val chars = String(passphrase, Charsets.UTF_8).toCharArray()
            passphrase.fill(0)
            val keys = buildList {
                add(identity_key)
                session_key_store.get_previous_keys()?.let { addAll(it) }
            }
            val email = shared_mailbox_address(info)
            val outcome = try {
                withContext(Dispatchers.Default) {
                    SharedMailboxGrant.open(grant.wrapped_grant, email, info.mailbox_user_id, keys, chars)
                }
            } finally {
                chars.fill('\u0000')
            }
            when (outcome) {
                is SharedMailboxGrantResult.Opened -> on_ready(email, outcome.login_secret)
                is SharedMailboxGrantResult.Failed -> _state.value = _state.value.copy(
                    open_failure = when (outcome.reason) {
                        SharedMailboxGrantFailure.UNREADABLE -> SharedMailboxOpenFailure.UNREADABLE
                        SharedMailboxGrantFailure.WRONG_MAILBOX -> SharedMailboxOpenFailure.WRONG_MAILBOX
                        SharedMailboxGrantFailure.PENDING_SETUP -> SharedMailboxOpenFailure.PENDING_SETUP
                    },
                )
            }
        }
    }
}
