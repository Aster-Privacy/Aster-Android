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

package org.astermail.android.mail

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.storage.actions.PendingMailActionDao
import org.astermail.android.storage.actions.PendingMailActionEntity
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PendingMailActionQueue @Inject constructor(
    private val dao_provider: dagger.Lazy<PendingMailActionDao>,
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val loaded = CompletableDeferred<Unit>()
    private val _actions = MutableStateFlow<List<PendingMailAction>>(emptyList())
    val actions: StateFlow<List<PendingMailAction>> = _actions.asStateFlow()

    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val connectivity: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    init {
        scope.launch {
            runCatching { mutex.withLock { reload_locked() } }
            loaded.complete(Unit)
            if (_actions.value.isNotEmpty()) schedule_drain()
        }
        _online.value = is_network_available()
        runCatching {
            connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _online.value = true
                    if (_actions.value.isNotEmpty()) schedule_drain(restart = true)
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    _online.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }

                override fun onLost(network: Network) {
                    _online.value = is_network_available()
                }
            })
        }
    }

    suspend fun await_loaded() {
        withTimeoutOrNull(LOAD_TIMEOUT_MS) { loaded.await() }
    }

    fun is_network_available(): Boolean {
        val manager = connectivity ?: return true
        return runCatching {
            val network = manager.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    fun for_account(account_id: String?): List<PendingMailAction> {
        if (account_id.isNullOrBlank()) return emptyList()
        return _actions.value.filter { it.account_id == account_id }
    }

    fun has_pending(account_id: String?): Boolean {
        if (account_id.isNullOrBlank()) return false
        return _actions.value.any { it.account_id == account_id }
    }

    suspend fun enqueue(account_id: String, kind: PendingActionKind, payload: PendingActionPayload) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).insert(
                    PendingMailActionEntity(
                        account_id = account_id,
                        kind = kind.name,
                        payload = encode_pending_payload(payload),
                        created_at_ms = System.currentTimeMillis(),
                    ),
                )
                reload_locked()
            }
        }
        schedule_drain()
    }

    suspend fun replace_draft(account_id: String, key: String, payload: PendingActionPayload) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).replace_rows(
                    draft_rows_locked(account_id, key).map { it.id },
                    PendingMailActionEntity(
                        account_id = account_id,
                        kind = PendingActionKind.save_draft.name,
                        payload = encode_pending_payload(payload),
                        created_at_ms = System.currentTimeMillis(),
                    ),
                )
                reload_locked()
            }
        }
        schedule_drain()
    }

    suspend fun remove_drafts(key: String): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val rows = _actions.value.filter { it.is_draft_for(key) }
                if (rows.isEmpty()) return@withLock false
                val dao = org.astermail.android.di.database_open_gate.await("pending actions", dao_provider)
                rows.forEach { dao.delete_by_id(it.id) }
                reload_locked()
                true
            }
        }

    fun has_pending_matching(account_id: String?, predicate: (PendingMailAction) -> Boolean): Boolean {
        if (account_id.isNullOrBlank()) return false
        return _actions.value.any { it.account_id == account_id && predicate(it) }
    }

    suspend fun rewrite(id: Long, kind: PendingActionKind, payload: PendingActionPayload): Boolean {
        val updated = withContext(Dispatchers.IO) {
            mutex.withLock {
                val changed = org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).update_row(id, kind.name, encode_pending_payload(payload)) > 0
                reload_locked()
                changed
            }
        }
        if (updated) schedule_drain()
        return updated
    }

    fun is_queued(id: Long): Boolean = _actions.value.any { it.id == id }

    fun has_queued_draft(key: String): Boolean =
        _actions.value.any { it.is_draft_for(key) }

    private fun PendingMailAction.is_draft_for(key: String): Boolean =
        kind == PendingActionKind.save_draft && (payload.key == key || key in payload.ids)

    private fun draft_rows_locked(account_id: String, key: String): List<PendingMailAction> =
        _actions.value.filter {
            it.account_id == account_id && it.kind == PendingActionKind.save_draft && it.payload.key == key
        }

    suspend fun complete(id: Long) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).delete_by_id(id)
                reload_locked()
            }
        }
    }

    suspend fun record_attempt(id: Long) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).bump_attempts(id)
                reload_locked()
            }
        }
    }

    suspend fun clear_account(account_id: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching { org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).clear_for_account(account_id) }
                reload_locked()
            }
        }
    }

    suspend fun clear_all() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching { org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).clear_all() }
                reload_locked()
            }
        }
    }

    fun schedule_drain(restart: Boolean = false) {
        runCatching { PendingMailActionWorker.enqueue(context, restart) }
    }

    private suspend fun reload_locked() {
        val rows = runCatching { org.astermail.android.di.database_open_gate.await("pending actions", dao_provider).get_all() }.getOrNull() ?: return
        _actions.value = rows.mapNotNull { it.to_pending_action() }
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 3_000L
    }
}
