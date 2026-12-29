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

package org.astermail.android.imports

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.api.external_accounts.ConnectionSettings
import org.astermail.android.api.external_accounts.CreateManualAccountRequest
import org.astermail.android.api.external_accounts.ExternalAccount
import org.astermail.android.api.external_accounts.ExternalAccountSendAttachment
import org.astermail.android.api.external_accounts.ExternalAccountSendRequest
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.ManualImapCredentials
import org.astermail.android.api.external_accounts.OAuthAuthorizeRequest
import org.astermail.android.api.external_accounts.ToggleAccountRequest
import org.astermail.android.api.external_accounts.TriggerSyncRequest
import org.astermail.android.api.external_accounts.UpdateAccountRequest
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.storage.SessionKeyStore

enum class ExternalAccountsError {
    LOAD_FAILED,
    OAUTH_FAILED,
    MANUAL_FAILED,
    MANUAL_DUPLICATE,
    MANUAL_NETWORK,
    MANUAL_RATE_LIMITED,
    MANUAL_REJECTED,
    MANUAL_SERVER,
    NO_SESSION_KEY,
    DELETE_FAILED,
    SYNC_FAILED,
    TOGGLE_FAILED,
    UPDATE_FAILED,
}

data class ExternalAccountsUiState(
    val accounts: List<ExternalAccount> = emptyList(),
    val decrypted: Map<String, ExternalAccountData> = emptyMap(),
    val loading: Boolean = false,
    val accounts_loaded: Boolean = false,
    val connecting_provider: String? = null,
    val authorize_url: String? = null,
    val error: ExternalAccountsError? = null,
    val error_detail: String? = null,
    val manual_submitting: Boolean = false,
    val manual_success: Boolean = false,
    val syncing_tokens: Set<String> = emptySet(),
    val toggling_tokens: Set<String> = emptySet(),
    val updating_token: String? = null,
    val connection_settings: Map<String, ConnectionSettings> = emptyMap(),
    val problem_since: Map<String, Long> = emptyMap(),
    val health_loaded: Boolean = false,
)

private const val sync_watch_timeout_ms = 120_000L

private const val sync_poll_interval_ms = 3_000L

