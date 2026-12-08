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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.ApplyToItemsResponse
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.SealedItemsResponse
import org.astermail.android.api.mail_rules.SealedRuleItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MailRulesLocalApplyTest {
    private val rule = MailRule(
        id = "r1",
        name = "r",
        conditions = listOf(Condition.From(AddressOp.MATCHES_DOMAIN, "match.org")),
    )

    private class MemoryStore : LocalApplyStore {
        val data = HashMap<String, String>()
        override fun load(account_id: String): String? = data[account_id]
        override fun save(account_id: String, value: String?) {
            if (value == null) data.remove(account_id) else data[account_id] = value
        }
    }

    private inner class FakeBackend(
        val pages: Int = 60,
        val page_size: Int = 100,
        val unreadable_every: Int = 0,
    ) : LocalApplyBackend {
        val log = ArrayList<String>()
        val fetched_cursors = ArrayList<String?>()
        var rules: Map<String, MailRule> = mapOf(rule.id to rule)
        var applied_total = 10L
        var fail_fetches = 0
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun fetch_page(cursor: String?, limit: Int): SealedItemsResponse {
            gate?.await()
            if (fail_fetches > 0) {
                fail_fetches -= 1
                throw IllegalStateException("offline")
            }
            fetched_cursors.add(cursor)
            val page = cursor?.toInt() ?: 0
            log.add("fetch $page")
            val items = (0 until page_size).map { i ->
                SealedRuleItem(id = "m${page}_$i", encrypted_envelope = "e", envelope_nonce = "n")
            }
            return SealedItemsResponse(
                items = items,
                next_cursor = if (page + 1 < pages) (page + 1).toString() else null,
                total = if (cursor == null) (pages * page_size).toLong() else null,
            )
        }

        override suspend fun apply_to_items(rule_id: String, ids: List<String>): ApplyToItemsResponse {
            log.add("apply ${ids.size}")
            applied_total += ids.size
            return ApplyToItemsResponse(
                requested = ids.size.toLong(),
                eligible = ids.size.toLong(),
                applied = ids.size.toLong(),
                applied_count = applied_total,
            )
        }

        override suspend fun decrypt(item: SealedRuleItem): LocalRuleInput? {
            val index = item.id.substringAfter('_').toInt()
            if (unreadable_every > 0 && index % unreadable_every == 1) return null
            val from = if (index == 0) "a@match.org" else "a@other.org"
            return LocalRuleInput(from = from, reply_to = listOf(from))
        }

        override suspend fun load_rule(rule_id: String): MailRule? = rules[rule_id]
    }

    private fun TestScope.runner(backend: FakeBackend, store: LocalApplyStore = MemoryStore()) =
        LocalRuleApplyRunner(
            backend = backend,
            store = store,
            scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
            now_ms = { 1_000L },
            retry_delay_ms = { 10L },
        )

    @Test
    fun `checks every page and applies each match`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend()
        val runner = runner(backend)

        runner.start("acc", rule)
        advanceUntilIdle()

        val pass = runner.passes.value["r1"]!!
        assertEquals(LocalApplyStatus.COMPLETED, pass.status)
        assertEquals(6000L, pass.checked)
        assertEquals(6000L, pass.total)
        assertEquals(60L, pass.matched)
        assertEquals(60L, pass.applied)
        assertEquals(0L, pass.unreadable)
        assertEquals(70L, runner.applied_counts.value["r1"])
        assertEquals(listOf<String?>(null) + (1 until 60).map { it.toString() }, backend.fetched_cursors)
    }

    @Test
    fun `applies a page before fetching the next`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend(pages = 3)
        runner(backend).start("acc", rule)
        advanceUntilIdle()
        assertEquals(listOf("fetch 0", "apply 1", "fetch 1", "apply 1", "fetch 2", "apply 1"), backend.log)
    }

    @Test
    fun `counts messages that cannot be read`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend(pages = 2, page_size = 10, unreadable_every = 5)
        val runner = runner(backend)
        runner.start("acc", rule)
        advanceUntilIdle()
        val pass = runner.passes.value["r1"]!!
        assertEquals(20L, pass.checked)
        assertEquals(4L, pass.unreadable)
        assertEquals(2L, pass.applied)
    }

    @Test
    fun `retries a failed page fetch`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend(pages = 1, page_size = 1).apply { fail_fetches = 2 }
        val runner = runner(backend)
        runner.start("acc", rule)
        advanceUntilIdle()
        assertEquals(LocalApplyStatus.COMPLETED, runner.passes.value["r1"]!!.status)
    }

    @Test
    fun `stops as failed when every retry fails`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend(pages = 1, page_size = 1).apply { fail_fetches = 10 }
        val runner = runner(backend)
        runner.start("acc", rule)
        advanceUntilIdle()
        assertEquals(LocalApplyStatus.FAILED, runner.passes.value["r1"]!!.status)
    }

    @Test
    fun `a second start returns the running pass`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend(pages = 2).apply { gate = CompletableDeferred() }
        val runner = runner(backend)
        val first = runner.start("acc", rule)
        runCurrent()
        val second = runner.start("acc", rule)
        assertEquals(LocalApplyStatus.RUNNING, second.status)
        assertEquals(first.started_at, second.started_at)
        backend.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf<String?>(null, "1"), backend.fetched_cursors)
    }

    @Test
    fun `progress is saved and resumes from the saved cursor`() = runTest(StandardTestDispatcher()) {
        val store = MemoryStore()
        store.data["acc"] = """{"r1":{"rule_id":"r1","status":"running","checked":200,"total":600,""" +
            """"matched":2,"applied":2,"unreadable":0,"cursor":"2","started_at":5,"updated_at":6}}"""
        val backend = FakeBackend(pages = 6)
        val runner = runner(backend, store)

        runner.resume("acc")
        advanceUntilIdle()

        assertEquals(listOf<String?>("2", "3", "4", "5"), backend.fetched_cursors)
        val pass = runner.passes.value["r1"]!!
        assertEquals(LocalApplyStatus.COMPLETED, pass.status)
        assertEquals(600L, pass.checked)
        assertEquals(600L, pass.total)
        assertEquals(6L, pass.applied)
        assertEquals(5L, pass.started_at)
        assertTrue(store.data["acc"]!!.contains("\"completed\""))
    }

    @Test
    fun `a saved pass for a disabled rule is canceled on resume`() = runTest(StandardTestDispatcher()) {
        val store = MemoryStore()
        store.data["acc"] = """{"r1":{"rule_id":"r1","status":"running","checked":100,"cursor":"1"}}"""
        val backend = FakeBackend().apply { rules = mapOf(rule.id to rule.copy(enabled = false)) }
        val runner = runner(backend, store)
        runner.resume("acc")
        advanceUntilIdle()
        assertEquals(LocalApplyStatus.CANCELED, runner.passes.value["r1"]!!.status)
        assertTrue(backend.fetched_cursors.isEmpty())
    }

    @Test
    fun `cancel stops the pass`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend(pages = 2).apply { gate = CompletableDeferred() }
        val runner = runner(backend)
        runner.start("acc", rule)
        runCurrent()
        runner.cancel("acc", "r1")
        backend.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(LocalApplyStatus.CANCELED, runner.passes.value["r1"]!!.status)
        assertTrue(backend.fetched_cursors.isEmpty())
    }

    @Test
    fun `a rule only the server can check is not run on the device`() = runTest(StandardTestDispatcher()) {
        val backend = FakeBackend()
        val runner = runner(backend)
        val pass = runner.start("acc", rule.copy(conditions = listOf(Condition.Unsupported)))
        advanceUntilIdle()
        assertEquals(LocalApplyStatus.UNSUPPORTED, pass.status)
        assertTrue(backend.fetched_cursors.isEmpty())
    }

    @Test
    fun `stop clears memory and keeps saved progress`() = runTest(StandardTestDispatcher()) {
        val store = MemoryStore()
        val backend = FakeBackend(pages = 2).apply { gate = CompletableDeferred() }
        val runner = runner(backend, store)
        runner.start("acc", rule)
        runCurrent()
        runner.stop()
        assertTrue(runner.passes.value.isEmpty())
        assertNotNull(store.data["acc"])
        backend.gate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(backend.fetched_cursors.isEmpty())
        assertNull(runner.applied_counts.value["r1"])
    }
}
