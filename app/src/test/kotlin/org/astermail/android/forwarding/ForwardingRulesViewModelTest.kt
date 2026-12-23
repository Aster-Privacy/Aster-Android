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

package org.astermail.android.forwarding

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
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
import org.astermail.android.api.autoforward.AutoForwardApi
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.api.autoforward.ForwardingRulesResponse
import org.astermail.android.api.autoforward.ToggleForwardingRuleRequest
import org.astermail.android.api.autoforward.UpdateForwardingRuleRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForwardingRulesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val first = ForwardingRule(
        id = "r1",
        name = "Work",
        forward_to = listOf("a@example.com", "b@example.com"),
        forward_all = true,
    )
    private val second = first.copy(id = "r2", name = "Home")
    private val held = ApiError.GuardHeld("c1", "forwarding_change", "2026-11-14T11:00:00Z")
    private lateinit var api: AutoForwardApi
    private lateinit var context: Context

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        api = mockk(relaxed = true)
        context = mockk(relaxed = true)
        every { context.getString(any()) } answers { firstArg<Int>().toString() }
        coEvery { api.list_rules() } returns ForwardingRulesResponse(listOf(first, second))
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun view_model() = ForwardingRulesViewModel(api, mockk(relaxed = true), context).apply {
        await_session_ready = {}
        load_backoff = emptyList()
    }

    private fun TestScope.loaded(): ForwardingRulesViewModel {
        val vm = view_model()
        vm.load()
        advanceUntilIdle()
        return vm
    }

    private fun ForwardingRulesViewModel.is_on(id: String) = state.value.rules.first { it.id == id }.is_enabled

    private fun change(vararg addresses: String) =
        ForwardingRuleChange(name = "Work", addresses = addresses.toList(), keep_copy = true, forward_all = true)

    @Test
    fun `loading fills the list`() = runTest(dispatcher) {
        val vm = loaded()

        assertEquals(listOf("r1", "r2"), vm.state.value.rules.map { it.id })
        assertFalse(vm.state.value.is_loading)
        assertNull(vm.state.value.load_error)
    }

    @Test
    fun `a failed first load shows an error in place of the list`() = runTest(dispatcher) {
        coEvery { api.list_rules() } throws ApiError.NetworkError
        val vm = loaded()

        assertTrue(vm.state.value.rules.isEmpty())
        assertNotNull(vm.state.value.load_error)
        assertFalse(vm.state.value.is_loading)
    }

    @Test
    fun `quick taps send one request at a time and the last tap wins`() = runTest(dispatcher) {
        val replies = listOf(CompletableDeferred<Unit>(), CompletableDeferred())
        val sent = mutableListOf<Boolean>()
        coEvery { api.toggle_rule(any()) } coAnswers {
            sent += firstArg<ToggleForwardingRuleRequest>().is_enabled
            replies[sent.size - 1].await()
        }
        val vm = loaded()

        vm.set_enabled("r1", false)
        runCurrent()
        assertFalse(vm.is_on("r1"))
        vm.set_enabled("r1", true)
        runCurrent()
        assertEquals(listOf(false), sent)

        replies[0].complete(Unit)
        runCurrent()
        assertEquals(listOf(false, true), sent)
        replies[1].complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.is_on("r1"))
    }

    @Test
    fun `a failed switch moves back and leaves the other rules alone`() = runTest(dispatcher) {
        coEvery { api.toggle_rule(ToggleForwardingRuleRequest("r1", false)) } throws ApiError.NetworkError
        coEvery { api.toggle_rule(ToggleForwardingRuleRequest("r2", false)) } returns Unit
        val vm = loaded()
        coEvery { api.list_rules() } throws ApiError.NetworkError

        vm.set_enabled("r1", false)
        vm.set_enabled("r2", false)
        advanceUntilIdle()

        assertTrue(vm.is_on("r1"))
        assertFalse(vm.is_on("r2"))
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun `a held switch moves back and shows the hold`() = runTest(dispatcher) {
        coEvery { api.list_rules() } returns ForwardingRulesResponse(listOf(first.copy(is_enabled = false)))
        coEvery { api.toggle_rule(any()) } throws held
        val vm = loaded()

        vm.set_enabled("r1", true)
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
        assertEquals("c1", vm.state.value.held?.id)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `a save keeps the other addresses and names the dropped one`() = runTest(dispatcher) {
        val sent = mutableListOf<UpdateForwardingRuleRequest>()
        coEvery { api.update_rule(capture(sent)) } returns first
        val vm = loaded()
        var done = false

        vm.save("r1", change("b@example.com", "c@example.com")) { done = true }
        advanceUntilIdle()

        assertTrue(done)
        assertEquals(listOf("b@example.com", "c@example.com"), sent.single().forward_to)
        assertEquals(listOf("a@example.com"), sent.single().removed_destinations)
        assertEquals(true, sent.single().forward_all)
    }

    @Test
    fun `a reply without the filter counts as a failed save`() = runTest(dispatcher) {
        coEvery { api.create_rule(any()) } returns first.copy(id = "r3", forward_all = null)
        val vm = loaded()
        var done = false

        vm.save(null, change("a@example.com")) { done = true }
        advanceUntilIdle()

        assertFalse(done)
        assertFalse(vm.state.value.is_saving)
        assertEquals(R.string.rules_save_failed.toString(), vm.state.value.error)
    }

    @Test
    fun `a held save stays open and shows the hold`() = runTest(dispatcher) {
        coEvery { api.update_rule(any()) } throws held
        val vm = loaded()
        var done = false

        vm.save("r1", change("a@example.com")) { done = true }
        advanceUntilIdle()

        assertFalse(done)
        assertFalse(vm.state.value.is_saving)
        assertEquals("c1", vm.state.value.held?.id)
        assertNull(vm.state.value.error)
    }

    @Test
    fun `a second save waits for the first`() = runTest(dispatcher) {
        val reply = CompletableDeferred<ForwardingRule>()
        coEvery { api.create_rule(any()) } coAnswers { reply.await() }
        val vm = loaded()

        vm.save(null, change("a@example.com")) {}
        vm.save(null, change("a@example.com")) {}
        runCurrent()
        assertTrue(vm.state.value.is_saving)
        reply.complete(first)
        advanceUntilIdle()

        assertFalse(vm.state.value.is_saving)
        coVerify(exactly = 1) { api.create_rule(any()) }
    }

    @Test
    fun `a rule with newer conditions gets its own message`() = runTest(dispatcher) {
        coEvery { api.update_rule(any()) } throws ApiError.Conflict("conflict", "FORWARDING_FILTER_NEWER")
        val vm = loaded()

        vm.save("r1", change("a@example.com")) {}
        advanceUntilIdle()

        assertEquals(R.string.forwarding_conditions_newer.toString(), vm.state.value.error)
    }

    @Test
    fun `a deleted rule leaves the list and a failed delete keeps it`() = runTest(dispatcher) {
        coEvery { api.delete_rule("r2") } throws ApiError.NetworkError
        val vm = loaded()
        var done = 0

        vm.delete("r1") { done++ }
        advanceUntilIdle()
        vm.delete("r2") { done++ }
        advanceUntilIdle()

        assertEquals(listOf("r2"), vm.state.value.rules.map { it.id })
        assertEquals(1, done)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun `a list reply from before a switch keeps the saved position`() = runTest(dispatcher) {
        val late = CompletableDeferred<ForwardingRulesResponse>()
        coEvery { api.toggle_rule(any()) } returns Unit
        val vm = loaded()
        coEvery { api.list_rules() } coAnswers { late.await() }

        vm.load(quiet = true)
        runCurrent()
        vm.set_enabled("r1", false)
        runCurrent()
        assertFalse(vm.is_on("r1"))
        late.complete(ForwardingRulesResponse(listOf(first, second.copy(name = "Renamed"))))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
        assertTrue(vm.is_on("r2"))
        assertEquals("Renamed", vm.state.value.rules.last().name)
    }

    @Test
    fun `a late list reply after a failed switch keeps the last saved position`() = runTest(dispatcher) {
        val late = CompletableDeferred<ForwardingRulesResponse>()
        val saved = CompletableDeferred<Unit>()
        var lists = 0
        var switches = 0
        coEvery { api.toggle_rule(any()) } coAnswers {
            if (switches++ > 0) throw ApiError.NetworkError
            saved.await()
            Unit
        }
        val vm = loaded()
        coEvery { api.list_rules() } coAnswers { if (lists++ == 0) late.await() else throw ApiError.NetworkError }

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
        late.complete(ForwardingRulesResponse(listOf(first, second)))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
    }

    @Test
    fun `an older list reply does not replace the one after a failed switch`() = runTest(dispatcher) {
        val late = CompletableDeferred<ForwardingRulesResponse>()
        var lists = 0
        coEvery { api.toggle_rule(any()) } throws ApiError.NetworkError
        val vm = loaded()
        coEvery { api.list_rules() } coAnswers {
            if (lists++ == 0) late.await() else ForwardingRulesResponse(listOf(first.copy(is_enabled = false), second))
        }

        vm.load(quiet = true)
        runCurrent()
        vm.set_enabled("r1", false)
        runCurrent()
        assertEquals(2, lists)
        assertFalse(vm.is_on("r1"))
        late.complete(ForwardingRulesResponse(listOf(first, second)))
        advanceUntilIdle()

        assertFalse(vm.is_on("r1"))
        assertFalse(vm.state.value.is_loading)
    }

    @Test
    fun `a refresh after a switch shows the position on the server`() = runTest(dispatcher) {
        coEvery { api.toggle_rule(any()) } returns Unit
        val vm = loaded()

        vm.set_enabled("r1", false)
        advanceUntilIdle()
        assertFalse(vm.is_on("r1"))
        vm.load(quiet = true)
        advanceUntilIdle()

        assertTrue(vm.is_on("r1"))
    }
}
