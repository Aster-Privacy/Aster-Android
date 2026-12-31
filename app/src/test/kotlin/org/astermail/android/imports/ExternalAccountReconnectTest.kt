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
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.external_accounts.ExternalAccount
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.settings.detail.signs_in_with_provider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExternalAccountReconnectTest {
    private val api = mockk<ExternalAccountsApi>()
    private val session_keys = mockk<SessionKeyStore>(relaxed = true)

    @Before
    fun set_up() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { session_keys.get_data_kek() } answers { ByteArray(32) { 7 } }
    }

    @After
    fun tear_down() = Dispatchers.resetMain()

    private fun view_model() =
        ExternalAccountsViewModel(mockk<Context>(relaxed = true), api, session_keys, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))

    @Test
    fun `connection settings that cannot load report it`() = runTest {
        coEvery { api.get_connection_settings("t1") } throws IOException("offline")
        val failed = CompletableDeferred<Unit>()
        val model = view_model()

        model.load_connection_settings("t1") { failed.complete(Unit) }
        failed.await()

        assertNull(model.state.value.error)
    }

    @Test
    fun `only the account being fixed is updated from the gmail setup`() {
        val state = ExternalAccountsUiState(
            accounts = listOf(ExternalAccount(account_token = "g1", needs_reauth = true)),
            decrypted = mapOf(
                "g1" to ExternalAccountData(email = "ada@gmail.com", display_name = "Ada", created_at = "1"),
            ),
        )

        assertEquals("g1", gmail_reconnect_token("g1", " Ada@gmail.com ", state))
        assertNull(gmail_reconnect_token("g1", "someone@gmail.com", state))
        assertNull(gmail_reconnect_token(null, "ada@gmail.com", state))
        assertNull(gmail_reconnect_token("gone", "ada@gmail.com", state))
    }

    @Test
    fun `outlook and yahoo sign in on their own page`() {
        assertTrue(signs_in_with_provider("microsoft"))
        assertTrue(signs_in_with_provider("Yahoo"))
        assertFalse(signs_in_with_provider("google"))
        assertFalse(signs_in_with_provider(null))
    }
}
