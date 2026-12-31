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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
import org.astermail.android.api.external_accounts.FolderMappingRequest
import org.astermail.android.api.external_accounts.ManualImapCredentials
import org.astermail.android.api.external_accounts.OAuthAuthorizeRequest
import org.astermail.android.api.external_accounts.OAuthCompleteRequest
import org.astermail.android.api.external_accounts.TestConnectionRequest
import org.astermail.android.api.external_accounts.ToggleAccountRequest
import org.astermail.android.api.external_accounts.TriggerSyncRequest
import org.astermail.android.api.external_accounts.UpdateAccountRequest
import org.astermail.android.api.external_accounts.UpdateSyncSettingsRequest
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.storage.SessionKeyStore

enum class ExternalAccountsError {
    LOAD_FAILED,
    OAUTH_FAILED,
    OAUTH_NOT_CONNECTED,
    OAUTH_DENIED,
    OAUTH_EXPIRED,
    OAUTH_LIMIT,
    OAUTH_WRONG_ACCOUNT,
    MANUAL_FAILED,
    MANUAL_LIMIT,
    MANUAL_DUPLICATE,
    MANUAL_NETWORK,
    MANUAL_RATE_LIMITED,
    MANUAL_REJECTED,
    MANUAL_SERVER,
    MANUAL_SIGN_IN_FAILED,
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
    val oauth_connected: Int = 0,
    val missing_label_tokens: Set<String> = emptySet(),
    val labeling_tokens: Set<String> = emptySet(),
)

private const val OAUTH_WRONG_ACCOUNT_CODE = "OAUTH_WRONG_ACCOUNT"

private const val sync_watch_timeout_ms = 120_000L

private const val sync_poll_interval_ms = 3_000L

private const val long_sync_poll_interval_ms = 15_000L

