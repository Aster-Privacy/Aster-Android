//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.accountlink

import android.content.Context
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.ApiError
import org.astermail.android.api.devices.DeviceLinkError
import org.astermail.android.api.security.ReauthProofRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountLinkViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val approvals = AccountLinkApprovals.shared
    private val request = AccountLinkRequest(UUID.randomUUID().toString(), "acct-1", "tag-1", "org.astermail.calendar")
    private val no_key: suspend (String) -> String = { throw AssertionError("no key check expected") }
    private val step_up = ApiError.ForbiddenError("confirm", "STEP_UP_REQUIRED")
    private val proofs = mutableListOf<ReauthProofRequest?>()
    private val failures = ArrayDeque<Throwable?>()
    private val linker = mockk<AccountLinker>()
    private val reauth = mockk<AccountLinkReauth>()
    private lateinit var vm: AccountLinkViewModel
    private lateinit var id: String

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        val context = mockk<Context>(relaxed = true)
        every { context.getString(any()) } returns "text"
        coEvery { linker.link(request, any()) } answers {
            proofs += arg<ReauthProofRequest?>(1)
            failures.removeFirst()?.let { throw it }
        }
        coEvery { reauth.password_hash("acct-1", any()) } answers { "hash:" + secondArg<String>() }
        vm = AccountLinkViewModel(context, linker, reauth)
        id = approvals.open(request, AccountLinkPrompt("Aster Calendar", "a@example.org"))
    }

    @After
    fun teardown() {
        approvals.decline(id)
        Dispatchers.resetMain()
    }

    private suspend fun confirm(vararg answers: Throwable?) {
        failures.addAll(answers)
        vm.confirm(id)
        vm.state.first { !it.linking }
    }

    private suspend fun answer_prompt(password: String, code: String? = null) {
        vm.confirm_reauth(id, password, code, no_key)
        vm.state.first { !it.linking }
    }

    @Test
    fun a_server_without_the_check_links_without_a_prompt() = runTest(dispatcher) {
        confirm(null)
        assertTrue(vm.state.value.finished)
        assertEquals(listOf<ReauthProofRequest?>(null), proofs)
        assertEquals(AccountLinkResult(null), approvals.take_result(request))
    }

    @Test
    fun a_refused_link_asks_for_the_password_and_sends_its_hash() = runTest(dispatcher) {
        confirm(step_up, null)
        assertNotNull(vm.state.value.reauth)
        assertFalse(vm.state.value.finished)
        assertNull(approvals.take_result(request))

        answer_prompt("secret")

        assertEquals(listOf(null, ReauthProofRequest(password_hash = "hash:secret")), proofs)
        assertTrue(vm.state.value.finished)
        assertEquals(AccountLinkResult(null), approvals.take_result(request))
    }

    @Test
    fun a_wrong_password_and_a_missing_code_stay_in_the_prompt() = runTest(dispatcher) {
        confirm(step_up, ApiError.InvalidCredentials, ApiError.ValidationError(emptyList(), "TOTP_REQUIRED"), null)
        answer_prompt("wrong")
        assertNotNull(vm.state.value.reauth?.error)
        answer_prompt("secret")
        assertTrue(vm.state.value.reauth!!.needs_code)
        assertNull(approvals.take_result(request))

        answer_prompt("secret", "123456")
        assertEquals("123456", proofs.last()?.totp_code)
        assertEquals(AccountLinkResult(null), approvals.take_result(request))
    }

    @Test
    fun canceling_the_prompt_declines_the_request() = runTest(dispatcher) {
        confirm(step_up)
        vm.decline(id)
        assertTrue(vm.state.value.finished)
        assertNull(approvals.prompt_for(id))
        assertNull(approvals.take_result(request))
        assertEquals(1, proofs.size)
    }

    @Test
    fun an_account_without_a_usable_password_gets_a_message() = runTest(dispatcher) {
        coEvery { reauth.password_hash("acct-1", any()) } returns null
        confirm(step_up)
        answer_prompt("secret")
        assertEquals("text", vm.state.value.reauth?.error)
        assertEquals(1, proofs.size)
    }

    @Test
    fun other_failures_reach_the_calling_app() = runTest(dispatcher) {
        confirm(DeviceLinkError.PlanUpgradeRequired)
        assertEquals(AccountLinkResult(AccountLinkProvider.ERROR_PLAN), approvals.take_result(request))
    }

    @Test
    fun an_expired_request_never_links() = runTest(dispatcher) {
        approvals.decline(id)
        vm.confirm(id)
        assertTrue(vm.state.value.finished)
        assertFalse(vm.state.value.return_to_caller)
        assertTrue(proofs.isEmpty())
    }
}
