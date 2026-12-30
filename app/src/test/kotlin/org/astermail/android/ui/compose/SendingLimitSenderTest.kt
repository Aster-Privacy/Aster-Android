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

package org.astermail.android.ui.compose

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.SendingLimitBus
import org.astermail.android.api.external_accounts.ExternalAccountSendResponse
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.astermail.android.imports.ExternalAccountsViewModel
import org.astermail.android.is_sending_limited
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SendingLimitSenderTest {

    @Before
    fun set_up() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        SendingLimitBus.reset()
    }

    @After
    fun tear_down() {
        SendingLimitBus.reset()
        Dispatchers.resetMain()
    }

    @Test
    fun a_removed_alias_is_not_offered_as_a_sender() {
        val kept = AliasInfo(id = "a1", encrypted_local_part = "shopping", domain = "example.com")
        val removed = AliasInfo(id = "a2", encrypted_local_part = "help", domain = "example.com", removed_for_safety = true)
        assertTrue(kept.can_send)
        assertFalse(removed.can_send)
        assertEquals(
            listOf("alex@example.com", kept.address),
            owned_sender_addresses("alex@example.com", listOf(kept, removed), emptyList<CustomDomainAddressInfo>()),
        )
    }

    private val api = mockk<ExternalAccountsApi>(relaxed = true)

    private suspend fun send_from_connected_account(): Result<Unit> =
        ExternalAccountsViewModel(mockk<Context>(relaxed = true), api, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
            .send_via_account("token", listOf("sam@example.com"), emptyList(), emptyList(), "Hi", "Body", emptyList())

    @Test
    fun a_connected_account_makes_no_call_while_limited() = runTest {
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        val result = send_from_connected_account()
        assertTrue(is_sending_limited(result.exceptionOrNull()))
        assertTrue(SendingLimitBus.take_notice())
        coVerify(exactly = 0) { api.send_via_account(any()) }
    }

    @Test
    fun a_connected_account_sends_once_the_limit_is_lifted() = runTest {
        coEvery { api.send_via_account(any()) } returns ExternalAccountSendResponse(success = true)
        SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        SendingLimitBus.on_status(limited = false, can_verify_by_upgrade = true)
        assertTrue(send_from_connected_account().isSuccess)
        coVerify(exactly = 1) { api.send_via_account(any()) }
    }
}
