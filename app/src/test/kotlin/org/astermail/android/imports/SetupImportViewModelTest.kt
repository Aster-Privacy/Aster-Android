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
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.SyncProgress
import org.astermail.android.api.external_accounts.TestConnectionRequest
import org.astermail.android.api.external_accounts.TestConnectionResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SetupImportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = mockk<ExternalAccountsApi>()
    private val request = TestConnectionRequest("imap.example.com", 993, "me@example.com", "secret")

    @Before
    fun set_up() = Dispatchers.setMain(dispatcher)

    @After
    fun tear_down() = Dispatchers.resetMain()

    private fun result_of(message: String): Pair<Boolean, SetupImportError?> {
        coEvery { api.test_connection(any()) } returns TestConnectionResponse(false, message)
        var connected = false
        val model = SetupImportViewModel(api)
        model.test(request) { connected = true }
        dispatcher.scheduler.advanceUntilIdle()
        return connected to model.state.value.error
    }

    @Test
    fun refused_password_never_connects() {
        assertEquals(false to SetupImportError.PASSWORD, result_of("IMAP authentication failed: NO"))
        assertEquals(false to SetupImportError.CONNECTION, result_of("timed out"))
    }

    @Test
    fun network_failure_is_a_connection_error() = runTest(dispatcher) {
        coEvery { api.test_connection(any()) } throws IOException("offline")
        var connected = false
        val model = SetupImportViewModel(api)
        model.test(request) { connected = true }
        advanceUntilIdle()
        assertFalse(connected)
        assertEquals(SetupImportError.CONNECTION, model.state.value.error)
        assertFalse(model.state.value.testing)
    }

    @Test
    fun accepted_password_connects_once() = runTest(dispatcher) {
        coEvery { api.test_connection(any()) } returns TestConnectionResponse(true)
        var connected = 0
        val model = SetupImportViewModel(api)
        model.test(request) { connected += 1 }
        model.test(request) { connected += 1 }
        advanceUntilIdle()
        assertEquals(1, connected)
        assertNull(model.state.value.error)
    }

    @Test
    fun leaving_the_form_stops_a_running_test() = runTest(dispatcher) {
        val answer = CompletableDeferred<TestConnectionResponse>()
        coEvery { api.test_connection(any()) } coAnswers {
            withContext(NonCancellable) { answer.await() }
        }
        var connected = false
        val model = SetupImportViewModel(api)
        model.test(request) { connected = true }
        runCurrent()
        assertTrue(model.state.value.testing)

        model.cancel_test()
        assertFalse(model.state.value.testing)
        assertNull(model.state.value.error)

        answer.complete(TestConnectionResponse(false, "IMAP authentication failed: NO"))
        advanceUntilIdle()
        assertFalse(connected)
        assertFalse(model.state.value.testing)
        assertNull(model.state.value.error)
    }

    @Test
    fun a_new_account_replaces_a_failed_one() = runTest(dispatcher) {
        coEvery { api.get_sync_progress("old") } returns SyncProgress(status = "error")
        coEvery { api.get_sync_progress("new") } returns SyncProgress(status = "complete")
        val model = SetupImportViewModel(api)
        model.watch("old")
        advanceUntilIdle()
        assertEquals("error", model.state.value.progress?.status)
        model.watch("new")
        assertNull(model.state.value.progress)
        advanceUntilIdle()
        assertEquals("complete", model.state.value.progress?.status)
    }

    @Test
    fun progress_keeps_updating_until_it_completes() = runTest(dispatcher) {
        coEvery { api.get_sync_progress("token") } returnsMany listOf(
            SyncProgress(status = "syncing", processed_messages = 5, total_messages = 20),
            SyncProgress(status = "complete", processed_messages = 20, total_messages = 20),
        )
        val model = SetupImportViewModel(api)
        model.watch("token")
        model.watch("token")
        advanceUntilIdle()
        assertEquals("complete", model.state.value.progress?.status)
        coVerify(exactly = 2) { api.get_sync_progress("token") }
    }
}