@HiltViewModel
class ExternalAccountsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: ExternalAccountsApi,
    private val session_keys: SessionKeyStore,
    private val account_remover: ExternalAccountRemover,
) : ViewModel() {

    private val _state = MutableStateFlow(ExternalAccountsUiState())
    private val sync_watchers = mutableMapOf<String, Job>()
    val state: StateFlow<ExternalAccountsUiState> = _state.asStateFlow()

    private suspend fun track_health(accounts: List<ExternalAccount>, generation: Int) {
        val tracked = withContext(Dispatchers.IO) {
            runCatching { ExternalAccountHealthStore.track(context, accounts, generation) }.getOrNull()
        } ?: return
        if (_state.value.accounts !== accounts) return
        _state.value = _state.value.copy(problem_since = tracked, health_loaded = true)
    }

    private fun storage_key(): ByteArray? = StorageWriteKey.write_key(session_keys)

    private suspend fun write_storage_key(): ByteArray? =
        try {
            org.astermail.android.crypto.StorageKeyGate.await_write_key(session_keys)
        } catch (_: org.astermail.android.crypto.StorageKeyUnavailableException) {
            null
        }

    private fun read_keys(): List<ByteArray> {
        val keys = listOfNotNull(storage_key()) + StorageWriteKey.read_keys(session_keys)
        val seen = mutableSetOf<String>()
        return keys.filter { key ->
            val fresh = key.size == 32 && !StorageWriteKey.is_public_mail_kek(key) &&
                seen.add(StorageWriteKey.encode_key(key))
            if (!fresh) key.fill(0)
            fresh
        }
    }

    fun load() {
        val generation = ExternalAccountHealthStore.generation()
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            runCatching { withContext(Dispatchers.IO) { api.list_accounts() } }
                .onSuccess { res ->
                    val decrypted = withContext(Dispatchers.Default) {
                        val keys = read_keys()
                        try {
                            res.accounts.mapNotNull { acct ->
                                decrypt_account_data_with_keys(
                                    encrypted_account_data = acct.encrypted_account_data,
                                    account_data_nonce = acct.account_data_nonce,
                                    integrity_hash = acct.integrity_hash,
                                    keys = keys,
                                )?.let { acct.account_token to it }
                            }.toMap()
                        } finally {
                            keys.forEach { it.fill(0) }
                        }
                    }
                    _state.value = _state.value.copy(accounts = res.accounts, decrypted = decrypted, loading = false, accounts_loaded = true)
                    track_health(res.accounts, generation)
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    _state.value = _state.value.copy(loading = false, accounts_loaded = true, error = ExternalAccountsError.LOAD_FAILED)
                }
        }
    }

    fun start_oauth(provider: String) {
        if (_state.value.connecting_provider != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(connecting_provider = provider, authorize_url = null, error = null)
            val master = withContext(Dispatchers.Default) { write_storage_key() }
            if (master == null) {
                _state.value = _state.value.copy(connecting_provider = null, error = ExternalAccountsError.NO_SESSION_KEY)
                return@launch
            }
            try {
                val placeholder_email = "oauth-$provider-${java.time.Instant.now().toEpochMilli()}@import"
                val token = generate_account_token(placeholder_email, master)
                val placeholder = ExternalAccountData(
                    email = placeholder_email,
                    display_name = provider,
                    created_at = java.time.Instant.now().toString(),
                )
                val encrypted = encrypt_account_data(placeholder, master)
                val response = withContext(Dispatchers.IO) {
                    api.start_oauth(OAuthAuthorizeRequest(
                        provider = provider,
                        account_token = token,
                        encrypted_account_data = encrypted.encrypted_account_data,
                        account_data_nonce = encrypted.account_data_nonce,
                        integrity_hash = encrypted.integrity_hash,
                    ))
                }
                if (!is_expected_authorize_url(provider, response.authorize_url)) {
                    _state.value = _state.value.copy(connecting_provider = null, error = ExternalAccountsError.OAUTH_FAILED)
                    return@launch
                }
                _state.value = _state.value.copy(authorize_url = response.authorize_url)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (limit: org.astermail.android.api.ApiError.PlanLimitExceeded) {
                _state.value = _state.value.copy(connecting_provider = null)
            } catch (t: Throwable) {
                _state.value = _state.value.copy(connecting_provider = null, error = ExternalAccountsError.OAUTH_FAILED)
            } finally {
                master.fill(0)
            }
        }
    }

    fun consume_authorize_url() {
        val provider = _state.value.connecting_provider
        _state.value = _state.value.copy(authorize_url = null)
        poll_for_new_account(provider)
    }

    fun cancel_oauth() {
        poll_job?.cancel()
        _state.value = _state.value.copy(connecting_provider = null, authorize_url = null)
    }

    private var poll_job: Job? = null

    private fun poll_for_new_account(provider: String?) {
        poll_job?.cancel()
        poll_job = viewModelScope.launch {
            val before = _state.value.accounts
            val before_tokens = before.map { it.account_token }.toSet()
            var latest = before
            repeat(60) {
                delay(2000)
                val res = runCatching { withContext(Dispatchers.IO) { api.list_accounts() } }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull()
                if (res != null) {
                    latest = res.accounts
                    val new_one = res.accounts.firstOrNull { it.account_token !in before_tokens }
                    if (new_one != null) {
                        _state.value = _state.value.copy(
                            accounts = res.accounts,
                            connecting_provider = null,
                        )
                        track_health(res.accounts, ExternalAccountHealthStore.generation())
                        trigger_sync(new_one.account_token)
                        return@launch
                    }
                }
            }
            val signed_in_again = provider?.let { reauthorized_account(before, latest, it) }
            if (signed_in_again != null) {
                _state.value = _state.value.copy(accounts = latest, connecting_provider = null)
                trigger_sync(signed_in_again.account_token)
                return@launch
            }
            _state.value = _state.value.copy(
                connecting_provider = null,
                error = ExternalAccountsError.OAUTH_FAILED,
            )
        }
    }

    fun submit_manual_imap(
        email: String,
        host: String,
        port: Int,
        username: String,
        password: String,
        use_tls: Boolean,
        smtp_host: String,
        smtp_port: Int,
        smtp_username: String,
        smtp_password: String,
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(manual_submitting = true, error = null, manual_success = false)
            val master = withContext(Dispatchers.Default) { write_storage_key() }
            if (master == null) {
                _state.value = _state.value.copy(manual_submitting = false, error = ExternalAccountsError.NO_SESSION_KEY)
                return@launch
            }
            try {
                val existing_tokens = _state.value.accounts.map { it.account_token }.toSet()
                val already_added = withContext(Dispatchers.Default) {
                    account_token_exists(email, read_keys(), existing_tokens)
                }
                if (already_added) {
                    _state.value = _state.value.copy(manual_submitting = false, error = ExternalAccountsError.MANUAL_DUPLICATE)
                    return@launch
                }
                val token = generate_account_token(email, master)
                val data = ExternalAccountData(
                    email = email,
                    display_name = email,
                    created_at = java.time.Instant.now().toString(),
                )
                val encrypted = encrypt_account_data(data, master)
                withContext(Dispatchers.IO) {
                    api.create_manual(CreateManualAccountRequest(
                        account_token = token,
                        encrypted_account_data = encrypted.encrypted_account_data,
                        account_data_nonce = encrypted.account_data_nonce,
                        integrity_hash = encrypted.integrity_hash,
                        credentials = ManualImapCredentials(
                            host = host,
                            port = port,
                            username = username,
                            password = password,
                            use_tls = use_tls,
                            smtp_host = smtp_host,
                            smtp_port = smtp_port,
                            smtp_username = smtp_username,
                            smtp_password = smtp_password,
                        ),
                    ))
                }
                _state.value = _state.value.copy(manual_submitting = false, manual_success = true)
                load()
                trigger_sync(token)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limit: org.astermail.android.api.ApiError.PlanLimitExceeded) {
                _state.value = _state.value.copy(manual_submitting = false)
            } catch (t: Throwable) {
                val failure = manual_save_failure(t)
                _state.value = _state.value.copy(
                    manual_submitting = false,
                    error = failure.error,
                    error_detail = failure.detail,
                )
            } finally {
                master.fill(0)
            }
        }
    }

    fun delete_account(
        account_token: String,
        delete_messages: Boolean = false,
        on_result: ((Boolean) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            sync_watchers.remove(account_token)?.cancel()
            _state.value = _state.value.copy(
                syncing_tokens = _state.value.syncing_tokens - account_token,
            )
            val result = try {
                Result.success(account_remover.remove(account_token, delete_messages).await())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (result.isFailure) {
                _state.value = _state.value.copy(error = ExternalAccountsError.DELETE_FAILED)
                on_result?.invoke(false)
            } else {
                load()
                on_result?.invoke(true)
            }
        }
    }

    fun trigger_sync(account_token: String, on_result: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            _state.value = _state.value.copy(
                syncing_tokens = _state.value.syncing_tokens + account_token,
                error = null,
            )
            val previous = _state.value.accounts.firstOrNull { it.account_token == account_token }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    api.trigger_sync(TriggerSyncRequest(account_token = account_token))
                }
            }
            val failed = result.isFailure || result.getOrNull()?.success == false
            if (failed) {
                _state.value = _state.value.copy(
                    syncing_tokens = _state.value.syncing_tokens - account_token,
                    error = ExternalAccountsError.SYNC_FAILED,
                )
            } else {
                watch_sync(account_token, previous)
            }
            on_result?.invoke(!failed)
        }
    }

    private fun watch_sync(account_token: String, previous: ExternalAccount?) {
        sync_watchers.remove(account_token)?.cancel()
        sync_watchers[account_token] = viewModelScope.launch {
            val deadline = System.currentTimeMillis() + sync_watch_timeout_ms
            var settled = false
            while (!settled && System.currentTimeMillis() < deadline) {
                delay(sync_poll_interval_ms)
                val listed = runCatching {
                    withContext(Dispatchers.IO) { api.list_accounts() }
                }.getOrNull() ?: continue
                _state.value = _state.value.copy(accounts = listed.accounts)
                track_health(listed.accounts, ExternalAccountHealthStore.generation())
                val current = listed.accounts.firstOrNull { it.account_token == account_token }
                settled = current == null || sync_has_settled(previous, current)
            }
            sync_watchers.remove(account_token)
            _state.value = _state.value.copy(
                syncing_tokens = _state.value.syncing_tokens - account_token,
            )
            load()
        }
    }

    private fun sync_has_settled(previous: ExternalAccount?, current: ExternalAccount): Boolean {
        val in_progress = current.last_sync_status.equals("syncing", ignoreCase = true) ||
            current.last_sync_status.equals("pending", ignoreCase = true) ||
            current.last_sync_status.equals("running", ignoreCase = true)
        if (in_progress) return false
        return current.needs_reauth ||
            current.last_sync_status.equals("error", ignoreCase = true) ||
            current.last_sync_at != previous?.last_sync_at ||
            current.email_count != previous?.email_count
    }

    fun toggle_account(account_token: String, is_enabled: Boolean) {
        if (account_token in _state.value.toggling_tokens) return
        viewModelScope.launch {
            _state.value = _state.value.copy(
                toggling_tokens = _state.value.toggling_tokens + account_token,
                accounts = _state.value.accounts.map { account ->
                    if (account.account_token == account_token) {
                        account.copy(is_enabled = is_enabled)
                    } else {
                        account
                    }
                },
                error = null,
            )
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    api.toggle_account(ToggleAccountRequest(account_token, is_enabled))
                }
            }
            _state.value = _state.value.copy(toggling_tokens = _state.value.toggling_tokens - account_token)
            if (result.isFailure) {
                _state.value = _state.value.copy(
                    error = ExternalAccountsError.TOGGLE_FAILED,
                    accounts = _state.value.accounts.map { account ->
                        if (account.account_token == account_token) {
                            account.copy(is_enabled = !is_enabled)
                        } else {
                            account
                        }
                    },
                )
            } else {
                load()
            }
        }
    }

    fun load_connection_settings(account_token: String) {
        if (_state.value.connection_settings.containsKey(account_token)) return
        viewModelScope.launch {
            val settings = runCatching {
                withContext(Dispatchers.IO) { api.get_connection_settings(account_token) }
            }.getOrNull() ?: return@launch
            _state.value = _state.value.copy(
                connection_settings = _state.value.connection_settings + (account_token to settings),
            )
        }
    }

    fun submit_update(
        account_token: String,
        email: String,
        host: String,
        port: Int,
        username: String,
        password: String,
        use_tls: Boolean,
        smtp_host: String,
        smtp_port: Int,
        smtp_username: String,
        smtp_password: String,
        on_result: ((Boolean) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            _state.value = _state.value.copy(updating_token = account_token, error = null)
            val master = withContext(Dispatchers.Default) { write_storage_key() }
            if (master == null) {
                _state.value = _state.value.copy(updating_token = null, error = ExternalAccountsError.NO_SESSION_KEY)
                on_result?.invoke(false)
                return@launch
            }
            try {
                val existing = _state.value.decrypted[account_token]
                val data = ExternalAccountData(
                    email = email,
                    display_name = existing?.display_name?.takeIf { it.isNotBlank() } ?: email,
                    label_name = existing?.label_name,
                    label_color = existing?.label_color,
                    created_at = existing?.created_at ?: java.time.Instant.now().toString(),
                )
                val encrypted = encrypt_account_data(data, master)
                withContext(Dispatchers.IO) {
                    api.update_account(
                        UpdateAccountRequest(
                            account_token = account_token,
                            encrypted_account_data = encrypted.encrypted_account_data,
                            account_data_nonce = encrypted.account_data_nonce,
                            integrity_hash = encrypted.integrity_hash,
                            credentials = ManualImapCredentials(
                                host = host,
                                port = port,
                                username = username,
                                password = password,
                                use_tls = use_tls,
                                smtp_host = smtp_host,
                                smtp_port = smtp_port,
                                smtp_username = smtp_username,
                                smtp_password = smtp_password,
                            ),
                        ),
                    )
                }
                _state.value = _state.value.copy(
                    updating_token = null,
                    connection_settings = _state.value.connection_settings - account_token,
                )
                load()
                on_result?.invoke(true)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                _state.value = _state.value.copy(updating_token = null, error = ExternalAccountsError.UPDATE_FAILED)
                on_result?.invoke(false)
            } finally {
                master.fill(0)
            }
        }
    }

    fun clear_manual_success() {
        _state.value = _state.value.copy(manual_success = false)
    }

    suspend fun send_via_account(
        account_token: String,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body: String,
        attachments: List<ExternalAccountSendAttachment>,
    ): Result<Unit> = runCatching {
        if (org.astermail.android.api.SendingLimitBus.block_send()) throw org.astermail.android.sending_limited_error()
        val request = external_send_request(
            state = _state.value,
            account_token = account_token,
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body = body,
            attachments = attachments,
        )
        val response = withContext(Dispatchers.IO) { api.send_via_account(request) }
        if (!response.success) throw IllegalStateException(response.message)
    }
}

