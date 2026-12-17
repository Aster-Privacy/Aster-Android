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

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.PurgeMailRequest

@Singleton
class ExternalAccountRemover internal constructor(
    private val api: ExternalAccountsApi,
    private val scope: CoroutineScope,
    private val pause: suspend () -> Unit,
) {
    @Inject
    constructor(api: ExternalAccountsApi) : this(
        api,
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
        { delay(external_account_removal.status_poll_interval_ms) },
    )

    private val running = HashMap<String, Deferred<Int>>()

    fun remove(account_token: String, delete_messages: Boolean): Deferred<Int> = synchronized(running) {
        running[account_token]?.let { if (it.isActive) return it }
        val job = scope.async {
            external_account_removal.run(
                delete_messages = delete_messages,
                purge = {
                    val res = api.purge_mail(PurgeMailRequest(account_token = account_token))
                    if (!res.success) throw ExternalAccountPurgeFailed()
                    res.deleted_count
                },
                purge_status = { api.get_sync_progress(account_token).status },
                delete_account = { api.delete_account(account_token) },
                pause = pause,
            )
        }
        running[account_token] = job
        job.invokeOnCompletion {
            synchronized(running) {
                if (running[account_token] === job) running.remove(account_token)
            }
        }
        job
    }
}
