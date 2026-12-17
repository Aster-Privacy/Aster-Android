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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.PurgeMailResponse
import org.astermail.android.api.external_accounts.SuccessResponse
import org.astermail.android.api.external_accounts.SyncProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ExternalAccountRemoverTest {

    private fun purging_api(purging_checks: Int, deleted_count: Int = 40): ExternalAccountsApi {
        val api = mockk<ExternalAccountsApi>()
        var checks = 0
        coEvery { api.purge_mail(any()) } returns PurgeMailResponse(success = true, deleted_count = deleted_count)
        coEvery { api.get_sync_progress("acct") } answers {
            checks += 1
            SyncProgress(account_token = "acct", status = if (checks <= purging_checks) "purging" else "completed")
        }
        coEvery { api.delete_account("acct") } returns SuccessResponse(success = true)
        return api
    }

    private fun TestScope.app_scope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    @Test
    fun removal_finishes_after_the_screen_closes() = runTest {
        val api = purging_api(purging_checks = 3)
        val scope = app_scope()
        val remover = ExternalAccountRemover(api, scope) { delay(1_500) }
        val screen = launch { remover.remove("acct", delete_messages = true).await() }
        advanceTimeBy(2_000)
        screen.cancel()
        advanceUntilIdle()
        coVerify(exactly = 1) { api.delete_account("acct") }
        scope.cancel()
    }

    @Test
    fun a_second_remove_joins_the_running_purge() = runTest {
        val api = purging_api(purging_checks = 2)
        val scope = app_scope()
        val remover = ExternalAccountRemover(api, scope) { delay(1_500) }
        val first = remover.remove("acct", delete_messages = true)
        advanceTimeBy(1_000)
        val second = remover.remove("acct", delete_messages = true)
        assertSame(first, second)
        assertEquals(40, second.await())
        coVerify(exactly = 1) { api.purge_mail(any()) }
        coVerify(exactly = 1) { api.delete_account("acct") }
        scope.cancel()
    }

    @Test
    fun a_retry_after_the_app_restarts_waits_for_the_running_purge() = runTest {
        val api = purging_api(purging_checks = 2, deleted_count = 0)
        val scope = app_scope()
        val remover = ExternalAccountRemover(api, scope) { delay(1_500) }
        remover.remove("acct", delete_messages = true).await()
        coVerify(exactly = 3) { api.get_sync_progress("acct") }
        coVerify(exactly = 1) { api.delete_account("acct") }
        scope.cancel()
    }
}