fun external_send_request(
    state: ExternalAccountsUiState,
    account_token: String,
    to: List<String>,
    cc: List<String>,
    bcc: List<String>,
    subject: String,
    body: String,
    attachments: List<ExternalAccountSendAttachment>,
): ExternalAccountSendRequest = ExternalAccountSendRequest(
    account_token = account_token,
    to = to,
    cc = cc,
    bcc = bcc,
    subject = subject,
    body = body,
    attachments = attachments.takeIf { it.isNotEmpty() },
    from_name = external_sender_name(state, account_token),
)

fun external_sender_name(state: ExternalAccountsUiState, account_token: String): String? {
    val name = state.decrypted[account_token]?.display_name?.trim().orEmpty()
    if (name.isEmpty()) return null
    val account = state.accounts.firstOrNull { it.account_token == account_token }
    val address = account?.let { sender_address(it, state) }
        ?: state.decrypted[account_token]?.email?.trim().orEmpty()
    return name.takeUnless { it.equals(address, ignoreCase = true) }
}

private val sending_oauth_providers = setOf("microsoft", "yahoo")

private fun provider_can_send(oauth_provider: String?): Boolean =
    oauth_provider == null || oauth_provider in sending_oauth_providers

private fun sender_address(account: ExternalAccount, state: ExternalAccountsUiState): String? {
    if (!account.is_enabled || !provider_can_send(account.oauth_provider)) return null
    val stored = state.decrypted[account.account_token]?.email?.trim().orEmpty()
    val is_unnamed = stored.isBlank() || stored.endsWith("@import")
    val email = if (account.oauth_provider != null && is_unnamed) {
        account.oauth_email?.trim().orEmpty()
    } else {
        stored
    }
    return email.takeIf { it.contains('@') && !it.endsWith("@import") }
}

fun reauthorized_account(
    before: List<ExternalAccount>,
    after: List<ExternalAccount>,
    provider: String,
): ExternalAccount? {
    val seen = before.associateBy { it.account_token }
    return after.firstOrNull { account ->
        val previous = seen[account.account_token] ?: return@firstOrNull false
        val was_repaired = previous.needs_reauth
        val was_saved_again = previous.updated_at != account.updated_at &&
            previous.last_sync_at == account.last_sync_at
        account.oauth_provider == provider && !account.needs_reauth && (was_repaired || was_saved_again)
    }
}

fun external_sender_map(state: ExternalAccountsUiState): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    state.accounts.forEach { account ->
        val email = sender_address(account, state) ?: return@forEach
        result.putIfAbsent(email, account.account_token)
    }
    return result
}

fun external_sender_ids(state: ExternalAccountsUiState): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    state.accounts.forEach { account ->
        val email = sender_address(account, state) ?: return@forEach
        result.putIfAbsent(account.id, email)
    }
    return result
}
