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

package org.astermail.android.mail_rules

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.MailRulesListResponse
import org.astermail.android.api.mail_rules.RuleRun
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MailRulesRunStatusTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var api: MailRulesApi

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        api = mockk(relaxed = true)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun run_of(status: String, applied: Long = 0) =
        RuleRun(run_id = "x", rule_id = "r1", status = status, applied = applied)

    @Test
    fun `an already active run is shown without an error`() = runTest(dispatcher) {
        coEvery { api.run_on_existing("r1") } returns run_of("running")
        coEvery { api.get_run("r1") } returns run_of("completed")
        val vm = MailRulesViewModel(api)

        vm.run_on_existing("r1")
        runCurrent()

        assertNull(vm.state.value.error)
        assertEquals("running", vm.state.value.runs["r1"]?.status)
    }

    @Test
    fun `polling stores the finished run`() = runTest(dispatcher) {
        coEvery { api.run_on_existing("r1") } returns run_of("pending")
        coEvery { api.get_run("r1") } returns run_of("completed", applied = 4)
        val vm = MailRulesViewModel(api)

        vm.run_on_existing("r1")
        runCurrent()
        advanceTimeBy(2500)
        runCurrent()

        assertEquals("completed", vm.state.value.runs["r1"]?.status)
        assertEquals(4L, vm.state.value.runs["r1"]?.applied)
    }

    private fun local_apply(): MailRulesLocalApply {
        val local = mockk<MailRulesLocalApply>(relaxed = true)
        every { local.passes } returns MutableStateFlow(emptyMap())
        every { local.applied_counts } returns MutableStateFlow(emptyMap())
        return local
    }

    @Test
    fun `a second tap while a run is active shows that run and starts the device pass`() = runTest(dispatcher) {
        val rule = MailRule(id = "r1", name = "Rule")
        coEvery { api.list() } returns MailRulesListResponse(listOf(rule))
        coEvery { api.run_on_existing("r1") } throws ApiError.Conflict("run active")
        coEvery { api.get_run("r1") } returnsMany listOf(run_of("running"), run_of("completed"))
        val local = local_apply()
        val vm = MailRulesViewModel(api, local)
        vm.load()
        runCurrent()

        vm.run_on_existing("r1")
        runCurrent()

        assertNull(vm.state.value.error)
        assertEquals("running", vm.state.value.runs["r1"]?.status)
        verify { local.start(rule) }
    }

    @Test
    fun `a conflict with no active run shows the run error`() = runTest(dispatcher) {
        coEvery { api.run_on_existing("r1") } throws ApiError.Conflict("run active")
        coEvery { api.get_run("r1") } returns run_of("completed")
        val vm = MailRulesViewModel(api, local_apply())

        vm.run_on_existing("r1")
        runCurrent()

        assertEquals(R.string.rules_error_run, vm.state.value.error)
    }

    @Test
    fun `starting a run also starts the device pass`() = runTest(dispatcher) {
        val rule = MailRule(id = "r1", name = "Rule")
        coEvery { api.list() } returns MailRulesListResponse(listOf(rule))
        coEvery { api.run_on_existing("r1") } returns run_of("completed")
        val local = local_apply()
        val vm = MailRulesViewModel(api, local)
        vm.load()
        runCurrent()

        vm.run_on_existing("r1")
        runCurrent()

        verify { local.start(rule) }
    }
}
