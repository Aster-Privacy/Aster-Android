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

package org.astermail.android.mail_rules

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MailRulesApi
import org.astermail.android.api.mail_rules.MailRulesListResponse
import org.astermail.android.api.mail_rules.RuleRun
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuleRunTrackerTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun run_of(status: String, applied: Long = 0) =
        RuleRun(run_id = "x", rule_id = "r1", status = status, applied = applied)

    @Test
    fun `polling stops once the run finishes`() = runTest(dispatcher) {
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val answers = ArrayDeque(listOf(run_of("running", 3), run_of("completed", 9)))
        var calls = 0
        val tracker = RuleRunTracker(scope, { calls++; answers.removeFirst() })

        tracker.store(run_of("running"))
        tracker.poll("r1")
        advanceUntilIdle()

        assertEquals(2, calls)
        assertEquals(9L, tracker.runs.value["r1"]?.applied)
        assertFalse(tracker.is_polling("r1"))
        scope.cancel()
    }

    @Test
    fun `only one start runs at a time`() {
        val tracker = RuleRunTracker(CoroutineScope(SupervisorJob()), { null })
        assertTrue(tracker.try_begin("r1"))
        assertFalse(tracker.try_begin("r2"))
        tracker.end("r1")
        assertNull(tracker.starting.value)
        assertTrue(tracker.try_begin("r2"))
    }

    @Test
    fun `finished runs are reported once they stop being active`() {
        val before = mapOf("r1" to run_of("running"), "r2" to run_of("completed"))
        val after = mapOf("r1" to run_of("completed"), "r2" to run_of("completed"))
        assertEquals(setOf("r1"), finished_rule_runs(before, after))
        assertEquals(emptySet<String>(), finished_rule_runs(after, after))
    }

    @Test
    fun `a run keeps its status after the screen goes away`() = runTest(dispatcher) {
        val api = mockk<MailRulesApi>(relaxed = true)
        coEvery { api.list() } returns MailRulesListResponse(listOf(MailRule(id = "r1", name = "n")))
        coEvery { api.run_on_existing("r1") } returns run_of("running")
        coEvery { api.get_run("r1") } returns run_of("completed", 5)
        val app_scope = CoroutineScope(SupervisorJob() + dispatcher)
        val app_scope_tracker = RuleRunTracker(app_scope, { api.get_run(it) })
        val shared = MailRuleRuns(app_scope_tracker)

        val first = MailRulesViewModel(api, null, shared)
        runCurrent()
        first.run_on_existing("r1")
        runCurrent()

        val second = MailRulesViewModel(api, null, shared)
        runCurrent()
        assertTrue(second.state.value.runs.containsKey("r1"))
        assertEquals(app_scope_tracker.runs.value["r1"], second.state.value.runs["r1"])

        advanceUntilIdle()
        assertEquals(5L, second.state.value.runs["r1"]?.applied)
        app_scope.cancel()
    }
}
