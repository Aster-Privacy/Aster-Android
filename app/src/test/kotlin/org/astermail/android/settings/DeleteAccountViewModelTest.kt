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

package org.astermail.android.settings

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.totp.TotpApi
import org.astermail.android.api.totp.TotpStatusResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.auth.PasskeyCancelledException
import org.astermail.android.auth.PasskeyFailedException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeleteAccountViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var totp_api: TotpApi
    private lateinit var auth_repository: AuthRepository

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        totp_api = mockk(relaxed = true)
        auth_repository = mockk(relaxed = true)
        every { auth_repository.is_signed_in } returns MutableStateFlow(true)
        every { auth_repository.session_expired } returns MutableStateFlow(false)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun build() = DeleteAccountViewModel(auth_repository, totp_api, mockk(relaxed = true), mockk<Context>(relaxed = true))

    @Test
    fun `two factor status survives a transient error on open`() = runTest {
        var calls = 0
        coEvery { totp_api.status() } answers {
            calls++
            if (calls == 1) throw ApiError.ServerError(502)
            TotpStatusResponse(enabled = true)
        }

        val vm = build()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.totp_enabled)
        assertFalse(state.totp_status_unknown)
        assertFalse(state.totp_status_loading)
    }

    @Test
    fun `two factor status reports a real failure once`() = runTest {
        coEvery { totp_api.status() } throws ApiError.ForbiddenError()

        val vm = build()
        advanceUntilIdle()

        assertTrue(vm.state.value.totp_status_unknown)
        assertFalse(vm.state.value.totp_status_loading)
        coVerify(exactly = 1) { totp_api.status() }
    }

    private fun german_context(): Context {
        val context = mockk<Context>(relaxed = true)
        every { context.getString(R.string.delete_account_confirm_word) } returns "LÖSCHEN"
        every { context.getString(R.string.delete_account_confirm_mismatch, any()) } returns "mismatch"
        return context
    }

    private fun submit_with(typed: String) = runTest {
        coEvery { totp_api.status() } returns TotpStatusResponse(enabled = false)
        coEvery { auth_repository.delete_account(any(), any(), any()) } returns Result.success(Unit)
        val vm = DeleteAccountViewModel(auth_repository, totp_api, mockk(relaxed = true), german_context())
        advanceUntilIdle()
        vm.set_password("correct horse")
        vm.set_confirm_phrase(typed)
        vm.submit { "" }
        advanceUntilIdle()
    }

    @Test
    fun `submit accepts the localized word in lower case`() {
        submit_with(" löschen ")
        coVerify(exactly = 1) { auth_repository.delete_account("correct horse", null, any()) }
    }

    @Test
    fun `submit accepts the english word in every locale`() {
        submit_with("delete")
        coVerify(exactly = 1) { auth_repository.delete_account("correct horse", null, any()) }
    }

    private fun failed_with(error: Throwable): String? {
        var shown: String? = null
        runTest {
            coEvery { totp_api.status() } returns TotpStatusResponse(enabled = false)
            coEvery { auth_repository.delete_account(any(), any(), any()) } returns Result.failure(error)
            val context = german_context()
            every { context.getString(R.string.reauth_key_check_failed) } returns "key failed"
            val vm = DeleteAccountViewModel(auth_repository, totp_api, mockk(relaxed = true), context)
            advanceUntilIdle()
            vm.set_password("correct horse")
            vm.set_confirm_phrase("delete")
            vm.submit { "" }
            advanceUntilIdle()
            assertFalse(vm.state.value.success)
            assertFalse(vm.state.value.is_submitting)
            shown = vm.state.value.error
        }
        return shown
    }

    @Test
    fun `a failed key check shows its reason`() {
        assertEquals("key failed", failed_with(PasskeyFailedException()))
    }

    @Test
    fun `a cancelled key check shows no error`() {
        assertEquals(null, failed_with(PasskeyCancelledException()))
    }

    @Test
    fun `submit rejects other text`() = runTest {
        coEvery { totp_api.status() } returns TotpStatusResponse(enabled = false)
        val vm = DeleteAccountViewModel(auth_repository, totp_api, mockk(relaxed = true), german_context())
        advanceUntilIdle()
        vm.set_password("correct horse")
        vm.set_confirm_phrase("LÖSCHE")
        vm.submit { "" }
        advanceUntilIdle()
        assertEquals("mismatch", vm.state.value.error)
        coVerify(exactly = 0) { auth_repository.delete_account(any(), any(), any()) }
    }
}
