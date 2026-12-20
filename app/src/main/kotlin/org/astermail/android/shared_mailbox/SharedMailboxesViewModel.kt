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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.SharedMailboxInfo
import org.astermail.android.api.family.SharedMailboxMyGrant
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.crypto.SharedMailboxGrant
import org.astermail.android.crypto.SharedMailboxGrantFailure
import org.astermail.android.crypto.SharedMailboxGrantResult
import org.astermail.android.crypto.pgp_key_fingerprint
import org.astermail.android.mail.ExternalKeyPinSource
import org.astermail.android.storage.SessionKeyStore

enum class SharedMailboxBlock { NEEDS_ROTATION, NOT_ACTIVE, NO_GRANT }

fun shared_mailbox_block(info: SharedMailboxInfo): SharedMailboxBlock? = when {
    info.status != "active" -> SharedMailboxBlock.NOT_ACTIVE
    info.rotation_required -> SharedMailboxBlock.NEEDS_ROTATION
    info.my_grant == null -> SharedMailboxBlock.NO_GRANT
    else -> null
}

fun shared_mailbox_address(info: SharedMailboxInfo): String = "${info.username}@${info.email_domain}"

fun granter_address(grant: SharedMailboxMyGrant): String =
    "${grant.granted_by_username}@${grant.granted_by_email_domain}"

fun is_self_grant(
    grant: SharedMailboxMyGrant,
    granter_email: String,
    own_user_id: String?,
    own_email: String?,
): Boolean {
    val by_id = grant.granted_by.isNotBlank() && grant.granted_by == own_user_id
    val by_email = grant.granted_by_username.isNotBlank() &&
        !own_email.isNullOrBlank() &&
        granter_email.equals(own_email, ignoreCase = true)
    return by_id || by_email
}

enum class SharedMailboxOpenFailure { UNREADABLE, WRONG_MAILBOX, KEYS_LOCKED }

class SharedGrantReview(
    val mailbox: String,
    val granter: String,
    val fingerprint: String,
    val previous: String?,
) {
    private val decision = CompletableDeferred<Boolean>()

    fun respond(accepted: Boolean) {
        decision.complete(accepted)
    }

    internal suspend fun accepted(): Boolean = decision.await()
}

data class SharedMailboxesState(
    val opening: Boolean = false,
    val review: SharedGrantReview? = null,
    val is_loading: Boolean = true,
    val load_failed: Boolean = false,
    val mailboxes: List<SharedMailboxInfo> = emptyList(),
    val open_failure: SharedMailboxOpenFailure? = null,
)

@HiltViewModel
class SharedMailboxesViewModel @Inject constructor(
    private val family_api: FamilyApi,
    private val session_key_store: SessionKeyStore,
    private val keys_api: KeysApi,
    private val grant_pins: ExternalKeyPinSource,
) : ViewModel() {

    private val viewer = session_key_store.get_user_id()
    private val epoch = session_key_store.account_session_epoch()

    private fun current_viewer(): Boolean =
        !viewer.isNullOrBlank() && viewer == session_key_store.get_user_id() &&
            epoch == session_key_store.account_session_epoch()

    private val _state = MutableStateFlow(SharedMailboxesState())
    val state: StateFlow<SharedMailboxesState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        if (_state.value.opening) return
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

    suspend fun open(info: SharedMailboxInfo, on_ready: (email: String, login_secret: String) -> Unit) {
        val grant = info.my_grant ?: return
        val state = _state.value
        if (state.opening || state.is_loading || state.load_failed || shared_mailbox_block(info) != null ||
            info !in state.mailboxes || !current_viewer()
        ) return
        _state.value = state.copy(opening = true, open_failure = null)
        try {
            val granter_email = granter_address(grant)
            val self_grant = is_self_grant(
                grant = grant,
                granter_email = granter_email,
                own_user_id = session_key_store.get_user_id(),
                own_email = session_key_store.get_user_email(),
            )
            if (!review_address(shared_mailbox_address(info)) || (!self_grant && !review_address(granter_email))) {
                unreadable()
                return
            }
            val granter_public_key = if (self_grant) null else fetch_granter_public_key(grant, granter_email)
            if (!current_viewer()) return
            val identity_key = session_key_store.get_identity_key()
            val passphrase = session_key_store.get_passphrase()
            if (identity_key == null || passphrase == null) {
                passphrase?.fill(0)
                _state.value = _state.value.copy(open_failure = SharedMailboxOpenFailure.KEYS_LOCKED)
                return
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
                    SharedMailboxGrant.open(
                        wrapped_grant = grant.wrapped_grant,
                        mailbox_email = email,
                        mailbox_user_id = info.mailbox_user_id,
                        own_private_keys = keys,
                        passphrase = chars,
                        granter_public_key = granter_public_key,
                        is_self_grant = self_grant,
                    )
                }
            } finally {
                chars.fill('\u0000')
            }
            when (outcome) {
                is SharedMailboxGrantResult.Opened -> {
                    if (!current_viewer()) return
                    if (!self_grant && !confirmed(email, granter_email, granter_public_key)) return
                    if (current_viewer()) on_ready(email, outcome.login_secret)
                }
                is SharedMailboxGrantResult.Failed -> _state.value = _state.value.copy(
                    open_failure = when (outcome.reason) {
                        SharedMailboxGrantFailure.UNREADABLE -> SharedMailboxOpenFailure.UNREADABLE
                        SharedMailboxGrantFailure.UNVERIFIED -> SharedMailboxOpenFailure.UNREADABLE
                        SharedMailboxGrantFailure.WRONG_MAILBOX -> SharedMailboxOpenFailure.WRONG_MAILBOX
                    },
                )
            }
        } finally {
            _state.value = _state.value.copy(opening = false, review = null)
        }
    }

    private fun review_address(address: String): Boolean =
        address.count { it == '@' } == 1 && !address.startsWith('@') && !address.endsWith('@') &&
            address.none { it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }

    private fun unreadable(): Boolean {
        _state.value = _state.value.copy(open_failure = SharedMailboxOpenFailure.UNREADABLE)
        return false
    }

    private suspend fun confirmed(mailbox: String, granter: String, key: String?): Boolean {
        val scope = "shared-mailbox:$viewer"
        val fingerprint = withContext(Dispatchers.Default) {
            key?.let(::pgp_key_fingerprint)
        } ?: return unreadable()
        val prior = withContext(Dispatchers.IO) { grant_pins.read(scope, granter) }
        if (!prior.readable || !current_viewer()) return unreadable()
        if (prior.fingerprint == fingerprint) return true

        val review = SharedGrantReview(mailbox, granter, fingerprint, prior.fingerprint)
        _state.value = _state.value.copy(review = review)
        if (!review.accepted()) return false
        _state.value = _state.value.copy(review = null)
        val saved = withContext(Dispatchers.IO) {
            pin_changes.withLock {
                current_viewer() && grant_pins.read(scope, granter) == prior &&
                    grant_pins.pin(scope, granter, fingerprint)
            }
        }
        return saved || unreadable()
    }

    private suspend fun fetch_granter_public_key(grant: SharedMailboxMyGrant, granter_email: String): String? {
        if (grant.granted_by_username.isBlank() || grant.granted_by_email_domain.isBlank()) return null
        return try {
            keys_api.get_recipient_public_key(grant.granted_by_username, granter_email).public_key
                .takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private companion object {
        val pin_changes = Mutex()
    }
}
