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

package org.astermail.android.account

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.SendingLimitBus
import org.astermail.android.api.SendingLimitState
import org.astermail.android.api.account.AccountApi
import org.astermail.android.api.account.AccountStatusResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SendingLimitMonitorTest {
    private val api = mockk<AccountApi>()
    private val account = MutableStateFlow<String?>("user_a")
    private val plan_changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    @Before
    @After
    fun reset() = SendingLimitBus.reset()

    private fun TestScope.start_monitor() {
        SendingLimitMonitor(api, account, plan_changes, kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))).start()
    }

    private fun status(limited: Boolean, can_verify: Boolean? = null) =
        AccountStatusResponse(sending_limited = limited, sending_limit_can_verify_by_upgrade = can_verify)

    @Test
    fun `a requested refresh applies the server status`() = runTest {
        coEvery { api.get_status() } returns status(true, false)
        start_monitor()

        SendingLimitBus.request_refresh()

        assertEquals(SendingLimitState(true, false), SendingLimitBus.state.value)
    }

    @Test
    fun `a missing upgrade flag counts as available`() = runTest {
        coEvery { api.get_status() } returns status(true)
        start_monitor()

        SendingLimitBus.request_refresh()

        assertEquals(SendingLimitState(true, true), SendingLimitBus.state.value)
    }

    @Test
    fun `a plan change turns sending back on`() = runTest {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        coEvery { api.get_status() } returns status(false)
        start_monitor()
        assertTrue(SendingLimitBus.state.value.limited)

        plan_changes.tryEmit(Unit)

        assertFalse(SendingLimitBus.state.value.limited)
        assertFalse(SendingLimitBus.block_send())
    }

    @Test
    fun `a blocked send checks again so a stale limit clears`() = runTest {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        coEvery { api.get_status() } returns status(false)
        start_monitor()

        assertTrue(SendingLimitBus.block_send())

        coVerify(exactly = 1) { api.get_status() }
        assertFalse(SendingLimitBus.block_send())
    }

    @Test
    fun `a failed refresh keeps the last known state`() = runTest {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        coEvery { api.get_status() } throws java.io.IOException("offline")
        start_monitor()

        SendingLimitBus.request_refresh()

        assertTrue(SendingLimitBus.state.value.limited)
    }

    @Test
    fun `switching accounts drops the previous limit`() = runTest {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = false)
        coEvery { api.get_status() } returns status(false)
        start_monitor()

        account.value = "user_b"

        assertEquals(SendingLimitState(), SendingLimitBus.state.value)
    }
}