@HiltViewModel
class ExternalAccountsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: ExternalAccountsApi,
    private val session_keys: SessionKeyStore,
    private val account_remover: ExternalAccountRemover,
    private val labels: ExternalAccountLabels,
    private val pending_links: PendingOAuthLinks,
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

    private var follow_running = false

    fun load(watch_running: Boolean = false) {
        if (watch_running) follow_running = true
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
                    if (follow_running) {
                        res.accounts
                            .filter { is_sync_in_progress(it) && it.account_token !in sync_watchers }
                            .forEach { watch_sync(it.account_token, it) }
                    }
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    _state.value = _state.value.copy(loading = false, accounts_loaded = true, error = ExternalAccountsError.LOAD_FAILED)
                }
        }
    }

    private suspend fun save_import_start(account_token: String, only_new: Boolean) {
        withContext(Dispatchers.IO) {
            val current = api.get_sync_settings(account_token)
            val saved = api.update_sync_settings(
                UpdateSyncSettingsRequest(
                    account_token = account_token,
                    sync_frequency = current.sync_frequency,
                    sync_folders = current.sync_folders,
                    max_messages_per_sync = current.max_messages_per_sync,
                    sync_since_date = if (only_new) java.time.Instant.now().toString() else null,
                ),
            )
            check(saved.success)
        }
    }

    private suspend fun release_new_only_account(account_token: String) {
        save_import_start(account_token, only_new = true)
        withContext(Dispatchers.IO) {
            val folders = api.list_oauth_folders(account_token).folders.filter { !it.excluded }.map { it.name }
            check(folders.isNotEmpty())
            val saved = api.save_folder_mapping(
                FolderMappingRequest(account_token, folder_mapping = emptyMap(), selected_folders = folders),
            )
            check(saved.success)
        }
    }

    fun start_import(account: ExternalAccount, only_new: Boolean, on_started: () -> Unit) {
        if (_state.value.manual_submitting) return
        viewModelScope.launch {
            _state.value = _state.value.copy(manual_submitting = true, error = null)
            try {
                if (only_new && account.protocol == "oauth_imap") {
                    release_new_only_account(account.account_token)
                } else {
                    save_import_start(account.account_token, only_new)
                }
                _state.value = _state.value.copy(manual_submitting = false)
                trigger_sync(account.account_token) { ok -> if (ok) on_started() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                _state.value = _state.value.copy(
                    manual_submitting = false,
                    error = ExternalAccountsError.UPDATE_FAILED,
                )
            }
        }
    }

    fun start_oauth(provider: String, only_new: Boolean = false) {
        if (_state.value.connecting_provider != null) return
        start_job = viewModelScope.launch {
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
                        tag_token = labels.new_token(),
                        return_to = OAUTH_RETURN_TO,
                        await_setup = true.takeIf { only_new },
                    ))
                }
                val link_state = oauth_state_of(response.authorize_url)
                if (link_state == null || !is_expected_authorize_url(provider, response.authorize_url)) {
                    _state.value = _state.value.copy(connecting_provider = null, error = ExternalAccountsError.OAUTH_FAILED)
                    return@launch
                }
                pending_links.expect(
                    pending_oauth_link(
                        state = link_state,
                        provider = provider,
                        account_token = token,
                        expires_at = System.currentTimeMillis() + OAUTH_LINK_TTL_MS,
                        only_new = only_new,
                    ),
                )
                _state.value = _state.value.copy(authorize_url = response.authorize_url)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (limit: org.astermail.android.api.ApiError.PlanLimitExceeded) {
                _state.value = _state.value.copy(connecting_provider = null)
            } catch (t: Throwable) {
                ensureActive()
                _state.value = _state.value.copy(connecting_provider = null, error = ExternalAccountsError.OAUTH_FAILED)
            } finally {
                master.fill(0)
            }
        }
    }

    fun consume_authorize_url() {
        _state.value = _state.value.copy(authorize_url = null)
        oauth_wait_job?.cancel()
        oauth_wait_job = viewModelScope.launch {
            delay(OAUTH_LINK_TTL_MS)
            val unfinished = pending_links.has_any()
            _state.value = _state.value.copy(
                connecting_provider = null,
                error = if (unfinished) ExternalAccountsError.OAUTH_EXPIRED else _state.value.error,
            )
        }
    }

    fun drop_finished_oauth() {
        val current = _state.value
        if (oauth_wait_job?.isActive != true || current.connecting_provider == null || pending_links.has_any()) return
        oauth_wait_job?.cancel()
        _state.value = current.copy(connecting_provider = null)
    }

    fun cancel_oauth() {
        start_job?.cancel()
        oauth_wait_job?.cancel()
        pending_links.clear()
        _state.value = _state.value.copy(
            connecting_provider = null,
            authorize_url = null,
            error = null,
            error_detail = null,
        )
    }

    private var start_job: Job? = null
    private var oauth_wait_job: Job? = null

    fun finish_oauth(callback: oauth_return) {
        val link = pending_links.take(callback.state) ?: return
        oauth_wait_job?.cancel()
        if (link.is_expired()) {
            _state.value = _state.value.copy(connecting_provider = null, error = ExternalAccountsError.OAUTH_EXPIRED)
            return
        }
        _state.value = _state.value.copy(connecting_provider = link.provider, authorize_url = null, error = null)
        viewModelScope.launch {
            val failure = callback.error?.let(::oauth_failure_for) ?: withContext(NonCancellable) {
                complete_oauth_link(callback, link)
            }
            _state.value = _state.value.copy(connecting_provider = null, error = failure ?: _state.value.error)
        }
    }

    private suspend fun complete_oauth_link(
        callback: oauth_return,
        link: pending_oauth_link,
    ): ExternalAccountsError? {
        val result = try {
            withContext(Dispatchers.IO) {
                api.complete_oauth(OAuthCompleteRequest(state = callback.state, code = callback.code.orEmpty()))
            }
        } catch (forbidden: org.astermail.android.api.ApiError.ForbiddenError) {
            return if (forbidden.code == OAUTH_WRONG_ACCOUNT_CODE) {
                ExternalAccountsError.OAUTH_WRONG_ACCOUNT
            } else {
                ExternalAccountsError.OAUTH_NOT_CONNECTED
            }
        } catch (_: Throwable) {
            null
        }
        if (result?.success == false) return oauth_failure_for(result.reason)
        val accounts = runCatching { withContext(Dispatchers.IO) { api.list_accounts() } }.getOrNull()?.accounts
        val is_connected = result != null || accounts.orEmpty().any { it.account_token == link.account_token }
        if (!is_connected) return ExternalAccountsError.OAUTH_NOT_CONNECTED
        _state.value = _state.value.copy(oauth_connected = _state.value.oauth_connected + 1)
        if (accounts == null) {
            load()
            return ExternalAccountsError.UPDATE_FAILED.takeIf { link.only_new }
        }
        _state.value = _state.value.copy(accounts = accounts)
        val linked = linked_account(accounts, link) ?: return null
        val address = linked.oauth_email?.trim().orEmpty()
        if (linked.account_token == link.account_token && address.isNotEmpty()) {
            runCatching { withContext(Dispatchers.IO) { labels.ensure(linked, address) } }
        }
        if (link.only_new && linked.account_token == link.account_token) {
            val released = runCatching { release_new_only_account(linked.account_token) }
            if (released.isFailure) return ExternalAccountsError.UPDATE_FAILED
        }
        load()
        load_missing_labels()
        trigger_sync(linked.account_token, show_failure = false)
        return null
    }

    fun load_missing_labels() {
        viewModelScope.launch {
            val accounts = _state.value.accounts.ifEmpty {
                runCatching { withContext(Dispatchers.IO) { api.list_accounts() } }.getOrNull()?.accounts.orEmpty()
            }
            if (accounts.isEmpty()) return@launch
            val missing = runCatching {
                withContext(Dispatchers.IO) { labels.accounts_without_label(accounts) }
            }.getOrNull() ?: return@launch
            _state.value = _state.value.copy(missing_label_tokens = missing)
        }
    }

    fun create_account_label(account_token: String, on_result: (Boolean) -> Unit) {
        val name = label_name_for(account_token)
        if (account_token in _state.value.labeling_tokens) return
        if (name == null) {
            on_result(false)
            return
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(labeling_tokens = _state.value.labeling_tokens + account_token)
            val created = runCatching {
                withContext(Dispatchers.IO) {
                    val account = api.list_accounts().accounts.first { it.account_token == account_token }
                    labels.ensure(account, name)
                }
            }.onFailure { if (it is CancellationException) throw it }.isSuccess
            _state.value = _state.value.copy(
                labeling_tokens = _state.value.labeling_tokens - account_token,
                missing_label_tokens = if (created) {
                    _state.value.missing_label_tokens - account_token
                } else {
                    _state.value.missing_label_tokens
                },
            )
            on_result(created)
        }
    }

    private fun label_name_for(account_token: String): String? {
        val account = _state.value.accounts.firstOrNull { it.account_token == account_token } ?: return null
        val stored = _state.value.decrypted[account_token]
        return listOf(stored?.label_name, account.oauth_email, stored?.email)
            .mapNotNull { it?.trim() }
            .firstOrNull { it.isNotEmpty() && !it.endsWith("@import") }
    }

    private suspend fun define_quietly(label: account_label, name: String) {
        if (label.is_defined) return
        runCatching { withContext(Dispatchers.IO) { labels.define(label.tag_token, name) } }
            .onFailure { if (it is CancellationException) throw it }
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
        only_new: Boolean = false,
        check_first: Boolean = false,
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
                if (check_first) {
                    val checked = withContext(Dispatchers.IO) {
                        api.test_connection(TestConnectionRequest(host, port, username, password, use_tls = use_tls))
                    }
                    if (!checked.success) {
                        _state.value = _state.value.copy(
                            manual_submitting = false,
                            error = ExternalAccountsError.MANUAL_SIGN_IN_FAILED,
                        )
                        return@launch
                    }
                }
                val token = generate_account_token(email, master)
                val data = ExternalAccountData(
                    email = email,
                    display_name = email,
                    label_name = email,
                    label_color = account_label_color,
                    created_at = java.time.Instant.now().toString(),
                )
                val encrypted = encrypt_account_data(data, master)
                val label = withContext(Dispatchers.IO) { labels.choose(email) }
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
                        tag_token = label.tag_token,
                        sync_since_date = if (only_new) java.time.Instant.now().toString() else null,
                    ))
                }
                define_quietly(label, email)
                _state.value = _state.value.copy(manual_submitting = false, manual_success = true)
                load()
                trigger_sync(token, show_failure = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limit: org.astermail.android.api.ApiError.PlanLimitExceeded) {
                _state.value = _state.value.copy(manual_submitting = false, error = ExternalAccountsError.MANUAL_LIMIT)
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

    fun trigger_sync(
        account_token: String,
        show_failure: Boolean = true,
        on_result: ((Boolean) -> Unit)? = null,
    ) {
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
                    error = if (show_failure) ExternalAccountsError.SYNC_FAILED else _state.value.error,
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
            var waited_ms = 0L
            var in_progress = previous != null && is_sync_in_progress(previous)
            var settled = false
            while (!settled && (in_progress || waited_ms < sync_watch_timeout_ms)) {
                val wait_ms = if (waited_ms < sync_watch_timeout_ms) sync_poll_interval_ms else long_sync_poll_interval_ms
                delay(wait_ms)
                waited_ms += wait_ms
                val listed = runCatching {
                    withContext(Dispatchers.IO) { api.list_accounts() }
                }.getOrNull() ?: continue
                _state.value = _state.value.copy(accounts = listed.accounts)
                track_health(listed.accounts, ExternalAccountHealthStore.generation())
                val current = listed.accounts.firstOrNull { it.account_token == account_token }
                in_progress = current != null && is_sync_in_progress(current)
                settled = current == null || sync_has_settled(previous, current)
            }
            sync_watchers.remove(account_token)
            _state.value = _state.value.copy(
                syncing_tokens = _state.value.syncing_tokens - account_token,
            )
            load()
        }
    }

    private fun is_sync_in_progress(account: ExternalAccount): Boolean =
        external_account_state(account) == ExternalAccountHealthState.SYNCING

    private fun sync_has_settled(previous: ExternalAccount?, current: ExternalAccount): Boolean {
        if (is_sync_in_progress(current)) return false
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

    fun load_connection_settings(account_token: String, on_failure: (() -> Unit)? = null) {
        if (_state.value.connection_settings.containsKey(account_token)) return
        viewModelScope.launch {
            val settings = runCatching {
                withContext(Dispatchers.IO) { api.get_connection_settings(account_token) }
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            if (settings == null) {
                on_failure?.invoke()
                return@launch
            }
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
                val label_name = existing?.label_name?.takeIf { it.isNotBlank() } ?: email
                val label = withContext(Dispatchers.IO) {
                    labels.current_token(account_token)?.let { account_label(it, is_defined = true) }
                        ?: labels.choose(label_name)
                }
                val data = ExternalAccountData(
                    email = email,
                    display_name = existing?.display_name?.takeIf { it.isNotBlank() } ?: email,
                    label_name = label_name,
                    label_color = existing?.label_color ?: account_label_color,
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
                            tag_token = label.tag_token,
                        ),
                    )
                }
                define_quietly(label, label_name)
                _state.value = _state.value.copy(
                    updating_token = null,
                    connection_settings = _state.value.connection_settings - account_token,
                )
                load()
                load_missing_labels()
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

fun linked_account(accounts: List<ExternalAccount>, link: pending_oauth_link): ExternalAccount? =
    accounts.firstOrNull { it.account_token == link.account_token }
        ?: accounts.filter { it.oauth_provider == link.provider && !it.needs_reauth }.maxByOrNull { it.updated_at }

fun oauth_failure_for(reason: String?): ExternalAccountsError = when (reason) {
    "provider_denied" -> ExternalAccountsError.OAUTH_DENIED
    "expired_state", "invalid_state" -> ExternalAccountsError.OAUTH_EXPIRED
    "external_account_limit" -> ExternalAccountsError.OAUTH_LIMIT
    "wrong_account" -> ExternalAccountsError.OAUTH_WRONG_ACCOUNT
    else -> ExternalAccountsError.OAUTH_NOT_CONNECTED
}

fun gmail_reconnect_token(token: String?, typed_email: String, state: ExternalAccountsUiState): String? {
    val account = state.accounts.firstOrNull { it.account_token == token } ?: return null
    val email = account.oauth_email ?: state.decrypted[account.account_token]?.email ?: return null
    return account.account_token.takeIf { email.trim().equals(typed_email.trim(), ignoreCase = true) }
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
