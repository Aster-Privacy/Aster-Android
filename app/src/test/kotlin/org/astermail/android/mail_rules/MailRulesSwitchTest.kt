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
package org.astermail.android.mail_rules

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.MailRulesListResponse
import org.astermail.android.api.mail_rules.UpdateRuleRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MailRulesSwitchTest {
    private val dispatcher = StandardTestDispatcher()
    private val first = MailRule(id = "r1", name = "Receipts", enabled = true)
    private val second = MailRule(id = "r2", name = "Travel", enabled = true)
    private lateinit var api: MailRulesApi

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        api = mockk(relaxed = true)
        coEvery { api.list() } returns MailRulesListResponse(listOf(first, second))
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.loaded(): MailRulesViewModel {
        val vm = MailRulesViewModel(api)
        vm.load()
        advanceUntilIdle()
        return vm
    }

    private fun MailRulesViewModel.is_on(id: String) = state.value.rules.first { it.id == id }.enabled

    @Test
    fun `the switch moves before the server answers`() = runTest(dispatcher) {
        val reply = CompletableDeferred<MailRule>()
        coEvery { api.update("r1", any()) } coAnswers { reply.await() }
        val vm = loaded()

        vm.set_enabled("r1", false)
        runCurrent()
        assertFalse(vm.is_on("r1"))

        reply.complete(first.copy(enabled = false))
        advanceUntilIdle()
        assertFalse(vm.is_on("r1"))
        assertNull(vm.state.value.error)
    }

    @Test
    fun `quick taps send one request at a time and the last tap wins`() = runTest(dispatcher) {
        val replies = listOf(CompletableDeferred<MailRule>(), CompletableDeferred())
        val sent = mutableListOf<Boolean?>()
        coEvery { api.update("r1", any()) } coAnswers {
            sent += secondArg<UpdateRuleRequest>().enabled
            replies[sent.size - 1].await()
        }
        val vm = loaded()

        vm.set_enabled("r1", false)
        runCurrent()
        vm.set_enabled("r1", true)
        vm.set_enabled("r1", false)
        vm.set_enabled("r1", true)
        runCurrent()
        assertEquals(listOf<Boolean?>(false), sent)
        assertTrue(vm.is_on("r1"))

        replies[0].complete(first.copy(enabled = false))
        runCurrent()
        assertEquals(listOf<Boolean?>(false, true), sent)
        assertTrue(vm.is_on("r1"))

        replies[1].complete(first)
        advanceUntilIdle()
        assertTrue(vm.is_on("r1"))
        coVerify(exactly = 2) { api.update("r1", any()) }
    }

    @Test
    fun `a failed switch moves back and leaves the other rules alone`() = runTest(dispatcher) {
        val reply = CompletableDeferred<MailRule>()
        coEvery { api.update("r1", any()) } coAnswers { reply.await() }
        coEvery { api.update("r2", any()) } returns second.copy(enabled = false)
        val vm = loaded()
        coEvery { api.list() } throws ApiError.NetworkError

        vm.set_enabled("r1", false)
        runCurrent()
        vm.set_enabled("r2", false)
        runCurrent()
        reply.completeExceptionally(ApiError.NetworkError)
        advanceUntilIdle()

        assertTrue(vm.is_on("r1"))
        assertFalse(vm.is_on("r2"))
        assertEquals(R.string.error_no_connection, vm.state.value.error)
    }

    @Test
    fun `a held switch moves back and shows the hold`() = runTest(dispatcher) {
        coEvery { api.update("r1", any()) } throws
            ApiError.GuardHeld("c1", "mail_rule_change", "2026-11-14T11:00:00Z")
        val vm = loaded()

        vm.set_enabled("r1", false)
        advanceUntilIdle()

        assertTrue(vm.is_on("r1"))
        assertEquals("c1", vm.state.value.held?.id)
        assertNull(vm.state.value.error)
        coVerify(exactly = 1) { api.update("r1", any()) }
    }

    @Test
    fun `a rule from a script points to the script`() = runTest(dispatcher) {
        coEvery { api.update("r1", any()) } throws ApiError.Conflict("conflict", "RULE_FROM_SCRIPT")
        val vm = loaded()

        vm.set_enabled("r1", false)
        advanceUntilIdle()

        assertTrue(vm.is_on("r1"))
        assertEquals(R.string.rules_toggle_from_script, vm.state.value.error)
    }

    @Test
    fun `a refresh during a switch keeps the chosen position`() = runTest(dispatcher) {
        val reply = CompletableDeferred<MailRule>()
        coEvery { api.update("r1", any()) } coAnswers { reply.await() }
        val vm = loaded()

        vm.set_enabled("r1", false)
        vm.load(force_refresh = true)
        runCurrent()
        assertFalse(vm.is_on("r1"))

        reply.complete(first.copy(enabled = false))
        advanceUntilIdle()
        assertFalse(vm.is_on("r1"))
    }

    @Test
    fun `a failed delete puts the rule back without undoing a switch`() = runTest(dispatcher) {
        val reply = CompletableDeferred<Unit>()
        coEvery { api.delete("r1") } coAnswers { reply.await(); throw ApiError.NetworkError }
        coEvery { api.update("r2", any()) } returns second.copy(enabled = false)
        val vm = loaded()

        vm.delete_rule("r1")
        vm.set_enabled("r2", false)
        runCurrent()
        reply.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("r1", "r2"), vm.state.value.rules.map { it.id })
        assertFalse(vm.is_on("r2"))
    }

    @Test
    fun `a list reply from before a switch keeps the saved position`() = runTest(dispatcher) {
        val late = CompletableDeferred<MailRulesListResponse>()
        coEvery { api.update("r1", any()) } returns first.copy(enabled = false)
        val vm = loaded()
        coEvery { api.list() } coAnswers { late.await() }

        vm.load(quiet = true)
        runCurrent()
        vm.set_enabled("r1", false)
        runCurrent()
        assertFalse(vm.is_on("r1"))
        late.complete(MailRulesListResponse(listOf(first, second.copy(name = "Renamed"))))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
        assertTrue(vm.is_on("r2"))
        assertEquals("Renamed", vm.state.value.rules.last().name)
    }

    @Test
    fun `a late list reply after a failed switch keeps the last saved position`() = runTest(dispatcher) {
        val late = CompletableDeferred<MailRulesListResponse>()
        val saved = CompletableDeferred<Unit>()
        var lists = 0
        var switches = 0
        coEvery { api.update("r1", any()) } coAnswers {
            if (switches++ > 0) throw ApiError.NetworkError
            saved.await()
            first.copy(enabled = false)
        }
        val vm = loaded()
        coEvery { api.list() } coAnswers { if (lists++ == 0) late.await() else throw ApiError.NetworkError }

        vm.load(quiet = true)
        runCurrent()
        vm.set_enabled("r1", false)
        runCurrent()
        vm.set_enabled("r1", true)
        saved.complete(Unit)
        runCurrent()
        assertEquals(2, switches)
        assertEquals(2, lists)
        assertFalse(vm.is_on("r1"))
        late.complete(MailRulesListResponse(listOf(first, second)))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
    }

    @Test
    fun `an older list reply does not replace the one after a failed switch`() = runTest(dispatcher) {
        val late = CompletableDeferred<MailRulesListResponse>()
        var lists = 0
        coEvery { api.update("r1", any()) } throws ApiError.NetworkError
        val vm = loaded()
        coEvery { api.list() } coAnswers {
            if (lists++ == 0) late.await() else MailRulesListResponse(listOf(first.copy(enabled = false), second))
        }

        vm.load(quiet = true)
        runCurrent()
        vm.set_enabled("r1", false)
        runCurrent()
        assertEquals(2, lists)
        assertFalse(vm.is_on("r1"))
        late.complete(MailRulesListResponse(listOf(first, second)))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
        assertFalse(vm.state.value.is_loading)
    }

    @Test
    fun `a refresh after a switch shows the position on the server`() = runTest(dispatcher) {
        coEvery { api.update("r1", any()) } returns first.copy(enabled = false)
        val vm = loaded()

        vm.set_enabled("r1", false)
        advanceUntilIdle()
        assertFalse(vm.is_on("r1"))
        vm.load(quiet = true)
        advanceUntilIdle()

        assertTrue(vm.is_on("r1"))
    }

    @Test
    fun `a late edit reply keeps a newer switch position`() = runTest(dispatcher) {
        val late = CompletableDeferred<MailRule>()
        coEvery { api.update("r1", any()) } coAnswers {
            if (secondArg<UpdateRuleRequest>().enabled == null) late.await() else first.copy(enabled = false)
        }
        val vm = loaded()

        vm.update_rule("r1", name = "Invoices")
        runCurrent()
        vm.set_enabled("r1", false)
        runCurrent()
        late.complete(first.copy(name = "Invoices"))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
        assertEquals("Invoices", vm.state.value.rules.first().name)
    }
}
