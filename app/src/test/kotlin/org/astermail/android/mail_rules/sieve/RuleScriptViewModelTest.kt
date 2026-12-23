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

package org.astermail.android.mail_rules.sieve

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail_rules.CreateRuleRequest
import org.astermail.android.api.mail_rules.MailRuleScriptApi
import org.astermail.android.api.mail_rules.SaveRuleScriptRequest
import org.astermail.android.api.mail_rules.StoredRuleScript
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuleScriptViewModelTest {
    private val key get() = ByteArray(32) { 3 }
    private val api = mockk<MailRuleScriptApi>(relaxed = true)
    private val store = mockk<SessionKeyStore>(relaxed = true)
    private val rules = compile_sieve("if size :over 1M { discard; }", { "Script $it" }, { SieveFolderLookup.Missing }).rules

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(StorageKeyGate, StorageWriteKey)
        coEvery { StorageKeyGate.await_write_key(any()) } answers { key }
        every { StorageWriteKey.read_keys(any()) } answers { listOf(key) }
    }

    @After
    fun teardown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    private fun stored(source: String = "keep;", revision: String = "r1"): StoredRuleScript {
        val sealed = seal_rule_script(RuleScriptText(source), key)
        return StoredRuleScript(revision, sealed.encrypted_source, sealed.source_nonce, true)
    }

    private fun wait_until(check: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!check()) {
            if (System.nanoTime() > end) throw TimeoutException()
            Thread.sleep(5)
        }
    }

    private fun loaded(): RuleScriptViewModel = RuleScriptViewModel(api, store).also { vm ->
        vm.load()
        wait_until { vm.state.value.status != RuleScriptStatus.LOADING }
    }

    private fun outcome(action: ((RuleScriptOutcome) -> Unit) -> Unit): RuleScriptOutcome {
        var result: RuleScriptOutcome? = null
        action { result = it }
        wait_until { result != null }
        return result!!
    }

    @Test
    fun `an older server hides the entry and a failed first load offers a retry`() {
        coEvery { api.get_script() } throws ApiError.NotFoundError
        assertEquals(RuleScriptStatus.UNAVAILABLE, loaded().state.value.status)
        coEvery { api.get_script() } throws ApiError.UnknownError("x")
        assertEquals(RuleScriptStatus.FAILED, loaded().state.value.status)
        coEvery { api.get_script() } returns null
        loaded().state.value.let {
            assertEquals(RuleScriptStatus.READY, it.status)
            assertNull(it.script)
        }
    }

    @Test
    fun `text that can't be opened stays present without its text`() {
        coEvery { api.get_script() } returns stored().copy(encrypted_source = "AAAA")
        val script = loaded().state.value.script
        assertNotNull(script)
        assertNull(script!!.text)
    }

    @Test
    fun `a save sends the revision it was based on and reloads`() {
        coEvery { api.get_script() } returns stored()
        val vm = loaded()
        val request = mutableListOf<SaveRuleScriptRequest>()
        coEvery { api.save_script(capture(request)) } returns Unit
        assertEquals(RuleScriptOutcome.SAVED, outcome { vm.save(RuleScriptText("stop;"), true, rules, it) })
        assertEquals("r1", request.single().base_revision)
        val sealed = SealedRuleScript(request.single().encrypted_source, request.single().source_nonce)
        assertEquals("stop;", open_rule_script(sealed, listOf(key))?.source)
        coVerify(exactly = 2) { api.get_script() }
    }

    @Test
    fun `failures keep their meaning`() {
        coEvery { api.get_script() } returns stored()
        val vm = loaded()
        mapOf(
            ApiError.Conflict("x", "SCRIPT_CHANGED") to RuleScriptOutcome.CHANGED,
            ApiError.Conflict("x", "OTHER") to RuleScriptOutcome.FAILED,
            ApiError.PlanLimitExceeded("x", null) to RuleScriptOutcome.PLAN_LIMIT,
            ApiError.UnknownError("x") to RuleScriptOutcome.FAILED,
        ).forEach { (error, expected) ->
            coEvery { api.save_script(any()) } throws error
            assertEquals(expected, outcome { vm.save(RuleScriptText("keep;"), true, rules, it) })
        }
        coEvery { api.save_script(any()) } throws ApiError.GuardHeld("c1", "mail_rule_change", "2026-11-14T11:00:00Z")
        assertEquals(RuleScriptOutcome.HELD, outcome { vm.save(RuleScriptText("keep;"), true, rules, it) })
        assertNotNull(vm.state.value.held)
    }

    @Test
    fun `a request over the size limit is never sent`() {
        coEvery { api.get_script() } returns null
        val vm = loaded()
        val large: List<CreateRuleRequest> = rules.map { it.copy(name = "x".repeat(500 * 1024)) }
        assertEquals(RuleScriptOutcome.TOO_LARGE, outcome { vm.save(RuleScriptText("keep;"), true, large, it) })
        coVerify(exactly = 0) { api.save_script(any()) }
    }

    @Test
    fun `deleting a script that is already gone counts as done`() {
        coEvery { api.get_script() } returns stored()
        val vm = loaded()
        coEvery { api.delete_script("r1") } throws ApiError.NotFoundError
        coEvery { api.get_script() } returns null
        assertEquals(RuleScriptOutcome.SAVED, outcome { vm.remove(it) })
        assertNull(vm.state.value.script)
    }
}
