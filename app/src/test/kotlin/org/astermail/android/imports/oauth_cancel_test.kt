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
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.OAuthAuthorizeResponse
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class oauth_cancel_test {
    private val api = mockk<ExternalAccountsApi>()
    private val session_keys = mockk<SessionKeyStore>(relaxed = true)
    private val sign_in_page = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize?state=${"ab".repeat(32)}"

    @Before
    fun set_up() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { session_keys.get_data_kek() } answers { ByteArray(32) { 7 } }
    }

    @After
    fun tear_down() = Dispatchers.resetMain()

    private suspend fun state_after(
        cancel: Boolean,
        reply: (CompletableDeferred<OAuthAuthorizeResponse>) -> Unit,
    ): ExternalAccountsUiState {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<OAuthAuthorizeResponse>()
        coEvery { api.start_oauth(any()) } coAnswers {
            asked.complete(Unit)
            withContext(NonCancellable) { answer.await() }
        }
        val model = ExternalAccountsViewModel(mockk<Context>(relaxed = true), api, session_keys, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
        model.start_oauth("microsoft")
        asked.await()
        assertEquals("microsoft", model.state.value.connecting_provider)
        val running = model.viewModelScope.coroutineContext.job.children.toList()
        if (cancel) model.cancel_oauth()
        reply(answer)
        running.joinAll()
        return model.state.value
    }

    @Test
    fun a_sign_in_page_that_arrives_after_cancel_never_opens() = runTest {
        val state = state_after(cancel = true) { it.complete(OAuthAuthorizeResponse(sign_in_page)) }
        assertNull(state.authorize_url)
        assertNull(state.connecting_provider)
        assertNull(state.error)
    }

    @Test
    fun a_failure_that_arrives_after_cancel_shows_no_error() = runTest {
        val state = state_after(cancel = true) { it.completeExceptionally(IOException("offline")) }
        assertNull(state.error)
        assertNull(state.connecting_provider)
    }

    @Test
    fun a_sign_in_that_is_not_canceled_still_opens_or_fails() = runTest {
        val opened = state_after(cancel = false) { it.complete(OAuthAuthorizeResponse(sign_in_page)) }
        assertEquals(sign_in_page, opened.authorize_url)
        val failed = state_after(cancel = false) { it.completeExceptionally(IOException("offline")) }
        assertEquals(ExternalAccountsError.OAUTH_FAILED, failed.error)
    }
}
