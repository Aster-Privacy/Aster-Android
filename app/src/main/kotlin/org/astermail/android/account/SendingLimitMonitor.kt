// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.account

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.astermail.android.api.SendingLimitBus
import org.astermail.android.api.account.AccountApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.billing.SubscriptionEvents

@Singleton
class SendingLimitMonitor internal constructor(
    private val account_api: AccountApi,
    private val active_account_id: StateFlow<String?>,
    private val plan_changes: Flow<Unit>,
    private val scope: CoroutineScope,
) {
    @Inject
    constructor(account_api: AccountApi, auth_repository: AuthRepository) : this(
        account_api = account_api,
        active_account_id = auth_repository.active_account_id,
        plan_changes = SubscriptionEvents.changed,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private var job: Job? = null

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                SendingLimitBus.refresh_requests.collectLatest { refresh() }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                plan_changes.collect { SendingLimitBus.request_refresh() }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                active_account_id.drop(1).distinctUntilChanged().collect {
                    SendingLimitBus.reset()
                    SendingLimitBus.request_refresh()
                }
            }
        }
    }

    private suspend fun refresh() {
        val account_id = active_account_id.value
        if (account_id.isNullOrBlank()) return
        val status = try {
            account_api.get_status()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return
        }
        if (active_account_id.value != account_id) return
        SendingLimitBus.on_status(
            limited = status.sending_limited,
            can_verify_by_upgrade = status.sending_limit_can_verify_by_upgrade != false,
        )
    }
}
