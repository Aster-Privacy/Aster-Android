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
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.external_accounts.ExternalAccount
import org.astermail.android.api.external_accounts.ExternalAccountListResponse
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.TestConnectionResponse
import org.astermail.android.api.external_accounts.TriggerSyncResponse
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExternalAccountSetupTest {
    private val api = mockk<ExternalAccountsApi>()
    private val session_keys = mockk<SessionKeyStore>(relaxed = true)
    private val busy = ExternalAccount(account_token = "t1", last_sync_status = "syncing", last_sync_at = "2026-12-01T10:00:00Z")
    private val finished = busy.copy(last_sync_status = "success", last_sync_at = "2026-12-01T11:00:00Z")
    private var checks = 0

    @Before
    fun set_up() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { session_keys.get_data_kek() } answers { ByteArray(32) { 7 } }
    }

    @After
    fun tear_down() = Dispatchers.resetMain()

    private fun view_model() =
        ExternalAccountsViewModel(mockk<Context>(relaxed = true), api, session_keys, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))

    private suspend fun wait_until_idle(model: ExternalAccountsViewModel) {
        while (true) {
            val running = model.viewModelScope.coroutineContext.job.children.toList()
            if (running.isEmpty()) return
            running.joinAll()
        }
    }

    private fun finish_after(busy_answers: Int) {
        coEvery { api.list_accounts() } answers {
            checks += 1
            ExternalAccountListResponse(listOf(if (checks <= busy_answers) busy else finished))
        }
    }

    @Test
    fun `an account that refuses the sign in is not saved`() = runTest {
        coEvery { api.test_connection(any()) } returns TestConnectionResponse(false, "IMAP authentication failed: NO")
        val model = view_model()

        model.submit_manual_imap(
            email = "ada@example.com",
            host = "imap.example.com",
            port = 993,
            username = "ada@example.com",
            password = "wrong",
            use_tls = true,
            smtp_host = "smtp.example.com",
            smtp_port = 587,
            smtp_username = "ada@example.com",
            smtp_password = "wrong",
            check_first = true,
        )
        val state = model.state.first { it.error != null }
        wait_until_idle(model)

        assertEquals(ExternalAccountsError.MANUAL_SIGN_IN_FAILED, state.error)
        assertFalse(state.manual_submitting)
        assertFalse(state.manual_success)
        coVerify(exactly = 0) { api.create_manual(any()) }
    }

    @Test
    fun `a long sync is watched until it ends`() = runTest {
        finish_after(busy_answers = 80)
        coEvery { api.trigger_sync(any()) } returns TriggerSyncResponse(success = true)
        val model = view_model()

        model.trigger_sync("t1")
        model.state.first { "t1" in it.syncing_tokens }
        val done = model.state.first { it.syncing_tokens.isEmpty() }
        wait_until_idle(model)

        assertEquals("success", done.accounts.single().last_sync_status)
        assertTrue(checks > 80)
        assertTrue(testScheduler.currentTime >= 10 * 60_000L)
    }

    @Test
    fun `a sync that was already running is followed when the page opens`() = runTest {
        finish_after(busy_answers = 3)
        val model = view_model()

        model.load(watch_running = true)
        val done = model.state.first { it.accounts.firstOrNull()?.last_sync_status == "success" }
        wait_until_idle(model)

        assertEquals(finished, done.accounts.single())
        assertTrue(checks > 3)
    }

    @Test
    fun `a sync found by a later refresh of the page is followed until it ends`() = runTest {
        coEvery { api.list_accounts() } answers {
            checks += 1
            ExternalAccountListResponse(listOf(if (checks in 2..3) busy else finished))
        }
        val model = view_model()
        model.load(watch_running = true)
        wait_until_idle(model)
        assertEquals(1, checks)

        model.load()
        wait_until_idle(model)

        assertEquals("success", model.state.value.accounts.single().last_sync_status)
        assertTrue(checks > 3)
    }

    @Test
    fun `a screen that never asked to follow syncs does not start`() = runTest {
        finish_after(busy_answers = 3)
        val model = view_model()

        model.load()
        wait_until_idle(model)

        assertEquals(1, checks)
    }
}
