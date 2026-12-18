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

package org.astermail.android.mail

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.astermail.android.api.ApiError
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemsListResponse
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.DecryptedMailDao
import org.astermail.android.storage.search.MessageBodyIndexDao
import org.astermail.android.storage.search.MessageBodyIndexEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.astermail.android.di.database_open_gate
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SearchIndexResumeTest {

    private lateinit var dao: DecryptedMailDao
    private lateinit var body_dao: MessageBodyIndexDao
    private lateinit var mail_api: MailApi
    private lateinit var repository: MailRepository
    private lateinit var manager: SearchIndexManager
    private lateinit var context: Context
    private val prefs_values = mutableMapOf<String, Any?>()
    private val pages = mutableMapOf<String?, MailItemsListResponse>()
    private var inbox_total = 0
    private val seen_progress = mutableListOf<IndexProgress?>()
    private var account_id: String? = "account-a"

    private fun item(id: String): MailItem = MailItem(
        id = id,
        item_type = "received",
        thread_token = null,
        thread_message_count = 1,
        message_ts = "2026-04-26T10:00:00Z",
        created_at = "2026-04-26T10:00:00Z",
    )

    private fun ids(prefix: String, from: Int, until: Int): List<String> =
        (from until until).map { "$prefix$it" }

    private fun page(ids: List<String>, next: String?): MailItemsListResponse = MailItemsListResponse(
        items = ids.map { item(it) },
        has_more = next != null,
        next_cursor = next,
        total = inbox_total,
    )

    private fun fake_prefs(): SharedPreferences {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.getBoolean(any(), any()) } answers {
            prefs_values[firstArg()] as? Boolean ?: secondArg()
        }
        every { prefs.getLong(any(), any()) } answers {
            prefs_values[firstArg()] as? Long ?: secondArg()
        }
        every { prefs.getString(any(), any()) } answers {
            prefs_values[firstArg()] as? String ?: secondArg()
        }
        every { prefs.getStringSet(any(), any()) } answers {
            (prefs_values[firstArg()] as? Set<*>)?.filterIsInstance<String>()?.toSet() ?: secondArg()
        }
        val staged = mutableListOf<() -> Unit>()
        every { prefs.edit() } returns editor
        every { editor.putBoolean(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<Boolean>()
            staged.add { prefs_values[key] = value }
            editor
        }
        every { editor.putLong(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<Long>()
            staged.add { prefs_values[key] = value }
            editor
        }
        every { editor.putString(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<String>()
            staged.add { prefs_values[key] = value }
            editor
        }
        every { editor.putStringSet(any(), any()) } answers {
            val key = firstArg<String>()
            val value = secondArg<Set<String>>()
            staged.add { prefs_values[key] = value }
            editor
        }
        every { editor.remove(any()) } answers {
            val key = firstArg<String>()
            staged.add { prefs_values.remove(key) }
            editor
        }
        every { editor.apply() } answers {
            staged.toList().forEach { it() }
            staged.clear()
        }
        every { editor.commit() } answers {
            staged.toList().forEach { it() }
            staged.clear()
            true
        }
        return prefs
    }

    @After
    fun reset_database_gate() {
        database_open_gate.opened = false
    }

    @Before
    fun setup() {
        database_open_gate.opened = true
        dao = mockk(relaxed = true)
        body_dao = mockk(relaxed = true)
        mail_api = mockk(relaxed = true)
        repository = mockk(relaxed = true)
        every { repository.current_account_id() } answers { account_id }
        coEvery {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                item_type = any(),
                is_trashed = any(),
                is_archived = any(),
                is_spam = any(),
                skip_total = any(),
            )
        } returns MailItemsListResponse()
        coEvery {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } answers {
            val limit = firstArg<Int>()
            if (limit == 1) {
                MailItemsListResponse(total = inbox_total)
            } else {
                seen_progress.add(manager.index_progress.value)
                pages[secondArg<String?>()] ?: MailItemsListResponse()
            }
        }
        val db = mockk<AsterDatabase>(relaxed = true)
        every { db.decrypted_mail_dao() } returns dao
        every { db.message_body_index_dao() } returns body_dao
        context = mockk(relaxed = true)
        val prefs = fake_prefs()
        every { context.getSharedPreferences(any(), any()) } returns prefs
        manager = SearchIndexManager(dagger.Lazy { db }, mail_api, repository, context)
    }

    private fun listed_item(id: String, thread_token: String): InboxItem {
        val listed = mockk<InboxItem>(relaxed = true)
        every { listed.id } returns id
        every { listed.thread_token } returns thread_token
        every { listed.is_undecryptable } returns false
        return listed
    }

    private fun on_wifi() {
        val connectivity = mockk<ConnectivityManager>()
        val capabilities = mockk<NetworkCapabilities>()
        every { context.getSystemService(ConnectivityManager::class.java) } returns connectivity
        every { connectivity.activeNetwork } returns mockk()
        every { connectivity.getNetworkCapabilities(any()) } returns capabilities
        every { capabilities.hasTransport(any()) } returns false
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
    }

    @Test
    fun `bodies of listed sent mail are indexed`() = runTest {
        on_wifi()
        val rows = listOf(MessageBodyIndexEntity(message_id = "s1", body = "invoice", received_at = 1L, indexed_at = 1L))
        coEvery { repository.thread_body_index_rows("t1", listOf("s1"), any()) } returns rows

        manager.index_folder_bodies(listOf(listed_item("s1", "t1")))

        coVerify(exactly = 1) { repository.store_body_index_rows(rows) }
        assertEquals(1, manager.folder_bodies_revision.value)
    }

    private fun mark_completed(fresh: Boolean) {
        prefs_values["index_complete"] = true
        prefs_values["last_full_build"] = if (fresh) System.currentTimeMillis() else 1L
    }

    private fun inbox_page_fetches(cursor: String?): Int =
        fetched_cursors.count { it == cursor }

    private val fetched_cursors = mutableListOf<String?>()

    private fun track_cursors() {
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } answers {
            val cursor = secondArg<String?>()
            fetched_cursors.add(cursor)
            seen_progress.add(manager.index_progress.value)
            pages[cursor] ?: MailItemsListResponse()
        }
    }

    @Test
    fun `a completed index reopens without walking or showing progress`() = runTest {
        inbox_total = 400
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        pages["c1"] = page(ids("k", 200, 400), null)
        mark_completed(fresh = true)
        track_cursors()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null), fetched_cursors)
        coVerify(exactly = 0) { repository.decrypt_items_for_index_walk(any()) }
        coVerify(exactly = 0) { dao.remove_items(any()) }
        assertTrue(seen_progress.all { it == null })
        assertTrue(manager.index_ready.value)
    }

    @Test
    fun `new mail decrypts only the new message and stops at known mail`() = runTest {
        inbox_total = 401
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(listOf("n1") + ids("k", 0, 199), "c1")
        pages["c1"] = page(ids("k", 199, 399), "c2")
        pages["c2"] = page(ids("k", 399, 400), null)
        mark_completed(fresh = true)
        track_cursors()

        manager.refresh_index_and_wait()

        coVerify(exactly = 1) {
            repository.decrypt_items_for_index_walk(match { batch -> batch.map { it.id } == listOf("n1") })
        }
        coVerify(exactly = 1) { repository.decrypt_items_for_index_walk(any()) }
        assertEquals(1, inbox_page_fetches("c1"))
        assertEquals(0, inbox_page_fetches("c2"))
        assertTrue(seen_progress.all { it == null })
    }

    @Test
    fun `an interrupted build resumes its progress from the stored count`() = runTest {
        inbox_total = 1000
        coEvery { dao.get_all_ids() } returns ids("k", 0, 300)
        pages[null] = page(ids("k", 0, 200), "c1")
        pages["c1"] = page(ids("k", 200, 400), "c2")
        pages["c2"] = page(ids("k", 400, 1000), null)
        track_cursors()

        manager.refresh_index_and_wait()

        coVerify(exactly = 0) {
            mail_api.list_messages(
                limit = 1, cursor = null, item_type = any(), is_trashed = any(),
                is_archived = any(), is_spam = any(), skip_total = null,
            )
        }
        assertEquals(listOf(null, "c1", "c2"), fetched_cursors)

        val shown = seen_progress.map { it?.indexed ?: 0 }
        assertEquals(3, shown.size)
        assertEquals(300, shown.first())
        assertEquals(0, seen_progress.first()?.total)
        assertTrue(shown.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(shown.all { it >= 300 })
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `the first new page can be persisted after one list request`() = runTest {
        val limits = mutableListOf<Int>()
        val raw = item("new")
        coEvery { dao.get_all_ids() } returns emptyList()
        coEvery {
            mail_api.list_messages(
                limit = any(), cursor = any(), item_type = any(), is_trashed = any(),
                is_archived = any(), is_spam = any(), skip_total = any(),
            )
        } coAnswers {
            limits.add(firstArg<Int>())
            delay(100)
            if (firstArg<Int>() == 200 && arg<String>(3) == "all") {
                MailItemsListResponse(items = listOf(raw), total = 1)
            } else {
                MailItemsListResponse()
            }
        }
        coEvery { repository.decrypt_items_for_index_walk(listOf(raw)) } returns IndexWalkPage(listOf(
            InboxItem(
                id = raw.id, thread_token = null, thread_message_count = 1,
                sender_name = "Sender", sender_email = "sender@example.com", subject = "Subject",
                preview = "Preview", timestamp = requireNotNull(raw.created_at), is_read = false, is_starred = false,
                is_encrypted = true, has_attachments = false, is_trashed = false, is_archived = false,
                is_spam = false, labels = emptyList(), raw_item = raw,
            ),
        ))
        var first_write_ms: Long? = null
        coEvery { dao.insert_all(any()) } coAnswers {
            if (first_write_ms == null) first_write_ms = testScheduler.currentTime
        }

        manager.refresh_index_and_wait()

        assertEquals("list limits: $limits", 100L, first_write_ms)
        assertEquals(listOf(200, 200, 200, 200), limits)
    }

    private fun body_row(id: String): MessageBodyIndexEntity =
        MessageBodyIndexEntity(message_id = id, body = "body " + id, received_at = 1L, indexed_at = 1L)

    private fun row(id: String, missing: Boolean = false, spam: Boolean = false): InboxItem = InboxItem(
        id = id,
        thread_token = null,
        thread_message_count = 1,
        sender_name = if (missing) "" else "Sender",
        sender_email = if (missing) "" else "sender@example.com",
        subject = if (missing) "" else "Subject",
        preview = if (missing) "" else "Preview",
        timestamp = "2026-04-26T10:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = spam,
        labels = emptyList(),
        is_decrypt_pending = missing,
        is_envelope_missing = missing,
        raw_item = item(id),
    )

    private fun TestScope.stub_slow_envelope_walk(
        missing_ids: Set<String> = setOf("m1"),
        body_ids: Set<String> = emptySet(),
        fill: suspend (List<InboxItem>) -> Map<String, InboxItem>,
    ): MutableList<Long> {
        val requests = mutableListOf<Long>()
        coEvery { dao.get_all_ids() } returns emptyList()
        pages[null] = page(listOf("m1"), "c1")
        pages["c1"] = page(listOf("a1"), "c2")
        pages["c2"] = page(listOf("a2"), "c3")
        pages["c3"] = page(listOf("a3"), "c4")
        pages["c4"] = page(listOf("a4"), null)
        coEvery {
            mail_api.list_messages(
                limit = 200, cursor = any(), item_type = "all", is_trashed = false,
                is_archived = false, is_spam = false, skip_total = any(),
            )
        } coAnswers {
            requests.add(testScheduler.currentTime)
            delay(100)
            pages[arg<String?>(1)] ?: MailItemsListResponse()
        }
        coEvery { repository.decrypt_items_for_cache(any()) } coAnswers {
            delay(7_000)
            firstArg<List<MailItem>>().map { row(it.id) }
        }
        coEvery { repository.decrypt_items_for_index_walk(any()) } answers {
            val batch = firstArg<List<MailItem>>()
            IndexWalkPage(
                items = batch.map { row(it.id, missing = it.id in missing_ids) },
                bodies = batch.filter { it.id in body_ids }.associate { it.id to body_row(it.id) },
            )
        }
        coEvery { repository.refill_missing_envelopes(any()) } coAnswers { fill(firstArg()) }
        return requests
    }

    @Test
    fun `a slow envelope fill does not delay later pages`() = runTest {
        var fill_started_ms = -1L
        var fill_finished_ms = -1L
        val requests = stub_slow_envelope_walk { items ->
            fill_started_ms = testScheduler.currentTime
            delay(7_000)
            fill_finished_ms = testScheduler.currentTime
            items.associate { it.id to row(it.id) }
        }

        manager.refresh_index_and_wait()

        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), requests)
        assertEquals(100L, fill_started_ms)
        assertEquals(7_100L, fill_finished_ms)
        assertEquals(7_100L, testScheduler.currentTime)
        coVerify(exactly = 0) { repository.decrypt_items_for_cache(any()) }
    }

    @Test
    fun `a deferred envelope fill is cached with the scope flags`() = runTest {
        stub_slow_envelope_walk { items -> items.associate { it.id to row(it.id, spam = true) } }

        manager.refresh_index_and_wait()

        coVerify(exactly = 1) {
            dao.insert_all(match { rows -> rows.singleOrNull()?.let { it.id == "m1" && !it.is_spam } == true })
        }
    }

    @Test
    fun `a failed envelope fill leaves the message unindexed without blocking`() = runTest {
        val requests = stub_slow_envelope_walk { _ -> emptyMap() }

        manager.refresh_index_and_wait()

        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), requests)
        coVerify(exactly = 0) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
        assertEquals(setOf("m1"), prefs_values["poisoned_ids"])
    }

    @Test
    fun `cancelling a walk cancels its pending envelope fill`() = runTest {
        var fill_cancelled = false
        stub_slow_envelope_walk { _ ->
            try {
                delay(60_000)
                emptyMap()
            } catch (cancelled: CancellationException) {
                fill_cancelled = true
                throw cancelled
            }
        }
        val walk = launch { manager.refresh_index_and_wait() }

        advanceTimeBy(1_000)
        walk.cancelAndJoin()
        advanceUntilIdle()

        assertTrue(fill_cancelled)
        coVerify(exactly = 0) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
    }

    @Test
    fun `pausing skips envelope fills that have not started`() = runTest {
        stub_slow_envelope_walk { items -> items.associate { it.id to row(it.id) } }
        val walk = launch { manager.refresh_index_and_wait() }

        advanceTimeBy(50)
        manager.pause_indexing()
        advanceUntilIdle()
        walk.join()

        coVerify(exactly = 0) { repository.refill_missing_envelopes(any()) }
        coVerify(exactly = 0) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
        assertEquals(null, prefs_values["poisoned_ids"])
    }

    @Test
    fun `a refresh waits for a walk another caller already started`() = runTest {
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        pages[null] = page(emptyList(), null)
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } coAnswers {
            entered.complete(Unit)
            release.await()
            pages[secondArg<String?>()] ?: MailItemsListResponse()
        }

        manager.resume_indexing()
        entered.await()
        val waiter = launch { manager.refresh_index_and_wait() }
        runCurrent()

        assertTrue(waiter.isActive)
        assertEquals(null, prefs_values["index_complete"])
        release.complete(Unit)
        waiter.join()

        assertEquals(true, prefs_values["index_complete"])
    }

    private fun stub_inbox_pages(answer: suspend (attempt: Int) -> MailItemsListResponse): () -> Int {
        var attempts = 0
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } coAnswers { answer(++attempts) }
        return { attempts }
    }

    @Test
    fun `a failing page is retried before the walk gives up`() = runTest {
        val attempts = stub_inbox_pages { attempt ->
            if (attempt <= 2) throw ApiError.NetworkError
            page(emptyList(), null)
        }

        manager.refresh_index_and_wait()

        assertEquals(3, attempts())
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `a page that keeps failing aborts the walk and leaves it incomplete`() = runTest {
        val attempts = stub_inbox_pages { throw ApiError.ServerError(503) }

        manager.refresh_index_and_wait()

        assertEquals(4, attempts())
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `an unauthorized page is not retried`() = runTest {
        val attempts = stub_inbox_pages { throw ApiError.UnauthorizedError }

        manager.refresh_index_and_wait()

        assertEquals(1, attempts())
        assertEquals(null, prefs_values["index_complete"])
    }

    private val persisted_ids = mutableListOf<String>()
    private val asc_cursors = mutableListOf<String?>()

    private fun stub_two_ended(asc: Map<String?, MailItemsListResponse>, failing_asc_cursor: String? = null) {
        coEvery { repository.decrypt_items_for_index_walk(any()) } coAnswers {
            IndexWalkPage(firstArg<List<MailItem>>().map { row(it.id) })
        }
        coEvery { dao.insert_all(any()) } coAnswers {
            firstArg<List<org.astermail.android.storage.search.DecryptedMailEntity>>().mapTo(persisted_ids) { it.id }
        }
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                order = "asc",
                skip_total = any(),
            )
        } coAnswers {
            val cursor = secondArg<String?>()
            asc_cursors.add(cursor)
            if (cursor != null && cursor == failing_asc_cursor) throw ApiError.ServerError(503)
            asc[cursor] ?: MailItemsListResponse()
        }
    }

    @Test
    fun `the oldest end is walked from the other side and the two walks meet`() = runTest {
        pages[null] = timed_page(listOf("m0" to 50, "m1" to 40), "d1")
        pages["d1"] = timed_page(listOf("m2" to 30, "m3" to 20), "d2")
        pages["d2"] = timed_page(listOf("m4" to 10, "m5" to 5), null)
        stub_slow_head { null }
        stub_two_ended(
            mapOf(
                null to timed_page(listOf("m5" to 5, "m4" to 10), "a1"),
                "a1" to timed_page(listOf("m3" to 20, "m2" to 30), "a2"),
                "a2" to timed_page(listOf("m1" to 40, "m0" to 50), null),
            ),
        )

        manager.refresh_index_and_wait()

        assertEquals(setOf("m0", "m1", "m2", "m3", "m4", "m5"), persisted_ids.toSet())
        assertEquals(persisted_ids.size, persisted_ids.toSet().size)
        assertTrue(asc_cursors.isNotEmpty())
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `progress counts every message persisted by a two ended walk`() = runTest {
        pages[null] = timed_page(listOf("m0" to 50, "m1" to 40), "d1")
        pages["d1"] = timed_page(listOf("m2" to 30, "m3" to 20), "d2")
        pages["d2"] = timed_page(listOf("m4" to 10, "m5" to 5), null)
        stub_slow_head { null }
        stub_two_ended(
            mapOf(
                null to timed_page(listOf("m5" to 5, "m4" to 10), "a1"),
                "a1" to timed_page(listOf("m3" to 20, "m2" to 30), "a2"),
                "a2" to timed_page(listOf("m1" to 40, "m0" to 50), null),
            ),
        )
        val indexed_before_batch = mutableListOf<Int>()
        val batch_sizes = mutableListOf<Int>()
        coEvery { repository.decrypt_items_for_index_walk(any()) } coAnswers {
            val batch = firstArg<List<MailItem>>()
            indexed_before_batch.add(manager.index_progress.value?.indexed ?: 0)
            batch_sizes.add(batch.size)
            IndexWalkPage(batch.map { row(it.id) })
        }

        manager.refresh_index_and_wait()

        assertEquals(6, persisted_ids.size)
        assertEquals(batch_sizes.runningFold(0, Int::plus).dropLast(1), indexed_before_batch)
    }

    @Test
    fun `a walk that only checks for new mail never starts the oldest end walker`() = runTest {
        stub_two_ended(emptyMap())
        inbox_total = 400
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        pages["c1"] = page(ids("k", 200, 400), null)
        mark_completed(fresh = true)

        manager.refresh_index_and_wait()

        assertEquals(emptyList<String?>(), asc_cursors)
    }

    private fun stub_slow_head(fail_cursor: () -> String?) {
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } coAnswers {
            val cursor = secondArg<String?>()
            delay(50)
            if (cursor != null && cursor == fail_cursor()) throw ApiError.ServerError(503)
            pages[cursor] ?: MailItemsListResponse()
        }
    }

    @Test
    fun `the oldest end walker keeps its place so a later walk resumes it`() = runTest {
        pages[null] = timed_page(listOf("m0" to 59), "d1")
        pages["d1"] = timed_page(listOf("m1" to 58), "d2")
        pages["d2"] = timed_page(listOf("m2" to 57), null)
        var failing: String? = "d2"
        stub_slow_head { failing }
        stub_two_ended(
            mapOf(
                null to timed_page(listOf("p0a" to 1, "p0b" to 2), "a1"),
                "a1" to timed_page(listOf("p1a" to 3, "p1b" to 4), "a2"),
                "a2" to timed_page(listOf("p2a" to 5, "p2b" to 6), "a3"),
                "a3" to timed_page(listOf("p3a" to 7, "p3b" to 8), "a4"),
                "a4" to timed_page(listOf("p4a" to 9, "p4b" to 10), "a5"),
                "a5" to timed_page(listOf("p5a" to 11, "p5b" to 12), null),
            ),
        )

        manager.refresh_index_and_wait()

        assertEquals(null, prefs_values["index_complete"])
        val saved = prefs_values["walk_tail_cursor_0"] as String
        val processed_pages = saved.removePrefix("a").toInt()
        assertTrue(processed_pages >= 1)
        assertEquals(
            setOf("p${processed_pages - 1}a", "p${processed_pages - 1}b"),
            prefs_values["walk_tail_frontier_0"],
        )

        failing = null
        asc_cursors.clear()
        coEvery { dao.get_all_ids() } answers { persisted_ids.toList() }
        manager.refresh_index_and_wait()

        assertEquals(saved, asc_cursors.firstOrNull())
    }

    @Test
    fun `an oldest end walker without a next cursor is dropped and the head finishes the pass`() = runTest {
        pages[null] = page(listOf("m0", "m1"), null)
        stub_slow_head { null }
        stub_two_ended(mapOf(null to MailItemsListResponse(items = listOf(item("m9")), has_more = true, next_cursor = null)))

        manager.refresh_index_and_wait()

        assertEquals(1, asc_cursors.size)
        assertTrue(persisted_ids.containsAll(listOf("m0", "m1")))
        assertEquals(true, prefs_values["index_complete"])
    }

    private fun timed_item(id: String, minute: Int): MailItem {
        val stamp = "2026-04-26T10:%02d:00Z".format(minute)
        return item(id).copy(message_ts = stamp, created_at = stamp)
    }

    private fun timed_page(entries: List<Pair<String, Int>>, next: String?): MailItemsListResponse =
        MailItemsListResponse(
            items = entries.map { (id, minute) -> timed_item(id, minute) },
            has_more = next != null,
            next_cursor = next,
        )

    @Test
    fun `a server that ignores the ascending order never ends the pass early`() = runTest {
        val newest_first = mapOf(
            null to timed_page(listOf("m0" to 50, "m1" to 40), "c1"),
            "c1" to timed_page(listOf("m2" to 30, "m3" to 20), "c2"),
            "c2" to timed_page(listOf("m4" to 10, "m5" to 5), null),
        )
        pages.putAll(newest_first)
        stub_slow_head { null }
        stub_two_ended(newest_first)

        manager.refresh_index_and_wait()

        assertEquals(setOf("m0", "m1", "m2", "m3", "m4", "m5"), persisted_ids.toSet())
        assertEquals(true, prefs_values["index_complete"])
        assertEquals(null, prefs_values["walk_tail_cursor_0"])
    }

    @Test
    fun `resetting the head forgets the saved tail so the pass is not ended early`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(listOf("n1") + ids("k", 0, 199), "c1")
        pages["c1"] = page(ids("k", 199, 399), "c2")
        pages["c2"] = page(ids("x", 0, 100), null)
        save_walk_state(0 to "bad")
        prefs_values["walk_tail_cursor_0"] = "a3"
        prefs_values["walk_tail_frontier_0"] = setOf("k250")
        prefs_values["walk_tail_stamp_0"] = 1_000L
        stub_inbox_walk(rejected = setOf("bad"))

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1", "bad", null, "c1", "c2"), fetched_cursors)
        assertEquals(true, prefs_values["index_complete"])
        assertEquals(null, prefs_values["walk_tail_cursor_0"])
    }

    @Test
    fun `a rejected oldest end page is discarded and a lone first page that claims more is not trusted`() = runTest {
        pages[null] = timed_page(listOf("m0" to 50, "m1" to 40), "c1")
        pages["c1"] = timed_page(listOf("m2" to 30, "m3" to 20), "c2")
        pages["c2"] = timed_page(listOf("m4" to 10, "m5" to 5), null)
        stub_slow_head { null }
        stub_two_ended(mapOf(null to timed_page(listOf("z9" to 1), "a1")))

        manager.refresh_index_and_wait()

        assertEquals(setOf("m0", "m1", "m2", "m3", "m4", "m5"), persisted_ids.toSet())
        assertEquals(true, prefs_values["index_complete"])
        assertEquals(null, prefs_values["walk_tail_cursor_0"])
    }

    @Test
    fun `a session that ends at its time limit saves the position it reached once fills settle`() = runTest {
        manager.walk_clock = { testScheduler.currentTime }
        pages[null] = page(listOf("m0"), "c1")
        pages["c1"] = page(listOf("m1"), "c2")
        pages["c2"] = page(listOf("m2"), "c3")
        pages["c3"] = page(listOf("e3"), "c4")
        pages["c4"] = page(listOf("m4"), null)
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } coAnswers {
            delay(190_000)
            pages[secondArg<String?>()] ?: MailItemsListResponse()
        }
        coEvery { repository.decrypt_items_for_index_walk(any()) } coAnswers {
            IndexWalkPage(firstArg<List<MailItem>>().map { row(it.id, missing = it.id.startsWith("e")) })
        }
        coEvery { repository.refill_missing_envelopes(any()) } coAnswers {
            delay(5_000)
            mapOf("e3" to row("e3"))
        }
        coEvery { dao.insert_all(any()) } coAnswers {
            firstArg<List<org.astermail.android.storage.search.DecryptedMailEntity>>().mapTo(persisted_ids) { it.id }
        }

        manager.refresh_index_and_wait()

        assertEquals(null, prefs_values["index_complete"])
        assertTrue(persisted_ids.contains("e3"))
        assertEquals("c4", prefs_values["walk_cursor_0"])
    }

    private fun minute_stamp(minute: Int): Long =
        org.astermail.android.ui.search.parse_item_timestamp("2026-04-26T10:%02d:00Z".format(minute))

    @Test
    fun `a resumed tail that re-reads its own indexed pages keeps going instead of declaring a meeting`() = runTest {
        coEvery { dao.get_all_ids() } returns listOf("k1", "k2")
        pages[null] = timed_page(listOf("h0" to 59), "c1")
        pages["c1"] = timed_page(listOf("h1" to 39), "c2")
        pages["c2"] = timed_page(listOf("h2" to 38), "c3")
        pages["c3"] = timed_page(listOf("h3" to 37), "c4")
        pages["c4"] = timed_page(listOf("h4" to 36), null)
        save_walk_state(0 to "c1")
        prefs_values["walk_head_stamp_0"] = minute_stamp(40)
        prefs_values["walk_tail_cursor_0"] = "a1"
        prefs_values["walk_tail_stamp_0"] = minute_stamp(2)
        prefs_values["walk_tail_frontier_0"] = setOf("z0")
        stub_slow_head { null }
        stub_two_ended(
            mapOf(
                "a1" to timed_page(listOf("k1" to 3, "k2" to 4), "a2"),
                "a2" to timed_page(listOf("t1" to 5, "t2" to 6), "a3"),
                "a3" to timed_page(listOf("t3" to 7, "t4" to 8), "a4"),
                "a4" to timed_page(listOf("t5" to 9, "t6" to 10), null),
            ),
        )

        manager.refresh_index_and_wait()

        assertTrue(persisted_ids.containsAll(listOf("t1", "t2", "t3", "t4")))
    }

    @Test
    fun `a resumed tail cannot end the pass before the head has caught up on new mail`() = runTest {
        coEvery { dao.get_all_ids() } returns listOf("k1", "k2", "k3")
        pages[null] = timed_page(listOf("h0" to 59), "p1")
        pages["p1"] = timed_page(listOf("h1" to 58), "p2")
        pages["p2"] = timed_page(listOf("k1" to 10), "p3")
        pages["c1"] = timed_page(listOf("h2" to 38), "c2")
        pages["c2"] = timed_page(listOf("h3" to 37), null)
        save_walk_state(0 to "c1")
        prefs_values["walk_head_stamp_0"] = minute_stamp(40)
        prefs_values["walk_tail_cursor_0"] = "a1"
        prefs_values["walk_tail_stamp_0"] = minute_stamp(2)
        prefs_values["walk_tail_frontier_0"] = setOf("z0")
        stub_slow_head { null }
        stub_two_ended(
            mapOf(
                "a1" to timed_page(listOf("k1" to 3, "k2" to 4, "k3" to 45), "a2"),
                "a2" to MailItemsListResponse(),
            ),
        )

        manager.refresh_index_and_wait()

        assertTrue(persisted_ids.containsAll(listOf("h0", "h1")))
    }

    @Test
    fun `a resumed tail that moves backward is abandoned and cannot end the pass`() = runTest {
        pages[null] = timed_page(listOf("m0" to 50), "c1")
        pages["c1"] = timed_page(listOf("m1" to 40), "c2")
        pages["c2"] = timed_page(listOf("m2" to 30), null)
        save_walk_state(0 to "c1")
        prefs_values["walk_tail_cursor_0"] = "a3"
        prefs_values["walk_tail_frontier_0"] = setOf("z1")
        prefs_values["walk_tail_stamp_0"] = org.astermail.android.ui.search.parse_item_timestamp("2026-04-26T10:30:00Z")
        stub_slow_head { null }
        stub_two_ended(mapOf("a3" to timed_page(listOf("z2" to 5, "z3" to 6), null)))

        manager.refresh_index_and_wait()

        assertTrue(persisted_ids.containsAll(listOf("m0", "m1", "m2")))
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `a network outage is waited out and the walk continues`() = runTest {
        var offline = true
        val attempts = stub_inbox_pages {
            if (offline) throw ApiError.NetworkError
            page(emptyList(), null)
        }
        var on_available: (() -> Unit)? = null
        val no_unregister: () -> Unit = {}
        manager.register_network_callback = { callback ->
            on_available = callback
            no_unregister
        }

        val walk = launch { manager.refresh_index_and_wait() }
        advanceTimeBy(14_000)
        runCurrent()

        assertEquals(4, attempts())
        assertEquals(null, prefs_values["index_complete"])
        offline = false
        on_available!!.invoke()
        advanceUntilIdle()
        walk.join()

        assertEquals(5, attempts())
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `pausing while waiting for the network ends the walk`() = runTest {
        val attempts = stub_inbox_pages { throw ApiError.NetworkError }
        var registrations = 0
        var unregistrations = 0
        val unregister: () -> Unit = { unregistrations++ }
        manager.register_network_callback = {
            registrations++
            unregister
        }

        val walk = launch { manager.refresh_index_and_wait() }
        advanceTimeBy(14_000)
        runCurrent()
        assertTrue(registrations > 0)
        assertTrue(walk.isActive)
        manager.pause_indexing()
        advanceTimeBy(15_000)
        runCurrent()
        walk.join()

        assertEquals(registrations, unregistrations)
        assertEquals(4, attempts())
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `a network that reports available but keeps failing stops after five waits`() = runTest {
        val attempts = stub_inbox_pages { throw ApiError.NetworkError }
        var registrations = 0
        val no_unregister: () -> Unit = {}
        manager.register_network_callback = { callback ->
            registrations++
            callback()
            no_unregister
        }

        manager.refresh_index_and_wait()

        assertEquals(24, attempts())
        assertEquals(5, registrations)
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `a failure to watch the network ends the walk with the original request failing`() = runTest {
        val attempts = stub_inbox_pages { throw ApiError.NetworkError }
        manager.register_network_callback = { throw IllegalStateException("no connectivity service") }

        manager.refresh_index_and_wait()

        assertEquals(4, attempts())
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `a server error does not wait for the network`() = runTest {
        stub_inbox_pages { throw ApiError.ServerError(503) }
        var registered = false
        val no_unregister: () -> Unit = {}
        manager.register_network_callback = {
            registered = true
            no_unregister
        }

        manager.refresh_index_and_wait()

        assertEquals(false, registered)
    }

    @Test
    fun `the next page is requested while the current page is processed`() = runTest {
        val events = mutableListOf<String>()
        pages[null] = page(listOf("n1"), "c1")
        pages["c1"] = page(emptyList(), null)
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } coAnswers {
            val cursor = secondArg<String?>()
            events.add("list:$cursor")
            pages[cursor] ?: MailItemsListResponse()
        }
        coEvery { repository.decrypt_items_for_index_walk(any()) } coAnswers {
            events.add("decrypt:start")
            delay(500)
            events.add("decrypt:end")
            IndexWalkPage(listOf(row("n1")))
        }

        manager.refresh_index_and_wait()

        assertTrue(events.toString(), events.indexOf("list:c1") in 0 until events.indexOf("decrypt:end"))
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `a page that fails in the background aborts the walk after the current page is saved`() = runTest {
        pages[null] = page(listOf("n1"), "c1")
        val events = mutableListOf<String>()
        coEvery { repository.decrypt_items_for_index_walk(any()) } coAnswers {
            delay(500)
            events.add("decrypt:end")
            IndexWalkPage(listOf(row("n1")))
        }
        var failures = 0
        coEvery {
            mail_api.list_messages(
                limit = 200,
                cursor = any(),
                item_type = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                skip_total = any(),
            )
        } coAnswers {
            val cursor = secondArg<String?>()
            if (cursor == "c1") {
                if (failures == 0) events.add("list:c1")
                failures++
                throw ApiError.ServerError(503)
            }
            pages[cursor] ?: MailItemsListResponse()
        }

        manager.refresh_index_and_wait()

        assertEquals(4, failures)
        assertTrue(events.toString(), events.indexOf("list:c1") in 0 until events.indexOf("decrypt:end"))
        coVerify(exactly = 1) { dao.insert_all(match { rows -> rows.any { it.id == "n1" } }) }
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `a paused walk stops retrying a failing page`() = runTest {
        val attempts = stub_inbox_pages { attempt ->
            manager.pause_indexing()
            throw ApiError.NetworkError
        }

        manager.refresh_index_and_wait()

        assertEquals(1, attempts())
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `body completeness follows the database after each walk`() = runTest {
        pages[null] = page(emptyList(), null)
        coEvery { body_dao.unindexed_head(1) } returns listOf(mockk(relaxed = true))

        manager.refresh_index_and_wait()
        assertEquals(false, manager.body_index_complete.value)

        coEvery { body_dao.unindexed_head(1) } returns emptyList()
        manager.refresh_index_and_wait()
        assertEquals(true, manager.body_index_complete.value)
    }

    @Test
    fun `a timed out drain releases unattempted placeholders`() = runTest {
        stub_slow_envelope_walk(missing_ids = setOf("m1", "m2")) { _ ->
            delay(60_000)
            emptyMap()
        }
        pages["c1"] = page(listOf("m2"), "c2")

        manager.refresh_index_and_wait()

        assertEquals(null, prefs_values["poisoned_ids"])
        coVerify(exactly = 0) { dao.insert_all(match { rows -> rows.any { it.id == "m1" || it.id == "m2" } }) }
    }

    @Test
    fun `a landed envelope fill is visible to later scopes`() = runTest {
        stub_slow_envelope_walk { items ->
            delay(7_000)
            items.associate { it.id to row(it.id) }
        }
        coEvery {
            mail_api.list_messages(
                limit = 200, cursor = any(), item_type = "received", is_trashed = null,
                is_archived = true, is_spam = null, skip_total = any(),
            )
        } returns page(listOf("m1"), null)

        manager.refresh_index_and_wait()

        coVerify(exactly = 1) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
        coVerify(exactly = 1) { dao.mark_archived(match { "m1" in it }) }
    }

    @Test
    fun `a fill in flight when indexing is paused is not written`() = runTest {
        stub_slow_envelope_walk { items ->
            delay(7_000)
            items.associate { it.id to row(it.id) }
        }
        val walk = launch { manager.refresh_index_and_wait() }

        advanceTimeBy(1_000)
        manager.pause_indexing()
        advanceUntilIdle()
        walk.join()

        coVerify(exactly = 1) { repository.refill_missing_envelopes(any()) }
        coVerify(exactly = 0) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
        assertEquals(null, prefs_values["poisoned_ids"])
    }

    @Test
    fun `a drain timeout in one scope does not disable fills in the next`() = runTest {
        stub_slow_envelope_walk(missing_ids = setOf("m1", "m3")) { items ->
            if (items.any { it.id == "m1" }) {
                delay(60_000)
                emptyMap()
            } else {
                delay(100)
                items.associate { it.id to row(it.id) }
            }
        }
        coEvery {
            mail_api.list_messages(
                limit = 200, cursor = any(), item_type = "received", is_trashed = null,
                is_archived = true, is_spam = null, skip_total = any(),
            )
        } returns page(listOf("m3"), null)

        manager.refresh_index_and_wait()

        coVerify(exactly = 1) { dao.insert_all(match { rows -> rows.any { it.id == "m3" } }) }
        coVerify(exactly = 0) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
        assertEquals(null, prefs_values["poisoned_ids"])
    }

    @Test
    fun `bodies from the walk are indexed for persisted rows only`() = runTest {
        stub_slow_envelope_walk(body_ids = setOf("m1", "a1", "a2", "a3", "a4")) { _ -> emptyMap() }

        manager.refresh_index_and_wait()

        coVerify(exactly = 4) { body_dao.replace_all(any(), any()) }
        coVerify(exactly = 0) { body_dao.replace_all(match { rows -> rows.any { it.message_id == "m1" } }, any()) }
        coVerify(exactly = 1) { body_dao.replace_all(match { rows -> rows.map { it.message_id } == listOf("a1") }, any()) }
    }

    @Test
    fun `a walk without bodies writes none`() = runTest {
        stub_slow_envelope_walk { _ -> emptyMap() }

        manager.refresh_index_and_wait()

        coVerify(exactly = 0) { body_dao.replace_all(any(), any()) }
    }

    @Test
    fun `a failed body write does not stop the walk`() = runTest {
        coEvery { body_dao.replace_all(any(), any()) } throws IllegalStateException("db")
        val requests = stub_slow_envelope_walk(body_ids = setOf("a1", "a2", "a3", "a4")) { _ -> emptyMap() }

        manager.refresh_index_and_wait()

        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), requests)
        coVerify(exactly = 4) { dao.insert_all(match { rows -> rows.single().id.startsWith("a") }) }
    }

    @Test
    fun `a deferred envelope fill does not write bodies`() = runTest {
        stub_slow_envelope_walk(body_ids = setOf("m1")) { items -> items.associate { it.id to row(it.id) } }

        manager.refresh_index_and_wait()

        coVerify(exactly = 1) { dao.insert_all(match { rows -> rows.any { it.id == "m1" } }) }
        coVerify(exactly = 0) { body_dao.replace_all(any(), any()) }
    }

    @Test
    fun `progress reports how many messages are indexed`() = runTest {
        coEvery { dao.get_all_ids() } returns emptyList()
        pages[null] = page(listOf("a1", "a2", "a3"), "c1")
        pages["c1"] = MailItemsListResponse(
            items = listOf(item("a4"), item("a5").copy(item_type = "sent"), item("a6")),
            has_more = true,
            next_cursor = "c2",
            total = 0,
        )
        pages["c2"] = page(listOf("a7"), null)
        coEvery { repository.decrypt_items_for_index_walk(any()) } answers {
            IndexWalkPage(firstArg<List<MailItem>>().map { row(it.id) })
        }
        track_cursors()

        manager.refresh_index_and_wait()

        assertEquals(listOf(null, 3, 5), seen_progress.map { it?.indexed })
    }

    private fun save_walk_state(vararg cursors: Pair<Int, String>, done: Set<Int> = emptySet(), age_ms: Long = 0L) {
        cursors.forEach { (scope, cursor) -> prefs_values["walk_cursor_$scope"] = cursor }
        done.forEach { prefs_values["walk_done_$it"] = true }
        prefs_values["walk_state_at"] = System.currentTimeMillis() - age_ms
        prefs_values["walk_owner"] = walk_owner_tag("account-a")
    }

    @Test
    fun `a saved walk from another account is discarded`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        save_walk_state(0 to "c5")
        account_id = "account-b"
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1"), fetched_cursors)
        assertEquals(null, prefs_values["walk_cursor_0"])
    }

    @Test
    fun `a saved oldest end walk is not resumed into an empty index`() = runTest {
        pages[null] = timed_page(listOf("m0" to 50), "c1")
        pages["c1"] = timed_page(listOf("m1" to 40), null)
        save_walk_state(0 to "c1")
        prefs_values["walk_head_stamp_0"] = minute_stamp(40)
        prefs_values["walk_tail_cursor_0"] = "a1"
        prefs_values["walk_tail_stamp_0"] = minute_stamp(2)
        prefs_values["walk_tail_frontier_0"] = setOf("o1")
        stub_slow_head { null }
        stub_two_ended(
            mapOf(
                null to timed_page(listOf("o0" to 1, "o1" to 2), "a1"),
                "a1" to timed_page(listOf("t1" to 3, "t2" to 4), null),
            ),
        )

        manager.refresh_index_and_wait()

        assertEquals(null, asc_cursors.firstOrNull())
        assertTrue(persisted_ids.containsAll(listOf("o0", "o1")))
    }

    @Test
    fun `a saved walk records which account it belongs to`() = runTest {
        coEvery { dao.get_all_ids() } returns emptyList()
        pages[null] = page(ids("x", 0, 100), "c1")
        pages["c1"] = page(ids("x", 100, 200), "c2")
        stub_inbox_walk(rejected = setOf("c2"))

        manager.refresh_index_and_wait()

        assertEquals("c2", prefs_values["walk_cursor_0"])
        assertEquals(walk_owner_tag("account-a"), prefs_values["walk_owner"])
    }

    private fun stub_inbox_walk(rejected: Set<String?> = emptySet()) {
        coEvery {
            mail_api.list_messages(
                limit = 200, cursor = any(), item_type = "all", is_trashed = false,
                is_archived = false, is_spam = false, skip_total = any(),
            )
        } coAnswers {
            val cursor = arg<String?>(1)
            fetched_cursors.add(cursor)
            if (cursor in rejected) throw IllegalStateException("rejected")
            pages[cursor] ?: MailItemsListResponse()
        }
        coEvery { repository.decrypt_items_for_index_walk(any()) } answers {
            IndexWalkPage(firstArg<List<MailItem>>().map { row(it.id) })
        }
    }

    @Test
    fun `a resumed walk catches up the head then continues from the saved cursor`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(listOf("n1") + ids("k", 0, 199), "c1")
        pages["c1"] = page(ids("k", 199, 399), "c2")
        pages["c5"] = page(ids("x", 0, 200), "c6")
        pages["c6"] = page(ids("x", 200, 300), null)
        save_walk_state(0 to "c5")
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1", "c5", "c6"), fetched_cursors)
        assertEquals(true, prefs_values["index_complete"])
        assertEquals(null, prefs_values["walk_cursor_0"])
    }

    @Test
    fun `a rejected saved cursor falls back to a full walk`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(listOf("n1") + ids("k", 0, 199), "c1")
        pages["c1"] = page(ids("k", 199, 399), "c2")
        pages["c2"] = page(ids("x", 0, 100), null)
        save_walk_state(0 to "bad")
        stub_inbox_walk(rejected = setOf("bad"))

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1", "bad", null, "c1", "c2"), fetched_cursors)
        assertEquals(true, prefs_values["index_complete"])
        assertEquals(null, prefs_values["walk_cursor_0"])
    }

    @Test
    fun `an empty page at the saved cursor falls back to a full walk`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(listOf("n1") + ids("k", 0, 199), "c1")
        pages["c1"] = page(ids("k", 199, 399), "c2")
        pages["c2"] = page(ids("x", 0, 100), null)
        save_walk_state(0 to "c9")
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1", "c9", null, "c1", "c2"), fetched_cursors)
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `an interrupted walk saves the cursor of the next page`() = runTest {
        coEvery { dao.get_all_ids() } returns emptyList()
        pages[null] = page(ids("x", 0, 100), "c1")
        pages["c1"] = page(ids("x", 100, 200), "c2")
        pages["c2"] = page(ids("x", 200, 300), "c3")
        stub_inbox_walk(rejected = setOf("c3"))

        manager.refresh_index_and_wait()

        assertEquals("c3", prefs_values["walk_cursor_0"])
        assertEquals(null, prefs_values["index_complete"])
    }

    @Test
    fun `a stale saved cursor is ignored`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        save_walk_state(0 to "c5", age_ms = 25L * 60 * 60 * 1000)
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1"), fetched_cursors)
        assertEquals(null, prefs_values["walk_cursor_0"])
    }

    @Test
    fun `a folder finished in an earlier walk only catches up its head`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        save_walk_state(done = setOf(0))
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null), fetched_cursors)
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `clearing the index forgets the saved walk`() = runTest {
        save_walk_state(0 to "c5", done = setOf(1))

        manager.clear()

        assertEquals(null, prefs_values["walk_cursor_0"])
        assertEquals(null, prefs_values["walk_done_1"])
        assertEquals(null, prefs_values["walk_state_at"])
    }

    @Test
    fun `an interrupted head catch up makes the next walk start over`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(listOf("n1") + ids("k", 0, 199), "c1")
        pages["c1"] = page(listOf("n2") + ids("k", 199, 397), "c2")
        save_walk_state(0 to "c5")
        stub_inbox_walk(rejected = setOf("c2"))

        manager.refresh_index_and_wait()

        assertEquals(true, prefs_values["walk_head_dirty_0"])
        assertEquals("c5", prefs_values["walk_cursor_0"])
    }

    @Test
    fun `a head left dirty by an earlier walk drops the saved cursor`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        save_walk_state(0 to "c5")
        prefs_values["walk_head_dirty_0"] = true
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1"), fetched_cursors)
        assertEquals(true, prefs_values["index_complete"])
    }

    @Test
    fun `a page of only unindexed items does not end the head catch up`() = runTest {
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = MailItemsListResponse(
            items = listOf(item("s1").copy(item_type = "sent"), item("s2").copy(item_type = "sent")),
            has_more = true,
            next_cursor = "c1",
            total = 0,
        )
        pages["c1"] = page(ids("k", 0, 200), "c2")
        pages["c5"] = page(ids("x", 0, 100), null)
        save_walk_state(0 to "c5")
        stub_inbox_walk()

        manager.refresh_index_and_wait()

        assertEquals(listOf<String?>(null, "c1", "c5"), fetched_cursors)
    }

    @Test
    fun `the saved cursor does not advance while envelope fills are unsettled`() = runTest {
        stub_slow_envelope_walk { items ->
            delay(7_000)
            items.associate { it.id to row(it.id) }
        }
        coEvery {
            mail_api.list_messages(
                limit = 200, cursor = any(), item_type = "all", is_trashed = false,
                is_archived = false, is_spam = false, skip_total = any(),
            )
        } coAnswers {
            delay(100)
            val cursor = arg<String?>(1)
            if (cursor == "c3") throw IllegalStateException("rejected")
            pages[cursor] ?: MailItemsListResponse()
        }

        manager.refresh_index_and_wait()

        assertEquals(null, prefs_values["walk_cursor_0"])
    }

    @Test
    fun `a periodic full check of a completed index stays hidden`() = runTest {
        inbox_total = 400
        coEvery { dao.get_all_ids() } returns ids("k", 0, 400)
        pages[null] = page(ids("k", 0, 200), "c1")
        pages["c1"] = page(ids("k", 200, 400), null)
        mark_completed(fresh = false)
        track_cursors()

        manager.refresh_index_and_wait()

        assertEquals(listOf(null, "c1"), fetched_cursors)
        coVerify(exactly = 0) { repository.decrypt_items_for_index_walk(any()) }
        assertTrue(seen_progress.all { it == null })
        assertTrue(manager.index_ready.value)
        assertEquals(true, prefs_values["index_complete"])
    }
}
