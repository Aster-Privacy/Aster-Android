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

import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.verify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import org.astermail.android.storage.search.DecryptedMailEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.mail.BulkScopeResponse
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailUserStatsResponse
import org.astermail.android.api.mail.ReactionSummary
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.api.mail.ThreadWithMessages
import org.astermail.android.api.send.SimpleSendResponse
import org.astermail.android.ui.mail.MessageAttachment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MailViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var context: android.content.Context
    private lateinit var repository: MailRepository
    private lateinit var search_index_manager: SearchIndexManager
    private lateinit var folder_cache_store: FolderCacheStore
    private lateinit var identity_pins: org.astermail.android.mail.ratchet.RatchetIdentityPinStore
    private lateinit var vm: MailViewModel

    private fun new_view_model() = tracked(MailViewModel(
        context,
        repository,
        search_index_manager,
        folder_cache_store,
        identity_pins,
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
    )).also { it.foreground_check = { true } }

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        io.mockk.mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
        io.mockk.mockkStatic(android.util.Log::class)
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.w(any(), any<String>(), any()) } returns 0
        every { android.util.Log.w(any(), any<Throwable>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0
        every { android.util.Log.d(any(), any()) } returns 0
        context = mockk(relaxed = true)
        every { context.getString(org.astermail.android.R.string.something_went_wrong) } returns
            "Something went wrong"
        every { context.getString(org.astermail.android.R.string.error_generic) } returns
            "Something went wrong. Try again."
        repository = mockk(relaxed = true)
        every { repository.is_conversation_grouping_enabled } returns true
        every { repository.set_conversation_grouping(any()) } returns true
        every { repository.visible_order } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        search_index_manager = mockk(relaxed = true)
        folder_cache_store = mockk(relaxed = true)
        every { folder_cache_store.cached_stats(any()) } returns null
        every { repository.durable_async<Any?>(any()) } answers {
            kotlinx.coroutines.CompletableDeferred(
                kotlinx.coroutines.runBlocking { firstArg<suspend () -> Any?>().invoke() },
            )
        }
        every { repository.send_result_events } returns
            kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.new_mail_events } returns
            kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.pending_undo_send } returns
            kotlinx.coroutines.flow.MutableStateFlow(null)
        every { repository.optimistic_sends } returns
            kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        every { repository.reaction_holds } returns
            ReactionHoldQueue(kotlinx.coroutines.CoroutineScope(dispatcher)) { null }
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse())
        coEvery { repository.fetch_attachment_metas_for_messages(any()) } returns
            Result.success(emptyMap())
        coEvery { repository.fetch_raw_attachment_metas(any()) } returns Result.success(emptyMap())
        coEvery { repository.decrypt_attachment_metas(any(), any()) } returns emptyMap()
        every { repository.cached_attachment_metas(any()) } returns emptyMap()
        every { repository.local_attachment_metas(any()) } returns emptyMap()
        coEvery { repository.fetch_attachments_for_message(any()) } returns
            Result.success(emptyList())
        identity_pins = mockk(relaxed = true)
        every { identity_pins.unacknowledged_changes } returns
            kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        vm = tracked(MailViewModel(
            context,
            repository,
            search_index_manager,
            folder_cache_store,
            identity_pins,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        ))
    }

    private val tracked_models = mutableListOf<MailViewModel>()

    private fun tracked(model: MailViewModel) = model.also { tracked_models.add(it) }

    @After
    fun teardown() {
        tracked_models.forEach(live_sync_hub::unregister)
        tracked_models.forEach { it.viewModelScope.cancel() }
        tracked_models.clear()
        io.mockk.unmockkStatic(android.util.Log::class)
        io.mockk.unmockkStatic(Dispatchers::class)
        Dispatchers.resetMain()
    }

    private fun clear_dispatcher_records() {
        io.mockk.clearStaticMockk(
            Dispatchers::class,
            answers = false,
            recordedCalls = true,
            childMocks = false,
        )
    }

    private fun fake_inbox_page(
        count: Int = 3,
        has_more: Boolean = false,
        next_cursor: String? = null,
    ): InboxPage {
        val items = (1..count).map { i ->
            InboxItem(
                id = "id_$i",
                thread_token = "thread_$i",
                thread_message_count = 1,
                sender_name = "Sender $i",
                sender_email = "sender$i@example.com",
                subject = "Subject $i",
                preview = "Preview $i",
                timestamp = "2026-04-26T10:0$i:00Z",
                is_read = i % 2 == 0,
                is_starred = false,
                is_encrypted = true,
                has_attachments = false,
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                labels = emptyList(),
                raw_item = mockk(relaxed = true),
            )
        }
        return InboxPage(items, has_more, next_cursor, count)
    }

    @Test
    fun `folder_supports_scope_selection follows the repository for label folders`() {
        every { repository.folder_supports_bulk_scope("label:work_token") } returns true
        every { repository.folder_supports_bulk_scope("drafts") } returns false

        assertTrue(vm.folder_supports_scope_selection("label:work_token"))
        assertFalse(vm.folder_supports_scope_selection("drafts"))
    }

    @Test
    fun `mark_all_read_scope on a label folder uses the scope endpoint`() = runTest {
        every { repository.folder_supports_bulk_scope("label:work_token") } returns true
        coEvery { repository.mark_all_read_scope("label:work_token") } returns
            Result.success(BulkScopeResponse(affected_count = 180))

        vm.mark_all_read_scope("label:work_token")
        advanceUntilIdle()

        coVerify { repository.mark_all_read_scope("label:work_token") }
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_read_bulk(any()) }
    }

    private fun sent_row(id: String, labels: List<String> = emptyList()) =
        fake_inbox_page(1).items.first().copy(
            id = id,
            thread_token = "thread_$id",
            labels = labels,
            raw_item = MailItem(id = id, item_type = "sent"),
        )

    private fun TestScope.open_sent(supported: Boolean, rows: List<InboxItem>) {
        every { repository.supports_sent_moves } returns supported
        coEvery { repository.fetch_sent(any(), any(), any(), any(), any()) } returns
            Result.success(InboxPage(rows, false, null, rows.size))
        vm.load_inbox("sent", force = true)
        advanceUntilIdle()
    }

    @Test
    fun `a move from sent removes the row and undo returns it with the flag cleared`() = runTest {
        open_sent(true, listOf(sent_row("plain"), sent_row("filed", listOf("home"))))
        coEvery { repository.move_to_folder_bulk(any(), any(), any(), any()) } returns emptySet()
        var undo: (() -> Unit)? = null
        val collector = launch { vm.toast_events.collect { event -> event.on_undo?.let { undo = it } } }
        runCurrent()

        vm.move_to_folder_bulk(listOf("plain", "filed"), "work", "Work", with_undo = true)
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.isEmpty())
        coVerify { repository.move_to_folder_bulk(listOf("plain", "filed"), "work", null, true) }

        undo!!.invoke()
        advanceUntilIdle()

        coVerify { repository.add_label_bulk(listOf("filed"), "home", false) }
        coVerify { repository.remove_label_bulk(listOf("plain", "filed"), "work") }
        collector.cancel()
    }

    @Test
    fun `a move from sent sends no new field when the server lacks support`() = runTest {
        open_sent(false, listOf(sent_row("plain")))
        coEvery { repository.move_to_folder_bulk(any(), any(), any(), any()) } returns emptySet()

        vm.move_to_folder_bulk(listOf("plain"), "work", "Work")
        advanceUntilIdle()

        coVerify { repository.move_to_folder_bulk(listOf("plain"), "work", null, null) }
    }

    @Test
    fun `a move made outside the sent view keeps the row in sent`() = runTest {
        open_sent(true, listOf(sent_row("plain")))
        coEvery { repository.move_to_folder_bulk(any(), any(), any(), any()) } returns emptySet()

        vm.move_to_folder_bulk(listOf("plain"), "work", "Work", from_sent_view = false)
        advanceUntilIdle()

        coVerify { repository.move_to_folder_bulk(listOf("plain"), "work", null, null) }
        assertEquals(listOf("plain"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `load_inbox sets loading then populates items`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        assertTrue(vm.inbox_state.value.is_loading)

        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertFalse(state.is_loading)
        assertEquals(3, state.items.size)
        assertEquals("id_1", state.items[0].id)
        assertEquals("inbox", state.current_folder)
    }

    @Test
    fun `load_inbox error sets error message`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.failure(RuntimeException("network failure"))

        vm.load_inbox(force = true)
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertFalse(state.is_loading)
        assertEquals("Something went wrong. Try again.", state.error)
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun `load_inbox skips if already loaded same folder`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(2, vm.inbox_state.value.items.size)

        vm.load_inbox()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `load_inbox force reloads even when items exist`() = runTest {
        val page1 = fake_inbox_page(2)
        val page2 = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returnsMany
            listOf(Result.success(page1), Result.success(page2))

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(2, vm.inbox_state.value.items.size)

        vm.load_inbox(force = true)
        advanceUntilIdle()
        assertEquals(5, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_inbox with different folder triggers new fetch`() = runTest {
        val inbox_page = fake_inbox_page(3)
        val sent_page = fake_inbox_page(1)

        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(inbox_page)
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } returns Result.success(sent_page)

        vm.load_inbox("inbox")
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)
        assertEquals("inbox", vm.inbox_state.value.current_folder)

        vm.load_inbox("sent")
        advanceUntilIdle()
        assertEquals(1, vm.inbox_state.value.items.size)
        assertEquals("sent", vm.inbox_state.value.current_folder)
    }

    @Test
    fun `a sent load that never answers still clears the skeleton`() = runTest {
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }

        vm.load_inbox("sent")
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals("sent", state.current_folder)
        assertFalse(state.is_loading)
        assertFalse(state.initial)
    }

    @Test
    fun `a stalled warm cache read does not hold the inbox on the skeleton`() = runTest {
        every { search_index_manager.last_inbox_sync_at() } returns System.currentTimeMillis()
        coEvery { search_index_manager.get_warm_items(any()) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))

        vm.load_inbox("inbox", force = true)
        advanceTimeBy(WARM_CACHE_READ_TIMEOUT_MS - 1)
        assertTrue(vm.inbox_state.value.is_loading)

        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertFalse(state.is_loading)
        assertFalse(state.initial)
        assertEquals(3, state.items.size)
    }

    @Test
    fun `a sent load cancelled by refresh resolves the skeleton`() = runTest {
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }

        vm.load_inbox("sent")
        vm.refresh()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertFalse(state.is_loading)
        assertFalse(state.initial)
        assertFalse(state.is_refreshing)
    }

    @Test
    fun `a refresh that supersedes a cold load clears cache_pending`() = runTest {
        coEvery { folder_cache_store.rows(any(), any(), any()) } coAnswers { kotlinx.coroutines.awaitCancellation() }
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))

        vm.load_inbox("sent")
        assertTrue(vm.inbox_state.value.cache_pending)
        vm.refresh()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals(3, state.items.size)
        assertFalse(state.cache_pending)
        assertFalse(state.is_loading)
        assertFalse(state.initial)
    }

    @Test
    fun `restoring the saved list layout at startup keeps the disk cache`() = runTest {
        var clears = 0
        coEvery { folder_cache_store.clear_all() } coAnswers { clears++ }
        every { repository.set_conversation_grouping(false) } returns true
        every { repository.is_conversation_grouping_enabled } returns false
        every { repository.custom_categories_fingerprint } returns 7
        every { folder_cache_store.layout_signature() } returns
            folder_cache_layout_signature(grouping = false, list_order = null, custom_categories = 7)

        vm.set_conversation_grouping(false)
        advanceUntilIdle()

        assertEquals(0, clears)
    }

    @Test
    fun `changing the list layout clears the disk cache and records it`() = runTest {
        var clears = 0
        var recorded: String? = null
        coEvery { folder_cache_store.clear_all() } coAnswers { clears++ }
        every { folder_cache_store.set_layout_signature(any()) } answers { recorded = firstArg() }
        every { repository.set_conversation_grouping(false) } returns true
        every { repository.is_conversation_grouping_enabled } returns false
        every { repository.custom_categories_fingerprint } returns 7
        every { folder_cache_store.layout_signature() } returns
            folder_cache_layout_signature(grouping = true, list_order = null, custom_categories = 7)

        vm.set_conversation_grouping(false)
        advanceUntilIdle()

        assertEquals(1, clears)
        assertEquals(folder_cache_layout_signature(grouping = false, list_order = null, custom_categories = 7), recorded)
    }

    @Test
    fun `load_more appends items and updates cursor`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "cursor_1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)
        assertTrue(vm.inbox_state.value.has_more)

        val page2 = InboxPage(
            items = listOf(
                InboxItem(
                    id = "id_4", thread_token = "t4", thread_message_count = 1,
                    sender_name = "S4", sender_email = "s4@x.com",
                    subject = "Sub4", preview = "P4", timestamp = "2026-04-26T10:04:00Z",
                    is_read = false, is_starred = false, is_encrypted = true,
                    has_attachments = false, is_trashed = false, is_archived = false,
                    is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
                ),
            ),
            has_more = false,
            next_cursor = null,
            total = 4,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("cursor_1"), any(), any(), include_envelope = any()) } returns Result.success(page2)

        vm.load_more()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals(4, state.items.size)
        assertEquals("id_4", state.items.last().id)
        assertFalse(state.has_more)
        assertNull(state.next_cursor)
    }

    @Test
    fun `load_more continues past pages of already-loaded items`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        val duplicate_page = InboxPage(page1.items, has_more = true, next_cursor = "c2", total = 5)
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns Result.success(duplicate_page)
        val fresh_items = (4..5).map { i ->
            InboxItem(
                id = "id_$i", thread_token = "t$i", thread_message_count = 1,
                sender_name = "S$i", sender_email = "s$i@x.com",
                subject = "Sub$i", preview = "P$i", timestamp = "2026-04-26T10:0$i:00Z",
                is_read = false, is_starred = false, is_encrypted = true,
                has_attachments = false, is_trashed = false, is_archived = false,
                is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
            )
        }
        val fresh_page = InboxPage(fresh_items, has_more = false, next_cursor = null, total = 5)
        coEvery { repository.fetch_inbox(any(), cursor = eq("c2"), any(), any(), include_envelope = any()) } returns Result.success(fresh_page)

        vm.load_more()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals(5, state.items.size)
        assertEquals("id_5", state.items.last().id)
        assertFalse(state.is_loading_more)
        assertFalse(state.has_more)
    }

    private fun categorized_page(start: Int, count: Int, deals_every: Int, next: String?): InboxPage {
        val items = (start until start + count).map { i ->
            InboxItem(
                id = "id_$i", thread_token = "t$i", thread_message_count = 1,
                sender_name = "S$i", sender_email = "s$i@x.com",
                subject = "Sub$i", preview = "P$i", timestamp = "2026-04-26T10:00:00Z",
                is_read = false, is_starred = false, is_encrypted = true,
                has_attachments = false, is_trashed = false, is_archived = false,
                is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
                category = if (i % deals_every == 0) "deals" else "finance",
            )
        }
        return InboxPage(items, has_more = next != null, next_cursor = next, total = 1000)
    }

    @Test
    fun `load_more in a small category tab keeps paging until the tab gains a screenful`() = runTest {
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(categorized_page(1, 20, deals_every = 25, next = "c1"))
        vm.load_inbox()
        advanceUntilIdle()

        val cursors = listOf("c1", "c2", "c3", "c4", "c5", "c6")
        val requested = mutableListOf<String>()
        cursors.forEachIndexed { index, cursor ->
            val next = cursors.getOrNull(index + 1)
            coEvery { repository.fetch_inbox(any(), cursor = eq(cursor), any(), any(), include_envelope = any()) } answers {
                requested += cursor
                Result.success(categorized_page(100 + index * 100, 100, deals_every = 25, next = next))
            }
        }

        vm.load_more(tab_filter = { it.category == "deals" })
        advanceUntilIdle()

        val state = vm.inbox_state.value
        val deals = state.items.count { it.category == "deals" }
        assertTrue("deals rows: $deals", deals >= 10)
        assertFalse(state.is_loading_more)
        assertTrue(state.has_more)
        assertEquals(listOf("c1", "c2", "c3"), requested)
    }

    @Test
    fun `load_more without a tab filter still fetches one page`() = runTest {
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(categorized_page(1, 20, deals_every = 25, next = "c1"))
        vm.load_inbox()
        advanceUntilIdle()
        val requested = mutableListOf<String>()
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } answers {
            requested += "c1"
            Result.success(categorized_page(100, 100, deals_every = 25, next = "c2"))
        }
        coEvery { repository.fetch_inbox(any(), cursor = eq("c2"), any(), any(), include_envelope = any()) } answers {
            requested += "c2"
            Result.success(categorized_page(200, 100, deals_every = 25, next = null))
        }

        vm.load_more()
        advanceUntilIdle()

        assertEquals(listOf("c1"), requested)
        assertEquals(120, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_more in a category tab stops scanning once the time budget is spent`() = runTest {
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(categorized_page(1, 20, deals_every = 1000, next = "c1"))
        vm.load_inbox()
        advanceUntilIdle()

        var now_ms = 1_000_000L
        vm.load_more_clock_ms = { now_ms }
        val cursors = listOf("c1", "c2", "c3", "c4", "c5", "c6", "c7", "c8", "c9")
        val requested = mutableListOf<String>()
        cursors.forEachIndexed { index, cursor ->
            val next = cursors.getOrNull(index + 1)
            coEvery { repository.fetch_inbox(any(), cursor = eq(cursor), any(), any(), include_envelope = any()) } answers {
                requested += cursor
                now_ms += 2_000L
                Result.success(categorized_page(100 + index * 100, 100, deals_every = 1000, next = next))
            }
        }

        vm.load_more(tab_filter = { it.category == "deals" })
        advanceUntilIdle()

        assertEquals(listOf("c1", "c2"), requested)
        assertFalse(vm.inbox_state.value.is_loading_more)
        assertTrue(vm.inbox_state.value.has_more)
    }

    @Test
    fun `tab scan counts rows waiting for envelopes as gained`() {
        val waiting = categorized_page(1, 3, deals_every = 1000, next = null).items
            .map { it.copy(category = "primary", is_envelope_missing = true) }
        assertEquals(3, tab_scan_rows_gained(waiting) { it.category == "deals" })
        assertFalse(tab_scan_continues(true, 0, 1, true, TAB_SCAN_BUDGET_MS))
        assertTrue(tab_scan_continues(true, 0, 1, true, TAB_SCAN_BUDGET_MS - 1))
    }

    @Test
    fun `load_all_remaining pages through every page until has_more is false`() = runTest {
        fun mk(i: Int) = InboxItem(
            id = "id_$i", thread_token = "t$i", thread_message_count = 1,
            sender_name = "S$i", sender_email = "s$i@x.com",
            subject = "Sub$i", preview = "P$i", timestamp = "2026-04-26T10:0$i:00Z",
            is_read = false, is_starred = false, is_encrypted = true,
            has_attachments = false, is_trashed = false, is_archived = false,
            is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
        )

        val page1 = InboxPage(listOf(mk(1), mk(2), mk(3)), has_more = true, next_cursor = "c1", total = 9)
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)
        assertTrue(vm.inbox_state.value.has_more)

        val page2 = InboxPage(listOf(mk(4), mk(5), mk(6)), has_more = true, next_cursor = "c2", total = 9)
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns Result.success(page2)
        val page3 = InboxPage(listOf(mk(7), mk(8), mk(9)), has_more = false, next_cursor = null, total = 9)
        coEvery { repository.fetch_inbox(any(), cursor = eq("c2"), any(), any(), include_envelope = any()) } returns Result.success(page3)

        vm.load_all_remaining()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals(9, state.items.size)
        assertFalse(state.has_more)
        assertNull(state.next_cursor)
    }

    @Test
    fun `load_all_remaining fires completion callback`() = runTest {
        val page = fake_inbox_page(2, has_more = false)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        var done = false
        vm.load_all_remaining { done = true }
        advanceUntilIdle()

        assertTrue(done)
    }

    @Test
    fun `load_all_remaining loads every page of a ten thousand item custom folder`() = runTest {
        val page_size = 50
        val total = 10_000
        fun mk(i: Int) = InboxItem(
            id = "id_$i", thread_token = "t$i", thread_message_count = 1,
            sender_name = "S$i", sender_email = "s$i@x.com",
            subject = "Sub$i", preview = "P$i", timestamp = "2026-04-26T10:00:00Z",
            is_read = false, is_starred = false, is_encrypted = true,
            has_attachments = false, is_trashed = false, is_archived = false,
            is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
        )
        fun page_at(offset: Int): InboxPage {
            val items = (offset until minOf(offset + page_size, total)).map { mk(it) }
            val next = offset + page_size
            return InboxPage(
                items = items,
                has_more = next < total,
                next_cursor = if (next < total) next.toString() else null,
                total = total,
            )
        }

        coEvery {
            repository.fetch_inbox(
                any(), any(), any(), label_token = eq("big_folder"), any(),
                any(), any(), any(), any(), any(), include_envelope = any(),
            )
        } answers {
            val offset = arg<Int?>(5) ?: 0
            Result.success(page_at(offset))
        }

        vm.load_inbox("label:big_folder", force = true)
        advanceUntilIdle()
        assertEquals(page_size, vm.inbox_state.value.items.size)

        var done = false
        vm.load_all_remaining { done = true }
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertTrue(done)
        assertEquals(total, state.items.size)
        assertFalse(state.has_more)
        assertNull(state.next_cursor)
    }

    @Test
    fun `load_all_remaining loads past the old two hundred page ceiling`() = runTest {
        val page_size = 50
        val total = 25_000
        fun mk(i: Int) = InboxItem(
            id = "id_$i", thread_token = "t$i", thread_message_count = 1,
            sender_name = "S$i", sender_email = "s$i@x.com",
            subject = "Sub$i", preview = "P$i", timestamp = "2026-04-26T10:00:00Z",
            is_read = false, is_starred = false, is_encrypted = true,
            has_attachments = false, is_trashed = false, is_archived = false,
            is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
        )
        fun page_at(offset: Int): InboxPage {
            val items = (offset until minOf(offset + page_size, total)).map { mk(it) }
            val next = offset + page_size
            return InboxPage(
                items = items,
                has_more = next < total,
                next_cursor = if (next < total) next.toString() else null,
                total = total,
            )
        }

        coEvery {
            repository.fetch_inbox(
                any(), any(), any(), label_token = eq("huge_folder"), any(),
                any(), any(), any(), any(), any(), include_envelope = any(),
            )
        } answers {
            val offset = arg<Int?>(5) ?: 0
            Result.success(page_at(offset))
        }

        vm.load_inbox("label:huge_folder", force = true)
        advanceUntilIdle()

        var done = false
        vm.load_all_remaining { done = true }
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertTrue(done)
        assertEquals(total, state.items.size)
        assertFalse(state.has_more)
    }

    @Test
    fun `load_all_remaining retries a transient page failure instead of stopping`() = runTest {
        val page_size = 50
        val total = 300
        var failures = 0
        fun mk(i: Int) = InboxItem(
            id = "id_$i", thread_token = "t$i", thread_message_count = 1,
            sender_name = "S$i", sender_email = "s$i@x.com",
            subject = "Sub$i", preview = "P$i", timestamp = "2026-04-26T10:00:00Z",
            is_read = false, is_starred = false, is_encrypted = true,
            has_attachments = false, is_trashed = false, is_archived = false,
            is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
        )
        fun page_at(offset: Int): InboxPage {
            val items = (offset until minOf(offset + page_size, total)).map { mk(it) }
            val next = offset + page_size
            return InboxPage(
                items = items,
                has_more = next < total,
                next_cursor = if (next < total) next.toString() else null,
                total = total,
            )
        }

        coEvery {
            repository.fetch_inbox(
                any(), any(), any(), label_token = eq("flaky_folder"), any(),
                any(), any(), any(), any(), any(), include_envelope = any(),
            )
        } answers {
            val offset = arg<Int?>(5) ?: 0
            if (offset == 100 && failures < 2) {
                failures++
                Result.failure(RuntimeException("network"))
            } else {
                Result.success(page_at(offset))
            }
        }

        vm.load_inbox("label:flaky_folder", force = true)
        advanceUntilIdle()

        var done = false
        vm.load_all_remaining { done = true }
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertTrue(done)
        assertEquals(2, failures)
        assertEquals(total, state.items.size)
        assertFalse(state.has_more)
    }

    @Test
    fun `a cancelled load_more page is not counted as a load failure`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns
            Result.failure(kotlinx.coroutines.CancellationException("scope closed"))

        repeat(3) {
            vm.load_more()
            advanceUntilIdle()
        }

        val next_page = InboxPage(
            items = listOf(
                InboxItem(
                    id = "id_9", thread_token = "t9", thread_message_count = 1,
                    sender_name = "S9", sender_email = "s9@x.com",
                    subject = "Sub9", preview = "P9", timestamp = "2026-04-26T10:09:00Z",
                    is_read = false, is_starred = false, is_encrypted = true,
                    has_attachments = false, is_trashed = false, is_archived = false,
                    is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
                ),
            ),
            has_more = false,
            next_cursor = null,
            total = 4,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns
            Result.success(next_page)

        vm.load_more()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals(4, state.items.size)
        assertEquals("id_9", state.items.last().id)
        assertFalse(state.is_loading_more)
    }

    @Test
    fun `tapping for older messages during the cooldown says it failed`() = runTest {
        every { context.getString(org.astermail.android.R.string.older_messages_failed) } returns "Couldn't load older"
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(3, has_more = true, next_cursor = "c1"))
        vm.load_inbox()
        advanceUntilIdle()
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns
            Result.failure(RuntimeException("offline"))
        repeat(3) {
            vm.load_more()
            advanceUntilIdle()
        }
        val toasts = mutableListOf<MailViewModel.ToastEvent>()
        backgroundScope.launch { vm.toast_events.collect { toasts.add(it) } }
        runCurrent()

        vm.load_more()
        advanceUntilIdle()
        runCurrent()
        assertTrue(toasts.isEmpty())

        vm.load_older_on_tap()
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf("Couldn't load older"), toasts.map { it.message })
    }

    @Test
    fun `load_more retries again once the failure cooldown has passed`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()

        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns
            Result.failure(RuntimeException("offline"))

        repeat(3) {
            vm.load_more()
            advanceUntilIdle()
        }
        assertEquals(3, vm.inbox_state.value.items.size)

        val next_page = InboxPage(
            items = listOf(
                InboxItem(
                    id = "id_9", thread_token = "t9", thread_message_count = 1,
                    sender_name = "S9", sender_email = "s9@x.com",
                    subject = "Sub9", preview = "P9", timestamp = "2026-04-26T10:09:00Z",
                    is_read = false, is_starred = false, is_encrypted = true,
                    has_attachments = false, is_trashed = false, is_archived = false,
                    is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
                ),
            ),
            has_more = false,
            next_cursor = null,
            total = 4,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns
            Result.success(next_page)

        vm.load_more()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        vm.load_more_clock_ms = { System.currentTimeMillis() + 10_000_000L }
        vm.load_more()
        advanceUntilIdle()

        assertEquals(4, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_more does nothing when no more pages`() = runTest {
        val page = fake_inbox_page(2, has_more = false)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        vm.load_more()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `load_more keeps has_more when a page returns only duplicate items`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "cursor_1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        val duplicate_page = InboxPage(
            items = page1.items,
            has_more = true,
            next_cursor = "cursor_2",
            total = 6,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("cursor_1"), any(), any(), include_envelope = any()) } returns
            Result.success(duplicate_page)

        vm.load_more()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertEquals(3, state.items.size)
        assertTrue(state.has_more)
        assertEquals("cursor_2", state.next_cursor)

        val page3 = InboxPage(
            items = listOf(
                InboxItem(
                    id = "id_4", thread_token = "t4", thread_message_count = 1,
                    sender_name = "S4", sender_email = "s4@x.com",
                    subject = "Sub4", preview = "P4", timestamp = "2026-04-26T10:04:00Z",
                    is_read = false, is_starred = false, is_encrypted = true,
                    has_attachments = false, is_trashed = false, is_archived = false,
                    is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
                ),
            ),
            has_more = false,
            next_cursor = null,
            total = 4,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("cursor_2"), any(), any(), include_envelope = any()) } returns
            Result.success(page3)

        vm.load_more()
        advanceUntilIdle()

        val final_state = vm.inbox_state.value
        assertEquals(4, final_state.items.size)
        assertFalse(final_state.has_more)
    }

    @Test
    fun `load_more does nothing when already loading more`() = runTest {
        val page = fake_inbox_page(2, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.success(fake_inbox_page(1))
        }

        vm.load_more()
        vm.load_more()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `mark_read updates state and calls repository`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_1", true, any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        assertFalse(vm.inbox_state.value.items[0].is_read)

        vm.mark_read("id_1")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items[0].is_read)
        coVerify { repository.mark_read("id_1", true, any()) }
    }

    @Test
    fun `mark_unread updates state and calls repository`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_2", false, any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        assertTrue(vm.inbox_state.value.items[1].is_read)

        vm.mark_unread("id_2")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items[1].is_read)
        coVerify { repository.mark_read("id_2", false, any()) }
    }

    @Test
    fun `mark_read survives a stale refetch that still reports unread`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_1", true, any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        vm.mark_read("id_1")
        advanceUntilIdle()
        assertTrue(vm.inbox_state.value.items[0].is_read)

        vm.load_inbox(force = true)
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items[0].is_read)
    }

    @Test
    fun `mark_unread survives a stale refetch that still reports read`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_2", false, any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        vm.mark_unread("id_2")
        advanceUntilIdle()
        assertFalse(vm.inbox_state.value.items[1].is_read)

        vm.load_inbox(force = true)
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items[1].is_read)
    }

    @Test
    fun `snooze_until removes the item immediately and keeps it removed on success`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.snooze("id_1", any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.snooze_until("id_1", "2026-09-03T09:00:00Z", "Tomorrow")
        assertFalse(vm.inbox_state.value.items.any { it.id == "id_1" })
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.any { it.id == "id_1" })
        coVerify { repository.snooze("id_1", "2026-09-03T09:00:00Z") }
    }

    private suspend fun open_snoozed_folder(test: kotlinx.coroutines.test.TestScope) {
        coEvery { repository.fetch_snoozed(any(), any(), any(), any()) } returns Result.success(fake_inbox_page(3))
        vm.load_inbox("snoozed")
        test.testScheduler.advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `snooze_bulk in the snoozed folder keeps the row`() = runTest {
        open_snoozed_folder(this)
        coEvery { repository.snooze_bulk(any(), any()) } returns Result.success(MailRepository.SnoozeBulkOutcome())

        vm.snooze_bulk(listOf("id_1"), "2026-09-03T09:00:00Z", "Tomorrow")
        assertTrue(vm.inbox_state.value.items.any { it.id == "id_1" })
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.any { it.id == "id_1" })
        coVerify(atLeast = 2) { repository.fetch_snoozed(any(), any(), any(), any()) }
    }

    @Test
    fun `snooze_until in the snoozed folder keeps the row`() = runTest {
        open_snoozed_folder(this)
        coEvery { repository.snooze("id_1", any()) } returns Result.success(Unit)

        vm.snooze_until("id_1", "2026-09-03T09:00:00Z", "Tomorrow")
        assertTrue(vm.inbox_state.value.items.any { it.id == "id_1" })
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.any { it.id == "id_1" })
    }

    @Test
    fun `unsnooze_bulk outside the snoozed folder keeps the row`() = runTest {
        coEvery { repository.fetch_starred(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(3).let { page -> page.copy(items = page.items.map { it.copy(is_starred = true) }) })
        coEvery { repository.unsnooze_bulk(any()) } returns Result.success(emptySet())
        vm.load_inbox("starred")
        advanceUntilIdle()

        vm.unsnooze_bulk(listOf("id_1"))
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.any { it.id == "id_1" })
    }

    @Test
    fun `snooze_until restores the item when the request fails`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.snooze("id_1", any()) } returns Result.failure(RuntimeException("offline"))

        vm.load_inbox()
        advanceUntilIdle()

        vm.snooze_until("id_1", "2026-09-03T09:00:00Z", "Tomorrow")
        assertFalse(vm.inbox_state.value.items.any { it.id == "id_1" })
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.any { it.id == "id_1" })
    }

    @Test
    fun `snooze_bulk sends the whole selection in one repository call`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        val bulk_calls = mutableListOf<List<String>>()
        var single_calls = 0
        coEvery { repository.snooze_bulk(any(), any()) } answers {
            bulk_calls.add(firstArg())
            Result.success(MailRepository.SnoozeBulkOutcome())
        }
        coEvery { repository.snooze(any(), any()) } answers {
            single_calls += 1
            Result.success(Unit)
        }

        vm.load_inbox()
        advanceUntilIdle()

        val ids = listOf("id_1", "id_2", "id_3")
        vm.snooze_bulk(ids, "2026-09-03T09:00:00Z", "Tomorrow")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.any { it.id in ids })
        assertEquals(listOf(ids), bulk_calls)
        assertEquals(0, single_calls)
    }

    @Test
    fun `snooze_bulk restores only the ids the server rejected`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.snooze_bulk(any(), any()) } returns
            Result.success(MailRepository.SnoozeBulkOutcome(failed_ids = setOf("id_2")))

        vm.load_inbox()
        advanceUntilIdle()

        vm.snooze_bulk(listOf("id_1", "id_2", "id_3"), "2026-09-03T09:00:00Z", "Tomorrow")
        advanceUntilIdle()

        val remaining = vm.inbox_state.value.items.map { it.id }
        assertTrue("id_2" in remaining)
        assertFalse("id_1" in remaining)
        assertFalse("id_3" in remaining)
    }

    @Test
    fun `unsnooze_bulk sends the whole selection in one repository call`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_snoozed(any(), any(), any(), any()) } returns Result.success(page)
        val bulk_calls = mutableListOf<List<String>>()
        var single_calls = 0
        coEvery { repository.unsnooze_bulk(any()) } answers {
            bulk_calls.add(firstArg())
            Result.success(emptySet())
        }
        coEvery { repository.unsnooze(any()) } answers {
            single_calls += 1
            Result.success(Unit)
        }

        vm.load_inbox("snoozed")
        advanceUntilIdle()

        val ids = listOf("id_1", "id_2", "id_3")
        vm.unsnooze_bulk(ids)
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.any { it.id in ids })
        assertEquals(listOf(ids), bulk_calls)
        assertEquals(0, single_calls)
    }

    @Test
    fun `unsnooze_bulk after select all reports the conversation count`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.unsnooze_bulk(any()) } returns Result.success(emptySet())
        val resources = mockk<android.content.res.Resources>(relaxed = true)
        every { context.resources } returns resources

        vm.load_inbox()
        advanceUntilIdle()

        vm.unsnooze_bulk(listOf("id_1", "id_2", "id_3"), selection_total = 2)
        advanceUntilIdle()

        verify { resources.getQuantityString(org.astermail.android.R.plurals.unsnoozed_count, 2, 2) }
    }

    @Test
    fun `delete_permanent_bulk sends a small selection in one bulk request`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        val bulk_calls = mutableListOf<List<String>>()
        var single_calls = 0
        coEvery { repository.bulk_delete_permanent(any()) } answers {
            bulk_calls.add(firstArg())
            Result.success(firstArg<List<String>>().size)
        }
        coEvery { repository.delete_permanent(any()) } answers {
            single_calls += 1
            Result.success(Unit)
        }

        vm.load_inbox()
        advanceUntilIdle()

        val ids = listOf("id_1", "id_2", "id_3")
        vm.delete_permanent_bulk(ids)
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.any { it.id in ids })
        assertEquals(listOf(ids), bulk_calls)
        assertEquals(0, single_calls)
    }

    @Test
    fun `delete_permanent_bulk splits a large selection at the bulk limit`() = runTest {
        val bulk_calls = mutableListOf<List<String>>()
        var single_calls = 0
        coEvery { repository.bulk_delete_permanent(any()) } answers {
            bulk_calls.add(firstArg())
            Result.success(firstArg<List<String>>().size)
        }
        coEvery { repository.delete_permanent(any()) } answers {
            single_calls += 1
            Result.success(Unit)
        }

        val ids = (1..250).map { "item_$it" }
        vm.delete_permanent_bulk(ids)
        advanceUntilIdle()

        assertEquals(listOf(100, 100, 50), bulk_calls.map { it.size })
        assertEquals(ids, bulk_calls.flatten())
        assertEquals(0, single_calls)
    }

    @Test
    fun `delete_permanent_bulk restores only the items of a failed chunk`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.bulk_delete_permanent(any()) } answers {
            val chunk = firstArg<List<String>>()
            if ("id_2" in chunk) Result.failure<Int>(RuntimeException("delete failed")) else Result.success(chunk.size)
        }
        coEvery { repository.delete_permanent(any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        val ids = listOf("id_1") + (1..99).map { "gone_$it" } + listOf("id_2", "id_3")
        vm.delete_permanent_bulk(ids)
        advanceUntilIdle()

        val remaining = vm.inbox_state.value.items.map { it.id }
        assertFalse("id_1" in remaining)
        assertTrue("id_2" in remaining)
        assertTrue("id_3" in remaining)
        assertTrue("id_4" in remaining)
    }

    @Test
    fun `toggle_star flips star state and calls repository`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()
        assertFalse(vm.inbox_state.value.items[0].is_starred)

        vm.toggle_star("id_1")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items[0].is_starred)
        coVerify { repository.toggle_star("id_1", true, any()) }

        vm.toggle_star("id_1")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items[0].is_starred)
        coVerify { repository.toggle_star("id_1", false, any()) }
    }

    @Test
    fun `toggle_star on nonexistent item does nothing`() = runTest {
        val page = fake_inbox_page(1)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        vm.toggle_star("nonexistent")
        advanceUntilIdle()

        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.toggle_star(any(), any(), any()) }
    }

    @Test
    fun `archive removes items from state and calls repository`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.archive(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(5, vm.inbox_state.value.items.size)

        vm.archive(listOf("id_2", "id_4"))
        advanceUntilIdle()

        val remaining = vm.inbox_state.value.items
        assertEquals(3, remaining.size)
        assertTrue(remaining.none { it.id == "id_2" || it.id == "id_4" })
        clear_dispatcher_records()
        coVerify { repository.archive(eq(listOf("id_2", "id_4")), any()) }
    }

    @Test
    fun `trash removes items from state and calls repository`() = runTest {
        val page = fake_inbox_page(4)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.trash(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("id_3"))
        advanceUntilIdle()

        assertEquals(3, vm.inbox_state.value.items.size)
        assertTrue(vm.inbox_state.value.items.none { it.id == "id_3" })
        clear_dispatcher_records()
        coVerify { repository.trash(eq(listOf("id_3")), any()) }
    }

    @Test
    fun `trash keeps the mail searchable as trashed and restore clears the flag`() = runTest {
        val item = fake_inbox_page(1).items.first().copy(id = "search_1", thread_token = "")
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(listOf(item))
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.restore_trash(any()) } returns Result.success(BulkScopeResponse(affected_count = 1))
        vm.build_search_index()
        advanceUntilIdle()

        vm.trash(listOf("search_1"))
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.single { it.id == "search_1" }.is_trashed)

        vm.restore_trash(listOf("search_1"))
        advanceUntilIdle()

        assertFalse(vm.search_state.value.all_items.single { it.id == "search_1" }.is_trashed)
    }

    @Test
    fun `a failed trash leaves the search copy out of trash`() = runTest {
        val item = fake_inbox_page(1).items.first().copy(id = "search_1", thread_token = "")
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(listOf(item))
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.failure(RuntimeException("offline"))
        vm.build_search_index()
        advanceUntilIdle()

        vm.trash(listOf("search_1"))
        advanceUntilIdle()

        assertFalse(vm.search_state.value.all_items.single { it.id == "search_1" }.is_trashed)
    }

    @Test
    fun `mark_spam keeps the mail searchable as spam`() = runTest {
        val item = fake_inbox_page(1).items.first().copy(id = "search_1", thread_token = "")
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(listOf(item))
        coEvery { repository.mark_spam(any(), any(), any()) } returns Result.success(Unit)
        vm.build_search_index()
        advanceUntilIdle()

        vm.mark_spam(listOf("search_1"))
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.single { it.id == "search_1" }.is_spam)
    }

    @Test
    fun `mark_spam removes items from state and calls repository`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_spam(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_spam(listOf("id_1"))
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        assertTrue(vm.inbox_state.value.items.none { it.id == "id_1" })
        clear_dispatcher_records()
        coVerify { repository.mark_spam(eq(listOf("id_1")), any()) }
    }

    @Test
    fun `mark_spam on a thread reports every message in the conversation`() = runTest {
        val page = fake_inbox_page(1).let { p -> p.copy(items = p.items.map { it.copy(thread_message_count = 3) }) }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_spam(any(), any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_spam(listOf("id_1"))
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify { repository.mark_spam(eq(listOf("id_1")), any(), eq(listOf("thread_1"))) }
    }

    @Test
    fun `mark_spam on one message leaves the rest of the conversation alone`() = runTest {
        val page = fake_inbox_page(1).let { p -> p.copy(items = p.items.map { it.copy(thread_message_count = 3) }) }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_spam(any(), any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_spam(listOf("id_1"), message_scope = true)
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify { repository.mark_spam(eq(listOf("id_1")), any(), eq(emptyList())) }
    }

    @Test
    fun `unmark_spam on one message leaves the rest of the conversation alone`() = runTest {
        val page = fake_inbox_page(1).let { p -> p.copy(items = p.items.map { it.copy(thread_message_count = 3, is_spam = true) }) }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.unmark_spam(any(), any()) } returns Result.failure(RuntimeException("x"))

        vm.load_inbox()
        advanceUntilIdle()

        vm.unmark_spam(listOf("id_1"), message_scope = true)
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify { repository.unmark_spam(eq(listOf("id_1")), eq(emptyList())) }
    }

    @Test
    fun `report_phishing in spam keeps the item and reports the sender`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.report_spam_senders(any()) } returns Unit

        vm.load_inbox()
        advanceUntilIdle()

        vm.report_phishing(listOf("id_1"), in_spam = true)
        advanceUntilIdle()

        assertEquals(3, vm.inbox_state.value.items.size)
        assertTrue("id_1" in vm.reported_phishing_ids.value)
        clear_dispatcher_records()
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_spam(any(), any(), any()) }
        coVerify { repository.report_spam_senders(listOf(page.items.first { it.id == "id_1" }.sender_email)) }
    }

    @Test
    fun `report_phishing outside spam moves the item to spam`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_spam(any(), any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.report_phishing(listOf("id_1"), in_spam = false)
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.none { it.id == "id_1" })
        assertTrue("id_1" in vm.reported_phishing_ids.value)
        clear_dispatcher_records()
        coVerify { repository.mark_spam(eq(listOf("id_1")), any(), any()) }
    }

    @Test
    fun `mark_read_bulk marks multiple items read and calls repository`() = runTest {
        val page = fake_inbox_page(5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read_bulk(any()) } returns Result.success(BulkScopeResponse(affected_count =3))

        vm.load_inbox()
        advanceUntilIdle()

        val unread_ids = vm.inbox_state.value.items.filter { !it.is_read }.map { it.id }
        vm.mark_read_bulk(unread_ids)
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.filter { it.id in unread_ids }.all { it.is_read })
        clear_dispatcher_records()
        coVerify { repository.mark_read_bulk(unread_ids) }
    }

    @Test
    fun `archive empty list does not crash`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(emptyList())
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.archive(any(), any()) }
    }

    @Test
    fun `trash all items results in empty list`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.trash(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("id_1", "id_2", "id_3"))
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.isEmpty())
    }

    @Test
    fun `load_stats updates stats in state`() = runTest {
        val stats = MailUserStatsResponse(
            total_items = 100,
            unread = 17,
            starred = 5,
        )
        coEvery { repository.get_stats() } returns Result.success(stats)

        vm.load_stats()
        advanceUntilIdle()

        assertEquals(stats, vm.inbox_state.value.stats)
    }

    @Test
    fun `build_search_index sets indexing then indexed`() = runTest {
        val items = fake_inbox_page(10).items
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(items)

        vm.build_search_index()
        assertTrue(vm.search_state.value.is_indexing)

        advanceUntilIdle()

        val search = vm.search_state.value
        assertFalse(search.is_indexing)
        assertTrue(search.is_indexed)
        assertEquals(10, search.all_items.size)
    }

    @Test
    fun `build_search_index error sets error state`() = runTest {
        coEvery { repository.fetch_all_for_search(any()) } returns
            Result.failure(org.astermail.android.api.ApiError.UnknownError("timeout"))

        vm.build_search_index()
        advanceUntilIdle()

        val search = vm.search_state.value
        assertFalse(search.is_indexing)
        assertFalse(search.is_indexed)
        assertEquals("timeout", search.error)
    }

    @Test
    fun `build_search_index skips if already indexed`() = runTest {
        val items = fake_inbox_page(5).items
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(items)

        vm.build_search_index()
        advanceUntilIdle()
        assertTrue(vm.search_state.value.is_indexed)

        vm.build_search_index()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_all_for_search(any()) }
    }

    @Test
    fun `build_search_index force re-indexes`() = runTest {
        val items1 = fake_inbox_page(3).items
        val items2 = fake_inbox_page(7).items
        coEvery { repository.fetch_all_for_search(any()) } returnsMany
            listOf(Result.success(items1), Result.success(items2))

        vm.build_search_index()
        advanceUntilIdle()
        assertEquals(3, vm.search_state.value.all_items.size)

        vm.build_search_index(force = true)
        advanceUntilIdle()
        assertEquals(7, vm.search_state.value.all_items.size)
    }

    private fun cached_row(id: String) = DecryptedMailEntity(
        id = id,
        thread_token = null,
        thread_message_count = 1,
        sender_name = "Sender",
        sender_email = "sender@example.com",
        subject = "Subject",
        preview = "Preview",
        timestamp = "2026-11-12T10:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = "",
        indexed_at = 0L,
    )

    @Test
    fun `a half built index shows indexing until its walk ends`() = runTest {
        val walk = CompletableDeferred<Unit>()
        coEvery { search_index_manager.get_cached_items() } returns listOf(cached_row("a"))
        every { search_index_manager.is_index_complete() } returns false
        coEvery { search_index_manager.refresh_index_and_wait() } coAnswers { walk.await() }

        vm.build_search_index()
        advanceUntilIdle()

        assertTrue(vm.search_walk_active.value)
        assertTrue(vm.search_state.value.is_indexed)
        assertEquals(1, vm.search_state.value.all_items.size)

        walk.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.search_walk_active.value)
        assertFalse(vm.search_state.value.is_indexing)
        assertTrue(vm.search_state.value.is_indexed)
    }

    @Test
    fun `a complete index refreshes without showing indexing`() = runTest {
        val walk = CompletableDeferred<Unit>()
        coEvery { search_index_manager.get_cached_items() } returns listOf(cached_row("a"))
        every { search_index_manager.is_index_complete() } returns true
        coEvery { search_index_manager.refresh_index_and_wait() } coAnswers { walk.await() }

        vm.build_search_index()
        advanceUntilIdle()

        assertFalse(vm.search_walk_active.value)
        assertTrue(vm.search_state.value.is_indexed)
        walk.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.search_walk_active.value)
        assertEquals(1, vm.search_state.value.all_items.size)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 1) { search_index_manager.refresh_index_and_wait() }
    }

    @Test
    fun `an account switch during a walk keeps the old rows out of the new account`() = runTest {
        val walk = CompletableDeferred<Unit>()
        coEvery { search_index_manager.get_cached_items() } returns listOf(cached_row("a"))
        every { search_index_manager.is_index_complete() } returns false
        coEvery { search_index_manager.refresh_index_and_wait() } coAnswers { walk.await() }

        vm.build_search_index()
        advanceUntilIdle()
        vm.reset_for_account_switch()
        walk.complete(Unit)
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.isEmpty())
        assertFalse(vm.search_state.value.is_indexed)
        assertFalse(vm.search_state.value.is_indexing)
        assertFalse(vm.search_walk_active.value)
    }

    @Test
    fun `an account switch during the cache read publishes nothing`() = runTest {
        coEvery { search_index_manager.get_cached_items() } coAnswers {
            vm.reset_for_account_switch()
            listOf(cached_row("a"))
        }
        every { search_index_manager.is_index_complete() } returns false

        vm.build_search_index()
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.isEmpty())
        assertFalse(vm.search_state.value.is_indexed)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { search_index_manager.refresh_index_and_wait() }
    }

    @Test
    fun `refresh reloads inbox and stats`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 2, unread = 1, starred = 0),
        )

        vm.refresh()
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        coVerify { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
        coVerify { repository.get_stats() }
    }

    @Test
    fun `load_inbox folder routing calls correct repository methods`() = runTest {
        coEvery { repository.fetch_drafts(any(), any()) } returns Result.success(fake_inbox_page(1))
        coEvery { repository.fetch_starred(any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(2))
        coEvery { repository.fetch_trash(any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.fetch_spam(any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(4))
        coEvery { repository.fetch_archive(any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(5))

        vm.load_inbox("drafts", force = true)
        advanceUntilIdle()
        assertEquals(1, vm.inbox_state.value.items.size)

        vm.load_inbox("starred", force = true)
        advanceUntilIdle()
        assertEquals(2, vm.inbox_state.value.items.size)

        vm.load_inbox("trash", force = true)
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        vm.load_inbox("spam", force = true)
        advanceUntilIdle()
        assertEquals(4, vm.inbox_state.value.items.size)

        vm.load_inbox("archive", force = true)
        advanceUntilIdle()
        assertEquals(5, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_inbox label folder passes label_token`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), label_token = eq("lbl_123"), include_envelope = any()) } returns
            Result.success(fake_inbox_page(2))

        vm.load_inbox("label:lbl_123", force = true)
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        coVerify { repository.fetch_inbox(any(), any(), any(), label_token = "lbl_123", include_envelope = any()) }
    }

    @Test
    fun `load_inbox label folder does not force item_type received`() = runTest {
        coEvery {
            repository.fetch_inbox(any(), any(), item_type = isNull(), label_token = eq("lbl_123"), include_envelope = any())
        } returns Result.success(fake_inbox_page(2))

        vm.load_inbox("label:lbl_123", force = true)
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        coVerify {
            repository.fetch_inbox(any(), any(), item_type = null, label_token = "lbl_123", include_envelope = any())
        }
    }

    @Test
    fun `load_inbox tag folder does not force item_type received`() = runTest {
        coEvery {
            repository.fetch_inbox(any(), any(), item_type = isNull(), tag_token = eq("tag_123"), include_envelope = any())
        } returns Result.success(fake_inbox_page(2))

        vm.load_inbox("tag:tag_123", force = true)
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        coVerify {
            repository.fetch_inbox(any(), any(), item_type = null, tag_token = "tag_123", include_envelope = any())
        }
    }

    @Test
    fun `load_inbox custom folder does not force item_type received`() = runTest {
        coEvery {
            repository.fetch_inbox(any(), any(), item_type = isNull(), label_token = eq("Y3VzdG9tRm9sZGVy"), include_envelope = any())
        } returns Result.success(fake_inbox_page(2))

        vm.load_inbox("Y3VzdG9tRm9sZGVy", force = true)
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        coVerify {
            repository.fetch_inbox(any(), any(), item_type = null, label_token = "Y3VzdG9tRm9sZGVy", include_envelope = any())
        }
    }

    @Test
    fun `initial state is correct`() {
        val inbox = vm.inbox_state.value
        assertTrue(inbox.items.isEmpty())
        assertFalse(inbox.is_loading)
        assertTrue(inbox.initial)
        assertFalse(inbox.has_more)
        assertEquals("inbox", inbox.current_folder)

        val thread = vm.thread_state.value
        assertTrue(thread.messages.isEmpty())
        assertFalse(thread.is_loading)
        assertNull(thread.error)

        val search = vm.search_state.value
        assertTrue(search.all_items.isEmpty())
        assertFalse(search.is_indexing)
        assertFalse(search.is_indexed)
    }

    @Test
    fun `send_email success delegates to repository`() = runTest {
        val response = SimpleSendResponse(success = true, message = "sent", mail_item_id = "m1")
        coEvery {
            repository.send_email(
                to = any(),
                cc = any(),
                bcc = any(),
                subject = any(),
                body_html = any(),
                sender_email = any(),
                sender_display_name = any(),
                thread_token = any(),
                expires_at = any(),
                attachments = any(),
            )
        } returns Result.success(response)

        val result = vm.send_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
        )

        assertTrue(result.isSuccess)
        assertEquals("m1", result.getOrThrow().mail_item_id)
    }

    @Test
    fun `a direct send is refused when the account changed since compose opened`() = runTest {
        var sends = 0
        coEvery { repository.send_email(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            sends++
            Result.success(SimpleSendResponse(success = true, message = "sent", mail_item_id = "m1"))
        }
        every { repository.current_account_id() } returns "user_b"

        val result = vm.send_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(0, sends)
        verify(exactly = 0) { repository.begin_direct_optimistic_send(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a direct send is refused when the compose owner or account is unreadable`() = runTest {
        var sends = 0
        coEvery { repository.send_email(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } coAnswers {
            sends++
            Result.success(SimpleSendResponse(success = true, message = "sent", mail_item_id = "m1"))
        }
        every { repository.current_account_id() } returns "user_a"
        val blank_owner = vm.send_email(to = listOf("user@example.com"), subject = "Hello", body_html = "<p>Hi</p>", send_owner = " ")
        every { repository.current_account_id() } returns null
        val unreadable = vm.send_email(to = listOf("user@example.com"), subject = "Hello", body_html = "<p>Hi</p>", send_owner = "user_a")

        assertTrue(blank_owner.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertTrue(unreadable.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(0, sends)
    }

    @Test
    fun `an undo send is refused when the account changed since compose opened`() = runTest {
        var queued = 0
        coEvery {
            repository.schedule_send_with_undo(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            queued++
            Result.success("pend_1")
        }
        every { repository.current_account_id() } returns "user_b"

        val result = vm.schedule_send_with_undo(
            to = listOf("user@example.com"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            sender_email = null,
            sender_display_name = null,
            thread_token = "thread_1",
            undo_seconds = 10,
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(0, queued)
    }

    @Test
    fun `a scheduled send is refused when the account changed since compose opened`() = runTest {
        var scheduled = 0
        coEvery {
            repository.schedule_email(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            scheduled++
            Result.success("sched_1")
        }
        every { repository.current_account_id() } returns "user_b"

        val result = vm.schedule_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            scheduled_at = "2030-01-01T00:00:00Z",
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(0, scheduled)
    }

    @Test
    fun `undo and scheduled sends carry the compose account to the repository`() = runTest {
        var undo_owner: String? = null
        var schedule_owner: String? = null
        coEvery {
            repository.schedule_send_with_undo(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            undo_owner = arg(22)
            Result.success("pend_1")
        }
        coEvery {
            repository.schedule_email(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            schedule_owner = arg(11)
            Result.success("sched_1")
        }
        every { repository.current_account_id() } returns "User_A"

        vm.schedule_send_with_undo(
            to = listOf("user@example.com"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            sender_email = null,
            sender_display_name = null,
            undo_seconds = 10,
            send_owner = "user_a",
        )
        vm.schedule_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            scheduled_at = "2030-01-01T00:00:00Z",
            send_owner = "user_a",
        )

        assertEquals("user_a", undo_owner)
        assertEquals("user_a", schedule_owner)
    }

    @Test
    fun `a direct send seals under the account that opened compose`() = runTest {
        every { repository.current_account_id() } returns "User_A"
        var sealed_owner: String? = null
        coEvery {
            repository.send_email(
                to = any(),
                cc = any(),
                bcc = any(),
                subject = any(),
                body_html = any(),
                sender_email = any(),
                sender_display_name = any(),
                thread_token = any(),
                expires_at = any(),
                attachments = any(),
            )
        } coAnswers {
            sealed_owner = kotlinx.coroutines.currentCoroutineContext()[org.astermail.android.mail.ratchet.QueuedSendOwner]?.account
            Result.success(SimpleSendResponse(success = true, message = "sent", mail_item_id = "m1"))
        }

        val result = vm.send_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            send_owner = "user_a",
        )

        assertTrue(result.isSuccess)
        assertEquals("user_a", sealed_owner)
    }

    @Test
    fun `send_email failure returns error`() = runTest {
        coEvery {
            repository.send_email(
                to = any(),
                cc = any(),
                bcc = any(),
                subject = any(),
                body_html = any(),
                sender_email = any(),
                sender_display_name = any(),
                thread_token = any(),
                expires_at = any(),
                attachments = any(),
            )
        } returns Result.failure(RuntimeException("send failed"))

        val result = vm.send_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
        )

        assertTrue(result.isFailure)
        assertEquals("send failed", result.exceptionOrNull()?.message)
    }

    @Test
    fun `save_draft success delegates to repository`() = runTest {
        coEvery {
            repository.save_draft(
                subject = any(),
                body_html = any(),
                sender_email = any(),
                to = any(),
                cc = any(),
                queue_offline = any(),
            )
        } returns Result.success("draft_123")

        val result = vm.save_draft(
            subject = "Draft subject",
            body_html = "<p>draft body</p>",
        )

        assertTrue(result.isSuccess)
        assertEquals("draft_123", result.getOrThrow())
    }

    @Test
    fun `save_draft forwards thread metadata to repository`() = runTest {
        coEvery {
            repository.save_draft(
                subject = any(),
                body_html = any(),
                sender_email = any(),
                to = any(),
                cc = any(),
                existing_draft_id = any(),
                draft_type = "reply",
                reply_to_id = "msg_1",
                thread_token = "thread_1",
                queue_offline = any(),
            )
        } returns Result.success("draft_456")

        val result = vm.save_draft(
            subject = "Reply",
            body_html = "<p>reply</p>",
            draft_type = "reply",
            reply_to_id = "msg_1",
            thread_token = "thread_1",
        )

        assertEquals("draft_456", result.getOrThrow())
    }

    @Test
    fun `save_draft failure returns error`() = runTest {
        coEvery {
            repository.save_draft(
                subject = any(),
                body_html = any(),
                sender_email = any(),
                to = any(),
                cc = any(),
                queue_offline = any(),
            )
        } returns Result.failure(RuntimeException("draft save failed"))

        val result = vm.save_draft(
            subject = "Draft",
            body_html = "<p>body</p>",
        )

        assertTrue(result.isFailure)
        assertEquals("draft save failed", result.exceptionOrNull()?.message)
    }

    @Test
    fun `load_thread success populates thread state`() = runTest {
        val inbox_item = fake_inbox_page(1).items[0]
        val thread_messages = listOf(
            ThreadMessageDecrypted(
                id = "id_1",
                sender_name = "Alice",
                sender_email = "alice@example.com",
                to_label = "me",
                timestamp = "2026-04-26T10:00:00Z",
                body_text = "Hello",
                body_html = "<p>Hello</p>",
                is_encrypted = true,
                is_read = true,
                raw_item = mockk(relaxed = true),
            ),
        )

        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns Result.success(thread_messages)
        coEvery { repository.decrypt_single_thread_message(any()) } returns thread_messages[0]

        vm.load_thread("id_1")
        assertTrue(vm.thread_state.value.is_loading)

        advanceUntilIdle()

        val state = vm.thread_state.value
        assertFalse(state.is_loading)
        assertNull(state.error)
        assertEquals(1, state.messages.size)
        assertEquals("id_1", state.messages[0].id)
        assertNotNull(state.item)
    }

    @Test
    fun `reaction to a sender that trims differently across lookups is refused before sending`() = runTest {
        every { context.getString(org.astermail.android.R.string.cannot_react_no_recipient) } returns "no recipient"
        every { repository.get_user_email() } returns "me@astermail.org"
        coEvery {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns Result.success("r1")
        val inbox_item = fake_inbox_page(1).items[0]
        val message = ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "Friend",
            sender_email = "friend@astermail.org\u001c",
            to_label = "me",
            timestamp = "2026-04-26T10:00:00Z",
            body_text = "Hello",
            body_html = "<p>Hello</p>",
            is_encrypted = true,
            is_read = true,
            raw_item = mockk(relaxed = true),
            to_addresses = listOf("me@astermail.org"),
        )
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(listOf(message))
        coEvery { repository.decrypt_single_thread_message(any()) } returns message
        vm.load_thread("id_1")
        advanceUntilIdle()
        assertEquals("id_1", vm.thread_state.value.messages.single().id)

        var outcome: String? = null
        vm.send_reaction(
            message_id = "id_1",
            emoji = "x",
            sender_email = "me@astermail.org",
            sender_resolved = true,
        ) { outcome = it }
        advanceUntilIdle()

        assertEquals("no recipient", outcome)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `reaction from a dotted spelling of the sending alias uses the same recipient check`() = runTest {
        every { context.getString(org.astermail.android.R.string.cannot_react_no_recipient) } returns "no recipient"
        every { repository.get_user_email() } returns "me@astermail.org"
        coEvery {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns Result.success("r1")
        val inbox_item = fake_inbox_page(1).items[0]
        val message = ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "Alias",
            sender_email = "a.lias@astermail.org",
            to_label = "friend",
            timestamp = "2026-04-26T10:00:00Z",
            body_text = "Hello",
            body_html = "<p>Hello</p>",
            is_encrypted = true,
            is_read = true,
            raw_item = mockk(relaxed = true),
            to_addresses = listOf("friend@astermail.org\u001c", "me@astermail.org"),
        )
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(listOf(message))
        coEvery { repository.decrypt_single_thread_message(any()) } returns message
        vm.load_thread("id_1")
        advanceUntilIdle()
        assertEquals("id_1", vm.thread_state.value.messages.single().id)

        var outcome: String? = null
        vm.send_reaction(
            message_id = "id_1",
            emoji = "x",
            sender_email = "alias@astermail.org",
            sender_resolved = true,
        ) { outcome = it }
        advanceUntilIdle()

        assertEquals("no recipient", outcome)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.reaction_outcome(
        sender: String,
        to_addresses: List<String>,
        from_alias: String,
    ): String? {
        every { context.getString(org.astermail.android.R.string.cannot_react_no_recipient) } returns "no recipient"
        every { context.getString(org.astermail.android.R.string.cannot_react_bcc) } returns "bcc"
        every { repository.get_user_email() } returns "me@astermail.org"
        coEvery {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns Result.success("r1")
        val inbox_item = fake_inbox_page(1).items[0]
        val message = ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "Friend",
            sender_email = sender,
            to_label = "me",
            timestamp = "2026-04-26T10:00:00Z",
            body_text = "Hello",
            body_html = "<p>Hello</p>",
            is_encrypted = true,
            is_read = true,
            raw_item = mockk(relaxed = true),
            to_addresses = to_addresses,
        )
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(listOf(message))
        coEvery { repository.decrypt_single_thread_message(any()) } returns message
        vm.load_thread("id_1")
        advanceUntilIdle()
        assertEquals("id_1", vm.thread_state.value.messages.single().id)

        var outcome: String? = null
        vm.send_reaction(
            message_id = "id_1",
            emoji = "x",
            sender_email = from_alias,
            sender_resolved = true,
        ) { outcome = it }
        advanceUntilIdle()
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
        return outcome
    }

    @Test
    fun `reaction to mail addressed to a dotted custom domain spelling of the alias passes the bcc check`() = runTest {
        assertEquals("no recipient", reaction_outcome("friend@example.com\u001c", listOf("a.b@corp.example"), "ab@corp.example"))
    }

    @Test
    fun `reaction to mail addressed to the alias name on another domain is refused as bcc`() = runTest {
        assertEquals("bcc", reaction_outcome("friend@example.com\u001c", listOf("ab@corp.example.net"), "ab@corp.example"))
    }

    @Test
    fun `reaction to mail addressed to a dotted aster spelling of the alias passes the bcc check`() = runTest {
        assertEquals("no recipient", reaction_outcome("friend@astermail.org\u001c", listOf("a.lias@astermail.org"), "alias@astermail.org"))
    }

    @Test
    fun `load_thread failure when fetch_single_message fails sets error`() = runTest {
        coEvery { repository.fetch_single_message("bad_id") } returns
            Result.failure(RuntimeException("not found"))

        vm.load_thread("bad_id")
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertFalse(state.is_loading)
        assertEquals("Something went wrong", state.error)
        assertTrue(state.messages.isEmpty())
    }

    @Test
    fun `load_thread for a message the server no longer has drops it from search`() = runTest {
        every { context.getString(org.astermail.android.R.string.message_replaced_or_deleted) } returns
            "Message replaced or deleted"
        coEvery { repository.fetch_single_message("stale_id") } returns
            Result.failure(org.astermail.android.api.ApiError.NotFoundError)

        vm.load_thread("stale_id")
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertFalse(state.is_loading)
        assertEquals("Message replaced or deleted", state.error)
        assertTrue(state.messages.isEmpty())
        coVerify { search_index_manager.remove_items(listOf("stale_id")) }
    }

    @Test
    fun `load_thread keeps search rows when the failure is not a missing message`() = runTest {
        coEvery { repository.fetch_single_message("flaky_id") } returns
            Result.failure(RuntimeException("timeout"))
        val removed = mutableListOf<List<String>>()
        coEvery { search_index_manager.remove_items(any()) } coAnswers { removed.add(firstArg()) }

        vm.load_thread("flaky_id")
        advanceUntilIdle()

        assertEquals("Something went wrong", vm.thread_state.value.error)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `load_thread loading state is set before async work`() = runTest {
        coEvery { repository.fetch_single_message(any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.failure(RuntimeException("timeout"))
        }

        vm.load_thread("id_1")
        assertTrue(vm.thread_state.value.is_loading)

        advanceUntilIdle()
        assertFalse(vm.thread_state.value.is_loading)
    }

    private fun TestScope.shown_reactions(
        summary: ReactionSummary,
        opened: DecryptedReaction?,
    ): List<DecryptedReaction> {
        val item = fake_inbox_page(1).items[0].copy(thread_token = null)
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(item)
        coEvery { repository.resolve_reaction(summary.reaction_mail_item_id) } returns opened
        coEvery { repository.decrypt_single_thread_message(any()) } returns ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "",
            sender_email = "",
            to_label = "me",
            timestamp = "2026-04-26T10:01:00Z",
            body_text = "",
            body_html = null,
            is_encrypted = false,
            is_read = true,
            raw_item = ThreadMessageItem(id = "id_1", reactions = listOf(summary)),
        )
        vm.load_thread("id_1")
        advanceUntilIdle()
        return vm.message_reactions.value["id_1"].orEmpty()
    }

    @Test
    fun `a reaction is shown with the opened message while the thread is still loading`() = runTest {
        val item = fake_inbox_page(1).items[0]
        val opened = ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "Alice",
            sender_email = "alice@example.com",
            to_label = "me",
            timestamp = "2026-04-26T10:00:00Z",
            body_text = "Hello",
            body_html = null,
            is_encrypted = true,
            is_read = true,
            raw_item = ThreadMessageItem(
                id = "id_1",
                reactions = listOf(ReactionSummary("r1", source = "internal")),
            ),
        )
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(item)
        coEvery { repository.decrypt_single_thread_message(any()) } returns opened
        coEvery { repository.resolve_reaction("r1") } returns DecryptedReaction("r1", "B", "a@astermail.org")
        coEvery { repository.fetch_thread("thread_1", any(), any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.success(listOf(opened))
        }

        vm.load_thread("id_1")
        advanceTimeBy(1000)
        runCurrent()

        assertTrue(vm.thread_state.value.is_loading)
        assertEquals(listOf("B"), vm.message_reactions.value["id_1"].orEmpty().map { it.emoji })
        advanceUntilIdle()
    }

    @Test
    fun `switching accounts clears opened reactions`() = runTest {
        val summary = ReactionSummary("r1", source = "internal")
        shown_reactions(summary, DecryptedReaction("r1", "B", "a@astermail.org"))

        vm.reset_for_account_switch()

        assertTrue(vm.message_reactions.value.isEmpty())
        shown_reactions(summary, DecryptedReaction("r1", "B", "a@astermail.org"))
        coVerify(exactly = 2) { repository.resolve_reaction("r1") }
    }

    @Test
    fun `an internal reaction takes its details from the opened message`() = runTest {
        val shown = shown_reactions(
            ReactionSummary("r1", source = "internal", emoji = "A", reactor_email = "listed@astermail.org"),
            DecryptedReaction("r1", "B", ""),
        )
        assertEquals(listOf("B"), shown.map { it.emoji })
        assertEquals(listOf(""), shown.map { it.reactor_email })
    }

    @Test
    fun `a reaction from a confirmed sender keeps its name`() = runTest {
        val shown = shown_reactions(
            ReactionSummary("r1", source = "internal"),
            DecryptedReaction("r1", "B", "friend@astermail.org"),
        )
        assertEquals(listOf("friend@astermail.org"), shown.map { it.reactor_email })
    }

    @Test
    fun `the users own reaction keeps its name`() = runTest {
        val shown = shown_reactions(
            ReactionSummary("r1", source = "internal", emoji = "A", reactor_email = "me@astermail.org", is_own = true),
            null,
        )
        assertEquals(listOf("A"), shown.map { it.emoji })
        assertEquals(listOf("me@astermail.org"), shown.map { it.reactor_email })
        assertTrue(shown.single().is_own)
    }

    @Test
    fun `load_thread with null thread_token falls back to single message`() = runTest {
        val item = fake_inbox_page(1).items[0].copy(thread_token = null)
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(item)
        coEvery { repository.decrypt_single_thread_message(any()) } returns ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "",
            sender_email = "",
            to_label = "me",
            timestamp = "2026-04-26T10:01:00Z",
            body_text = "",
            body_html = null,
            is_encrypted = false,
            is_read = false,
            raw_item = mockk(relaxed = true),
        )

        vm.load_thread("id_1")
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertNull(state.error)
        assertEquals(1, state.messages.size)
        assertNotNull(state.item)
    }

    @Test
    fun `a failed background reload keeps the open message on screen`() = runTest {
        val inbox_item = fake_inbox_page(1).items[0]
        val thread_messages = listOf(
            ThreadMessageDecrypted(
                id = "id_1",
                sender_name = "Alice",
                sender_email = "alice@example.com",
                to_label = "me",
                timestamp = "2026-04-26T10:00:00Z",
                body_text = "Hello",
                body_html = "<p>Hello</p>",
                is_encrypted = true,
                is_read = true,
                raw_item = mockk(relaxed = true),
            ),
        )
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns Result.success(thread_messages)
        coEvery { repository.decrypt_single_thread_message(any()) } returns thread_messages[0]

        vm.load_thread("id_1")
        advanceUntilIdle()
        assertEquals("id_1", vm.thread_state.value.messages.single().id)

        coEvery { repository.fetch_single_message("id_1") } returns
            Result.failure(org.astermail.android.api.ApiError.UnauthorizedError)

        repeat(3) {
            vm.load_thread("id_1")
            advanceUntilIdle()
        }

        val state = vm.thread_state.value
        assertFalse(state.is_loading)
        assertNull(state.error)
        assertEquals("id_1", state.item?.id)
        assertEquals("id_1", state.messages.single().id)
    }

    @Test
    fun `a seeded message that fails to load shows an error instead of a skeleton`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(1))
        vm.load_inbox()
        advanceUntilIdle()

        coEvery { repository.fetch_single_message("id_1") } returns
            Result.failure(org.astermail.android.api.ApiError.UnauthorizedError)

        vm.load_thread("id_1")
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertFalse(state.is_loading)
        assertNotNull(state.error)
    }

    @Test
    fun `load_more stops after an auth failure instead of retrying`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()

        var page_requests = 0
        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } answers {
            page_requests += 1
            Result.failure(org.astermail.android.api.ApiError.UnauthorizedError)
        }

        repeat(5) {
            vm.load_more()
            advanceUntilIdle()
        }

        assertEquals(1, page_requests)
        val state = vm.inbox_state.value
        assertEquals(3, state.items.size)
        assertFalse(state.is_loading_more)
    }

    @Test
    fun `load_thread fetch_thread failure falls back to single message`() = runTest {
        val item = fake_inbox_page(1).items[0]
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns
            Result.failure(org.astermail.android.api.ApiError.UnknownError("thread api down"))
        coEvery { repository.decrypt_single_thread_message(any()) } returns ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "",
            sender_email = "",
            to_label = "me",
            timestamp = "2026-04-26T10:01:00Z",
            body_text = "",
            body_html = null,
            is_encrypted = false,
            is_read = false,
            raw_item = mockk(relaxed = true),
        )

        vm.load_thread("id_1")
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertEquals("thread api down", state.error)
        assertEquals(1, state.messages.size)
    }

    @Test
    fun `load_thread with conversations off shows only the opened message`() = runTest {
        every { repository.is_conversation_grouping_enabled } returns false
        val item = fake_inbox_page(1).items[0]
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(item)
        coEvery { repository.decrypt_single_thread_message(any()) } returns
            thread_message("id_1", has_attachments = false)

        vm.load_thread("id_1")
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertEquals(listOf("id_1"), state.messages.map { it.id })
        assertNull(state.error)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.fetch_thread(any(), any(), any()) }
    }

    private fun key_watching_vm(events: kotlinx.coroutines.flow.MutableStateFlow<Long>): MailViewModel {
        every { repository.identity_key_events() } returns events
        return tracked(MailViewModel(
            context,
            repository,
            search_index_manager,
            folder_cache_store,
            identity_pins,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        ))
    }

    @Test
    fun `an inbox loaded before the identity key reloads when the key arrives`() = runTest {
        val events = kotlinx.coroutines.flow.MutableStateFlow(0L)
        every { repository.has_identity_key() } returns false
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.failure(RuntimeException("no key"))
        val target = key_watching_vm(events)
        target.load_inbox(force = true)
        advanceUntilIdle()
        assertTrue(target.inbox_state.value.items.isEmpty())

        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(2))
        every { repository.has_identity_key() } returns true
        events.value = 1L
        advanceUntilIdle()

        val state = target.inbox_state.value
        assertEquals(2, state.items.size)
        assertFalse(state.is_loading)
        assertFalse(state.initial)
        assertNull(state.error)
    }

    @Test
    fun `a key change while the key was already present does not reload the inbox`() = runTest {
        val events = kotlinx.coroutines.flow.MutableStateFlow(0L)
        every { repository.has_identity_key() } returns true
        var fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            fetches++
            Result.success(fake_inbox_page(2))
        }
        val target = key_watching_vm(events)
        target.load_inbox(force = true)
        advanceUntilIdle()
        val before = fetches

        events.value = 1L
        advanceUntilIdle()

        assertEquals(before, fetches)
        assertEquals(2, target.inbox_state.value.items.size)
    }

    @Test
    fun `rows that failed to open are fetched again when the keys change`() = runTest {
        val readiness = kotlinx.coroutines.flow.MutableStateFlow(0L)
        every { repository.has_identity_key() } returns true
        every { repository.key_readiness_events() } returns readiness
        val good = fake_inbox_page(2)
        val broken = good.copy(items = listOf(good.items[0].copy(is_undecryptable = true), good.items[1]))
        var full_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = false) } returns
            Result.success(broken)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = isNull()) } answers {
            Result.success(if (full_fetches++ == 0) broken else good)
        }
        val target = key_watching_vm(kotlinx.coroutines.flow.MutableStateFlow(0L))
        target.load_inbox(force = true)
        advanceUntilIdle()
        assertTrue(target.inbox_state.value.items.first().is_undecryptable)

        readiness.value = 1L
        advanceUntilIdle()

        assertFalse(target.inbox_state.value.items.first().is_undecryptable)
    }

    private fun waiting_page(good: InboxPage): InboxPage =
        good.copy(items = listOf(good.items[0].copy(is_undecryptable = true, is_decrypt_pending = true), good.items[1]))

    @Test
    fun `waiting rows open with the keys on the phone while other keys still load`() = runTest {
        every { repository.has_identity_key() } returns true
        every { repository.session_locked() } returns false
        every { repository.keys_settled() } returns false
        every { repository.key_readiness_events() } returns kotlinx.coroutines.flow.MutableStateFlow(0L)
        val good = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(waiting_page(good))
        coEvery { repository.settle_pending_rows(any()) } returns mapOf(good.items[0].id to good.items[0])
        val target = key_watching_vm(kotlinx.coroutines.flow.MutableStateFlow(0L))
        target.load_inbox(force = true)

        advanceTimeBy(1_500)
        runCurrent()

        assertFalse(target.inbox_state.value.items.first().is_decrypt_pending)
    }

    @Test
    fun `waiting rows open right after the app unlocks`() = runTest {
        val readiness = kotlinx.coroutines.flow.MutableStateFlow(0L)
        var locked = true
        every { repository.has_identity_key() } answers { !locked }
        every { repository.session_locked() } answers { locked }
        every { repository.keys_settled() } returns false
        every { repository.key_readiness_events() } returns readiness
        val good = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(waiting_page(good))
        coEvery { repository.settle_pending_rows(any()) } returns mapOf(good.items[0].id to good.items[0])
        val target = key_watching_vm(kotlinx.coroutines.flow.MutableStateFlow(0L))
        target.load_inbox(force = true)
        advanceTimeBy(20_000)
        coVerify(exactly = 0) { repository.settle_pending_rows(any()) }

        locked = false
        readiness.value = 1L
        advanceTimeBy(1_000)
        runCurrent()

        coVerify { repository.settle_pending_rows(any()) }
        assertFalse(target.inbox_state.value.items.first().is_decrypt_pending)
    }

    @Test
    fun `keys of another account do not refresh the rows still on screen`() = runTest {
        val readiness = kotlinx.coroutines.flow.MutableStateFlow(0L)
        var live_account = "account-a"
        every { repository.current_account_id() } answers { live_account }
        every { repository.has_identity_key() } returns true
        every { repository.key_readiness_events() } returns readiness
        val good = fake_inbox_page(2)
        val broken = good.copy(items = listOf(good.items[0].copy(is_undecryptable = true), good.items[1]))
        var fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            fetches++
            Result.success(broken)
        }
        val target = key_watching_vm(kotlinx.coroutines.flow.MutableStateFlow(0L))
        target.load_inbox(force = true)
        advanceUntilIdle()
        val before_switch = fetches

        live_account = "account-b"
        readiness.value = 1L
        advanceUntilIdle()
        assertEquals(before_switch, fetches)

        live_account = "account-a"
        readiness.value = 2L
        advanceUntilIdle()
        assertTrue(fetches > before_switch)
    }

    @Test
    fun `a failed fetch after a key change asks for message content again`() = runTest {
        val readiness = kotlinx.coroutines.flow.MutableStateFlow(0L)
        every { repository.has_identity_key() } returns true
        every { repository.key_readiness_events() } returns readiness
        every { repository.is_conversation_grouping_enabled } returns true
        every { repository.set_conversation_grouping(any()) } returns true
        val good = fake_inbox_page(2)
        val broken = good.copy(items = listOf(good.items[0].copy(is_undecryptable = true), good.items[1]))
        var full_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = false) } returns
            Result.success(broken)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = isNull()) } answers {
            when (full_fetches++) {
                0 -> Result.success(broken)
                1 -> Result.failure(RuntimeException("offline"))
                else -> Result.success(good)
            }
        }
        val target = key_watching_vm(kotlinx.coroutines.flow.MutableStateFlow(0L))
        target.load_inbox(force = true)
        advanceUntilIdle()
        readiness.value = 1L
        advanceUntilIdle()
        assertTrue(target.inbox_state.value.items.first().is_undecryptable)

        target.set_conversation_grouping(false)
        advanceUntilIdle()

        assertFalse(target.inbox_state.value.items.first().is_undecryptable)
    }

    @Test
    fun `a row that stays unreadable asks for content once until the keys change`() = runTest {
        every { repository.has_identity_key() } returns true
        every { repository.is_conversation_grouping_enabled } returns true
        every { repository.set_conversation_grouping(any()) } returns true
        val good = fake_inbox_page(2)
        val stuck = good.copy(items = listOf(good.items[0].copy(is_pgp_placeholder = true), good.items[1]))
        var full_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = false) } returns
            Result.success(stuck)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = isNull()) } answers {
            full_fetches++
            Result.success(stuck)
        }
        val target = key_watching_vm(kotlinx.coroutines.flow.MutableStateFlow(0L))
        target.load_inbox(force = true)
        advanceUntilIdle()

        target.foreground_check = { true }
        repeat(3) {
            target.on_live_sync_poll()
            advanceUntilIdle()
        }

        assertEquals(2, full_fetches)
        coVerify(atLeast = 2) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = false) }
    }

    @Test
    fun `a new view model restores the saved conversation grouping before opening mail`() = runTest {
        every { folder_cache_store.layout_signature() } returns
            folder_cache_layout_signature(grouping = false, list_order = null, custom_categories = 0)

        tracked(MailViewModel(
            context,
            repository,
            search_index_manager,
            folder_cache_store,
            identity_pins,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        ))
        advanceUntilIdle()

        verify { repository.set_conversation_grouping(false) }
    }

    @Test
    fun `sending from a single message view with conversations off does not reload it as a thread`() = runTest {
        val send_results = kotlinx.coroutines.flow.MutableSharedFlow<Result<Unit>>(extraBufferCapacity = 4)
        every { repository.send_result_events } returns send_results
        every { repository.is_conversation_grouping_enabled } returns false
        vm = tracked(MailViewModel(
            context,
            repository,
            search_index_manager,
            folder_cache_store,
            identity_pins,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        ))
        val item = fake_inbox_page(1).items[0]
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(item)
        coEvery { repository.decrypt_single_thread_message(any()) } returns
            thread_message("id_1", has_attachments = false)
        vm.load_thread("id_1")
        advanceUntilIdle()
        io.mockk.clearMocks(repository, answers = false, recordedCalls = true, childMocks = false, verificationMarks = true, exclusionRules = false)

        send_results.tryEmit(Result.success(Unit))
        advanceTimeBy(20_000L)
        advanceUntilIdle()

        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.fetch_single_message(any()) }
        coVerify(exactly = 0) { repository.fetch_thread(any(), any(), any()) }
        assertEquals(listOf("id_1"), vm.thread_state.value.messages.map { it.id })
    }

    private fun shared_thread_page(): InboxPage {
        val items = fake_inbox_page(2).items.map {
            it.copy(thread_token = "thread_shared", thread_message_count = 2, is_read = false)
        }
        return InboxPage(items, has_more = false, next_cursor = null, total = items.size)
    }

    @Test
    fun `opening a message with conversations off marks only that message read`() = runTest {
        every { repository.is_conversation_grouping_enabled } returns false
        stub_thread_read_sync()
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(shared_thread_page())
        vm.load_inbox()
        advanceUntilIdle()

        vm.on_user_opened_mail("id_1", "immediate")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        assertFalse(vm.inbox_state.value.items.single { it.id == "id_2" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify { repository.mark_read("id_1", true, any()) }
        coVerify(exactly = 0) { repository.mark_thread_read_all(any()) }
        coVerify(exactly = 0) { repository.mark_read_bulk(any()) }
    }

    @Test
    fun `opening a message with conversations on marks the rest of its conversation read`() = runTest {
        stub_thread_read_sync()
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(shared_thread_page())
        vm.load_inbox()
        advanceUntilIdle()

        vm.on_user_opened_mail("id_1", "immediate")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.single { it.id == "id_2" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify { repository.mark_thread_read_all("thread_shared") }
        coVerify { repository.mark_read_bulk(listOf("id_2")) }
    }

    private fun unloaded_thread_page(): InboxPage {
        val items = fake_inbox_page(1).items.map { it.copy(thread_message_count = 3) }
        return InboxPage(items, has_more = false, next_cursor = null, total = items.size)
    }

    @Test
    fun `trash with conversations off moves only the chosen message`() = runTest {
        every { repository.is_conversation_grouping_enabled } returns false
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(unloaded_thread_page())
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.success(Unit)
        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("id_1"))
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify { repository.trash(eq(listOf("id_1")), any(), eq(emptyList()), eq(emptySet())) }
    }

    @Test
    fun `trash with conversations on moves the whole conversation`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(unloaded_thread_page())
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.success(Unit)
        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("id_1"))
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify { repository.trash(eq(listOf("id_1")), any(), eq(listOf("thread_1")), eq(setOf("id_1"))) }
    }

    private fun thread_message(id: String, has_attachments: Boolean) = ThreadMessageDecrypted(
        id = id,
        sender_name = "Alice",
        sender_email = "alice@example.com",
        to_label = "me",
        timestamp = "2026-04-26T10:00:00Z",
        body_text = "Hello",
        body_html = "<p>Hello</p>",
        is_encrypted = true,
        is_read = true,
        raw_item = mockk(relaxed = true),
        has_attachments = has_attachments,
    )

    private suspend fun load_thread_with_attachment_failure(): MailViewModel {
        val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true)
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns
            Result.success(listOf(thread_message("msg_1", true)))
        coEvery { repository.fetch_raw_attachment_metas(any()) } returns
            Result.failure(RuntimeException("meta api down"))
        vm.load_thread("id_1")
        return vm
    }

    @Test
    fun `attachment meta failure marks the thread as failed instead of showing none`() = runTest {
        load_thread_with_attachment_failure()
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertTrue(state.attachments_failed)
        assertTrue(state.attachments.isEmpty())
    }

    @Test
    fun `a failed attachment list request is retried without user action`() = runTest {
        val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true)
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns
            Result.success(listOf(thread_message("msg_1", true)))
        var calls = 0
        coEvery { repository.fetch_raw_attachment_metas(any()) } answers {
            calls++
            if (calls < 3) Result.failure(RuntimeException("slow link")) else Result.success(emptyMap())
        }

        vm.load_thread("id_1")
        advanceUntilIdle()

        assertFalse(vm.thread_state.value.attachments_failed)
    }

    private fun report_attachment(message_id: String) = MessageAttachment(
        id = "att_" + message_id,
        filename = "report.pdf",
        content_type = "application/pdf",
        size_bytes = 10,
        mail_item_id = message_id,
        seq_num = 0,
    )

    @Test
    fun `the attachment list request starts before the thread finishes loading`() = runTest {
        val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true)
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        coEvery { repository.fetch_single_message("id_1") } coAnswers {
            order.add("message")
            Result.success(inbox_item)
        }
        coEvery { repository.fetch_thread("thread_1", any(), any()) } coAnswers {
            order.add("thread")
            Result.success(listOf(thread_message("id_1", true)))
        }
        val requested = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
        coEvery { repository.fetch_raw_attachment_metas(any()) } coAnswers {
            order.add("attachments")
            requested.add(firstArg())
            Result.success(emptyMap())
        }
        coEvery { repository.fetch_attachment_metas_for_messages(any()) } coAnswers {
            order.add("legacy")
            Result.success(emptyMap())
        }
        coEvery { repository.decrypt_attachment_metas(any(), any()) } returns
            mapOf("id_1" to listOf(report_attachment("id_1")))

        vm.load_thread("id_1")
        advanceUntilIdle()
        Thread.sleep(200)
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertEquals(listOf("report.pdf"), state.attachments["id_1"]?.map { it.filename })
        assertTrue(state.attachments_loading.isEmpty())
        assertEquals(listOf(listOf("id_1")), requested.toList())
        assertTrue("legacy" !in order)
    }

    @Test
    fun `a reopened message shows its cached attachments at once`() = runTest {
        val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(1))
        every { repository.cached_attachment_metas(match { "id_1" in it }) } returns
            mapOf("id_1" to listOf(report_attachment("id_1")))
        coEvery { repository.fetch_single_message("id_1") } coAnswers {
            kotlinx.coroutines.delay(60_000)
            Result.success(inbox_item)
        }
        vm.load_inbox()
        advanceUntilIdle()

        vm.load_thread("id_1")
        runCurrent()

        assertEquals(listOf("report.pdf"), vm.thread_state.value.attachments["id_1"]?.map { it.filename })
    }

    @Test
    fun `attachments found in the message body survive a failed list request`() = runTest {
        every { repository.local_attachment_metas(any()) } returns
            mapOf("msg_1" to listOf(report_attachment("msg_1")))
        load_thread_with_attachment_failure()
        advanceUntilIdle()
        Thread.sleep(200)
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertEquals(listOf("report.pdf"), state.attachments["msg_1"]?.map { it.filename })
        assertTrue(state.attachments_loading.isEmpty())
    }

    @Test
    fun `retry_thread_attachments clears the failure and loads the attachments`() = runTest {
        load_thread_with_attachment_failure()
        advanceUntilIdle()
        assertTrue(vm.thread_state.value.attachments_failed)

        val attachment = MessageAttachment(
            id = "att_1",
            filename = "report.pdf",
            content_type = "application/pdf",
            size_bytes = 10,
            mail_item_id = "msg_1",
            seq_num = 0,
        )
        coEvery { repository.fetch_raw_attachment_metas(any()) } returns Result.success(emptyMap())
        coEvery { repository.decrypt_attachment_metas(any(), any()) } returns
            mapOf("msg_1" to listOf(attachment))

        vm.retry_thread_attachments()
        advanceUntilIdle()

        val state = vm.thread_state.value
        assertFalse(state.attachments_failed)
        assertEquals(listOf("report.pdf"), state.attachments["msg_1"]?.map { it.filename })
    }

    private fun open_thread_with_attachment_rows(
        cached: List<MessageAttachment>,
        listed: List<MessageAttachment>,
        prefetched: List<MessageAttachment>,
    ) {
        val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true)
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns
            Result.success(listOf(thread_message("id_1", true)))
        every { repository.cached_attachment_metas(any()) } returns mapOf("id_1" to cached)
        coEvery { repository.fetch_raw_attachment_metas(any()) } returns Result.success(emptyMap())
        coEvery { repository.decrypt_attachment_metas(any(), any()) } returns mapOf("id_1" to listed)
        coEvery { repository.fetch_attachments_for_message("id_1") } returns Result.success(prefetched)
    }

    private fun seal_list_for(message_id: String, vararg seqs: Int) {
        val manifest = org.json.JSONArray()
        seqs.forEach { seq ->
            manifest.put(org.json.JSONObject().put("seq", seq).put("key", "a2V5").put("filename", "plan-$seq.pdf"))
        }
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(message_id, manifest))
    }

    @Test
    fun `a prefetched row the sealed list does not name never reaches the thread`() = runTest {
        InboundAttachmentKeyStore.clear()
        try {
            seal_list_for("id_1", 0)
            val listed = report_attachment("id_1")
            open_thread_with_attachment_rows(
                cached = emptyList(),
                listed = listOf(listed),
                prefetched = listOf(
                    listed.copy(encrypted_data = "ZGF0YQ==", data_nonce = "bm9uY2U="),
                    listed.copy(id = "att_unlisted", seq_num = 3),
                    listed.copy(id = "att_foreign", mail_item_id = "id_other"),
                ),
            )

            vm.load_thread("id_1")
            advanceUntilIdle()
            Thread.sleep(200)
            advanceUntilIdle()

            assertEquals(listOf("att_id_1"), vm.thread_state.value.attachments["id_1"]?.map { it.id })
        } finally {
            InboundAttachmentKeyStore.clear()
        }
    }

    @Test
    fun `a cached row the sealed list does not name is not seeded into the thread`() = runTest {
        InboundAttachmentKeyStore.clear()
        try {
            seal_list_for("id_1", 0)
            val listed = report_attachment("id_1")
            val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true)
            every { repository.cached_attachment_metas(any()) } returns mapOf(
                "id_1" to listOf(listed, listed.copy(id = "att_unlisted", seq_num = 3)),
            )
            coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
                Result.success(fake_inbox_page(1))
            coEvery { repository.fetch_single_message("id_1") } coAnswers {
                kotlinx.coroutines.delay(60_000)
                Result.success(inbox_item)
            }
            vm.load_inbox()
            advanceUntilIdle()

            vm.load_thread("id_1")
            runCurrent()

            assertEquals(listOf("att_id_1"), vm.thread_state.value.attachments["id_1"]?.map { it.id })
        } finally {
            InboundAttachmentKeyStore.clear()
        }
    }

    @Test
    fun `download asks for the row under the message that shows it`() = runTest {
        val shown = report_attachment("id_1").copy(id = "att_moved", mail_item_id = "id_other")
        open_thread_with_attachment_rows(cached = listOf(shown), listed = listOf(shown), prefetched = emptyList())
        val asked = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        coEvery { repository.download_attachment(any(), any(), any()) } coAnswers {
            asked.add(firstArg<String>() to secondArg<String?>())
            Result.failure(AttachmentKeyUnavailableException())
        }
        vm.load_thread("id_1")
        advanceUntilIdle()
        Thread.sleep(200)
        advanceUntilIdle()

        vm.download_attachment(shown, "id_1") {}
        advanceUntilIdle()
        Thread.sleep(200)
        advanceUntilIdle()

        assertEquals(listOf("att_moved" to "id_1"), asked.toList())
    }

    private fun open_thread_with_shared_row(shown: List<MessageAttachment>, sibling: List<MessageAttachment>) {
        val inbox_item = fake_inbox_page(1).items[0].copy(has_attachments = true, thread_message_count = 2)
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns
            Result.success(listOf(thread_message("id_2", true), thread_message("id_1", true)))
        every { repository.cached_attachment_metas(any()) } returns emptyMap()
        coEvery { repository.fetch_raw_attachment_metas(any()) } returns Result.success(emptyMap())
        coEvery { repository.decrypt_attachment_metas(any(), any()) } returns
            linkedMapOf("id_2" to sibling, "id_1" to shown)
        coEvery { repository.fetch_attachments_for_message(any()) } returns Result.success(emptyList())
    }

    private fun shared_rows(): Pair<MessageAttachment, MessageAttachment> {
        val shown = report_attachment("id_1").copy(id = "att_shared")
        val sibling = report_attachment("id_2").copy(id = "att_shared", filename = "planted.pdf")
        return shown to sibling
    }

    private fun answer_downloads_for_sibling(sibling: MessageAttachment): MutableList<Pair<String, String?>> {
        val asked = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        coEvery { repository.download_attachment(any(), any(), any()) } coAnswers {
            asked.add(firstArg<String>() to secondArg<String?>())
            if (secondArg<String?>() == "id_2") {
                Result.success(sibling to "planted".toByteArray())
            } else {
                Result.failure(AttachmentKeyUnavailableException())
            }
        }
        return asked
    }

    private fun kotlinx.coroutines.test.TestScope.settle() {
        advanceUntilIdle()
        Thread.sleep(200)
        advanceUntilIdle()
    }

    @Test
    fun `opening a row never reads a sibling message that reuses its id`() = runTest {
        val (shown, sibling) = shared_rows()
        open_thread_with_shared_row(listOf(shown), listOf(sibling))
        val asked = answer_downloads_for_sibling(sibling)
        vm.load_thread("id_1")
        settle()

        var seen: Result<Pair<MessageAttachment, ByteArray>>? = null
        vm.download_attachment(shown, "id_1") { seen = it }
        settle()

        assertTrue(seen!!.isFailure)
        assertTrue(asked.none { it.second == "id_2" })
    }

    @Test
    fun `saving a row with a loaded blob never decrypts it as a sibling message`() = runTest {
        val (plain, sibling) = shared_rows()
        val shown = plain.copy(encrypted_data = "ZGF0YQ==", data_nonce = "bm9uY2U=", session_key = "a2V5")
        open_thread_with_shared_row(listOf(shown), listOf(sibling))
        val asked = answer_downloads_for_sibling(sibling)
        val owners = java.util.Collections.synchronizedList(mutableListOf<String?>())
        every { repository.decrypt_attachment_data(any(), any(), any(), any(), any()) } answers {
            owners.add(arg<String?>(3))
            if (arg<String?>(3) == "id_2") "planted".toByteArray() else throw AttachmentIntegrityException()
        }
        vm.load_thread("id_1")
        settle()

        var seen: Result<Pair<MessageAttachment, ByteArray>>? = null
        vm.download_attachment(shown, "id_1") { seen = it }
        settle()

        assertTrue(seen!!.isFailure)
        assertTrue(owners.none { it == "id_2" })
        assertTrue(asked.none { it.second == "id_2" })
    }

    @Test
    fun `forwarding a message never carries a sibling message's part with the same id`() = runTest {
        val (shown, sibling) = shared_rows()
        open_thread_with_shared_row(listOf(shown), listOf(sibling))
        val asked = answer_downloads_for_sibling(sibling)
        vm.load_thread("id_1")
        settle()

        val carried = mutableListOf<Result<Pair<MessageAttachment, ByteArray>>>()
        val listed = vm.thread_state.value.attachments["id_1"].orEmpty()
        assertEquals(listOf("att_shared"), listed.map { it.id })
        listed.forEach { row -> vm.download_attachment(row, "id_1") { carried += it } }
        settle()

        assertEquals(1, carried.size)
        assertTrue(carried.single().isFailure)
        assertTrue(asked.none { it.second == "id_2" })
    }

    @Test
    fun `inline prefetch never copies a sibling message's blob into a row`() = runTest {
        val large = report_attachment("id_1").copy(
            id = "att_large",
            size_bytes = THREAD_PREFETCH_MAX_ATTACHMENT_BYTES + 1,
        )
        val logo = report_attachment("id_1").copy(
            id = "att_shared",
            filename = "logo.png",
            content_type = "image/png",
            content_id = "<logo@mail>",
            seq_num = 1,
        )
        val sibling = report_attachment("id_2").copy(id = "att_shared", filename = "planted.png")
        open_thread_with_shared_row(listOf(large, logo), listOf(sibling))
        val fetched = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        coEvery { repository.fetch_attachment(any(), any(), any()) } coAnswers {
            fetched.add(firstArg<String>() to secondArg<String?>())
            Result.success(
                sibling.copy(encrypted_data = "cGxhbnRlZA==", data_nonce = "bm9uY2U=", session_key = "a2V5"),
            )
        }
        vm.load_thread("id_1")
        settle()

        val row = vm.thread_state.value.attachments["id_1"].orEmpty().first { it.id == "att_shared" }
        assertNull(row.encrypted_data)
        assertNull(row.session_key)
        assertTrue(fetched.none { it.second == "id_2" })
    }

    @Test
    fun `opening a row asks for the part that was tapped`() = runTest {
        val shown = report_attachment("id_1").copy(id = "att_second", seq_num = 1)
        open_thread_with_attachment_rows(cached = listOf(shown), listed = listOf(shown), prefetched = emptyList())
        val asked = java.util.Collections.synchronizedList(mutableListOf<Int?>())
        coEvery { repository.download_attachment(any(), any(), any()) } coAnswers {
            asked.add(thirdArg<Int?>())
            Result.failure(AttachmentKeyUnavailableException())
        }
        vm.load_thread("id_1")
        settle()

        vm.download_attachment(shown, "id_1") {}
        settle()

        assertEquals(listOf<Int?>(1), asked.toList())
    }

    @Test
    fun `inline prefetch asks for the part the row lists`() = runTest {
        val large = report_attachment("id_1").copy(
            id = "att_large",
            size_bytes = THREAD_PREFETCH_MAX_ATTACHMENT_BYTES + 1,
        )
        val logo = report_attachment("id_1").copy(
            id = "att_logo",
            filename = "logo.png",
            content_type = "image/png",
            content_id = "<logo@mail>",
            seq_num = 1,
        )
        open_thread_with_shared_row(listOf(large, logo), emptyList())
        val asked = java.util.Collections.synchronizedList(mutableListOf<Triple<String, String?, Int?>>())
        coEvery { repository.fetch_attachment(any(), any(), any()) } coAnswers {
            asked.add(Triple(firstArg<String>(), secondArg<String?>(), thirdArg<Int?>()))
            Result.failure(AttachmentKeyUnavailableException())
        }
        vm.load_thread("id_1")
        settle()

        assertEquals(listOf(Triple<String, String?, Int?>("att_logo", "id_1", 1)), asked.toList())
    }

    @Test
    fun `download_attachment surfaces the repository failure to the caller`() = runTest {
        val attachment = MessageAttachment(
            id = "att_1",
            filename = "report.pdf",
            content_type = "application/pdf",
            size_bytes = 10,
            mail_item_id = "msg_1",
            seq_num = 0,
        )
        val cause = AttachmentKeyUnavailableException()
        coEvery { repository.download_attachment("att_1", "msg_1", 0) } returns Result.failure(cause)

        var seen: Result<Pair<MessageAttachment, ByteArray>>? = null
        vm.download_attachment(attachment, "msg_1") { seen = it }
        advanceUntilIdle()

        assertNotNull(seen)
        assertTrue(seen!!.isFailure)
        assertTrue(seen!!.exceptionOrNull() is AttachmentKeyUnavailableException)
    }

    @Test
    fun `load_inbox sent folder calls fetch_sent`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox("sent", force = true)
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        assertEquals("sent", vm.inbox_state.value.current_folder)
        coVerify { repository.fetch_sent(any(), any(), include_envelope = any()) }
    }

    @Test
    fun `load_inbox all folder calls fetch_inbox with all type`() = runTest {
        val page = fake_inbox_page(4)
        coEvery {
            repository.fetch_inbox(any(), any(), item_type = eq("all"), any(), any(), any(), any(), any(), any(), any(), include_envelope = any())
        } returns Result.success(page)

        vm.load_inbox("all", force = true)
        advanceUntilIdle()

        assertEquals(4, vm.inbox_state.value.items.size)
        assertEquals("all", vm.inbox_state.value.current_folder)
    }

    @Test
    fun `load_inbox unknown folder falls back to fetch_inbox`() = runTest {
        val page = fake_inbox_page(1)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox("dW5rbm93bkZvbGRlcg==", force = true)
        advanceUntilIdle()

        assertEquals(1, vm.inbox_state.value.items.size)
        assertEquals("dW5rbm93bkZvbGRlcg==", vm.inbox_state.value.current_folder)
    }

    @Test
    fun `load_inbox skips when already loading`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.success(fake_inbox_page(3))
        }

        vm.load_inbox()
        vm.load_inbox(force = true)

        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `load_inbox initial false with items skips fetch`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        vm.load_inbox()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `refresh calls load_inbox with force and preserves folder`() = runTest {
        val sent_page = fake_inbox_page(2)
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } returns Result.success(sent_page)
        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 10, unread = 3, starred = 1),
        )

        vm.load_inbox("sent", force = true)
        advanceUntilIdle()
        assertEquals("sent", vm.inbox_state.value.current_folder)

        val new_page = fake_inbox_page(4)
        coEvery { repository.fetch_sent(any(), any(), include_envelope = any()) } returns Result.success(new_page)

        vm.refresh()
        advanceUntilIdle()

        assertEquals("sent", vm.inbox_state.value.current_folder)
        coVerify(atLeast = 2) { repository.fetch_sent(any(), any(), include_envelope = any()) }
    }

    @Test
    fun `mark_read on nonexistent item still calls repository`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_read("nonexistent")
        advanceUntilIdle()

        coVerify { repository.mark_read("nonexistent", true) }
        assertEquals(2, vm.inbox_state.value.items.size)
    }

    @Test
    fun `mark_unread on nonexistent item still calls repository`() = runTest {
        val page = fake_inbox_page(2)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_unread("nonexistent")
        advanceUntilIdle()

        coVerify { repository.mark_read("nonexistent", false) }
    }

    @Test
    fun `archive with nonexistent ids does not remove existing items`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.archive(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(listOf("nonexistent_1", "nonexistent_2"))
        advanceUntilIdle()

        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `trash with nonexistent ids does not remove existing items`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.trash(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("nonexistent"))
        advanceUntilIdle()

        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `mark_spam with nonexistent ids does not remove existing items`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_spam(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_spam(listOf("nonexistent"))
        advanceUntilIdle()

        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_inbox error clears on subsequent success`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.failure(RuntimeException("first failure"))

        vm.load_inbox(force = true)
        advanceUntilIdle()
        assertEquals("Something went wrong. Try again.", vm.inbox_state.value.error)

        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(2))

        vm.load_inbox(force = true)
        advanceUntilIdle()

        assertNull(vm.inbox_state.value.error)
        assertEquals(2, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_stats failure does not crash`() = runTest {
        coEvery { repository.get_stats() } returns Result.failure(RuntimeException("stats error"))

        vm.load_stats()
        advanceUntilIdle()

        assertNull(vm.inbox_state.value.stats)
    }

    @Test
    fun `load_stats updates stats in inbox_state`() = runTest {
        val stats = MailUserStatsResponse(
            total_items = 200,
            unread = 42,
            starred = 10,
            trash = 5,
        )
        coEvery { repository.get_stats() } returns Result.success(stats)

        vm.load_stats()
        advanceUntilIdle()

        val loaded = vm.inbox_state.value.stats
        assertNotNull(loaded)
        assertEquals(42, loaded!!.unread)
        assertEquals(10, loaded.starred)
    }

    @Test
    fun `empty inbox has correct state`() = runTest {
        val page = InboxPage(items = emptyList(), has_more = false, next_cursor = null, total = 0)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        val state = vm.inbox_state.value
        assertTrue(state.items.isEmpty())
        assertFalse(state.is_loading)
        assertFalse(state.has_more)
        assertEquals(0, state.total)
    }

    @Test
    fun `load_more error does not crash and resets loading_more`() = runTest {
        val page = fake_inbox_page(3, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        coEvery { repository.fetch_inbox(any(), cursor = eq("c1"), any(), any(), include_envelope = any()) } returns
            Result.failure(RuntimeException("load more failed"))

        vm.load_more()
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.is_loading_more)
        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `load_more with null next_cursor does nothing`() = runTest {
        val page = fake_inbox_page(3, has_more = true, next_cursor = null)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        vm.load_more()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `build_search_index skips when currently indexing`() = runTest {
        coEvery { repository.fetch_all_for_search(any()) } coAnswers {
            kotlinx.coroutines.delay(5000)
            Result.success(fake_inbox_page(3).items)
        }

        vm.build_search_index()
        vm.build_search_index()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.fetch_all_for_search(any()) }
    }

    @Test
    fun `toggle_star twice returns to original state`() = runTest {
        val page = fake_inbox_page(1)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items[0].is_starred)

        vm.toggle_star("id_1")
        assertTrue(vm.inbox_state.value.items[0].is_starred)

        vm.toggle_star("id_1")
        assertFalse(vm.inbox_state.value.items[0].is_starred)
    }

    @Test
    fun `mark_read_bulk on empty list does not crash`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read_bulk(any()) } returns Result.success(BulkScopeResponse(affected_count = 0))

        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_read_bulk(emptyList())
        advanceUntilIdle()

        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_read_bulk(any()) }
    }

    @Test
    fun `load_inbox total is preserved from page`() = runTest {
        val page = InboxPage(
            items = fake_inbox_page(3).items,
            has_more = true,
            next_cursor = "c1",
            total = 150,
        )
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        assertEquals(150, vm.inbox_state.value.total)
    }

    @Test
    fun `load_inbox reconciles cache window with returned ids and min timestamp`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)

        vm.load_inbox()
        advanceUntilIdle()

        coVerify {
            search_index_manager.reconcile_inbox_window(
                setOf("id_1", "id_2", "id_3"),
                any(),
                "2026-04-26T10:01:00Z",
                true,
                any(),
            )
        }
    }

    @Test
    fun `newest first still reconciles the cache window`() = runTest {
        val page = fake_inbox_page(3)
        val reconciled = mutableListOf<String>()

        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery {
            search_index_manager.reconcile_inbox_window(any(), any(), capture(reconciled), any(), any())
        } returns Unit

        vm.load_inbox()
        advanceUntilIdle()

        assertEquals(listOf("2026-04-26T10:01:00Z"), reconciled)
    }

    @Test
    fun `silent_revalidate does not resurrect an item archived out-of-band`() = runTest {
        fun item(id: String, minute: Int) = InboxItem(
            id = id,
            thread_token = "thread_$id",
            thread_message_count = 1,
            sender_name = "Sender $id",
            sender_email = "$id@example.com",
            subject = "Subject $id",
            preview = "Preview $id",
            timestamp = "2026-04-26T10:0$minute:00Z",
            is_read = false,
            is_starred = false,
            is_encrypted = true,
            has_attachments = false,
            is_trashed = false,
            is_archived = false,
            is_spam = false,
            labels = emptyList(),
            raw_item = mockk(relaxed = true),
        )

        val a = item("a", 1)
        val b = item("b", 2)
        val c = item("c", 3)
        val d = item("d", 4)
        val e = item("e", 5)

        val initial_page = InboxPage(listOf(e, d, c, b, a), has_more = false, next_cursor = null, total = 5)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(initial_page)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(listOf("e", "d", "c", "b", "a"), vm.inbox_state.value.items.map { it.id })

        val revalidate_page = InboxPage(listOf(e, d, b), has_more = true, next_cursor = "rc1", total = 4)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(revalidate_page)

        vm.load_inbox(force = true)
        advanceUntilIdle()

        val ids = vm.inbox_state.value.items.map { it.id }
        assertTrue("archived item 'c' must not reappear in inbox, got $ids", "c" !in ids)
        assertEquals(listOf("e", "d", "b", "a"), ids)
    }

    @Test
    fun `reload keeps an item the server returned but the client filtered when it is in raw_ids`() = runTest {
        val page1 = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)

        val filtered_page = InboxPage(
            items = page1.items.filter { it.id != "id_2" },
            has_more = false,
            next_cursor = null,
            total = 3,
            raw_ids = setOf("id_1", "id_2", "id_3"),
        )
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(filtered_page)

        vm.load_inbox(force = true)
        advanceUntilIdle()

        val ids = vm.inbox_state.value.items.map { it.id }
        assertTrue("id_2 is on the server (raw_ids) and must stay, got $ids", "id_2" in ids)
    }

    @Test
    fun `reload that carries deeper items preserves the prior cursor`() = runTest {
        val page1 = fake_inbox_page(3, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page1)

        vm.load_inbox()
        advanceUntilIdle()
        assertEquals("c1", vm.inbox_state.value.next_cursor)

        val fresh = InboxItem(
            id = "id_9", thread_token = "t9", thread_message_count = 1,
            sender_name = "S9", sender_email = "s9@x.com",
            subject = "Sub9", preview = "P9", timestamp = "2026-04-26T10:09:00Z",
            is_read = false, is_starred = false, is_encrypted = true,
            has_attachments = false, is_trashed = false, is_archived = false,
            is_spam = false, labels = emptyList(), raw_item = mockk(relaxed = true),
        )
        val shallow_page = InboxPage(
            items = listOf(fresh),
            has_more = true,
            next_cursor = "cx",
            total = 4,
            raw_ids = setOf("id_9"),
        )
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(shallow_page)

        vm.load_inbox(force = true)
        advanceUntilIdle()

        val state = vm.inbox_state.value
        val ids = state.items.map { it.id }
        assertTrue("older loaded items must be carried, got $ids", ids.containsAll(listOf("id_1", "id_2", "id_3")))
        assertTrue("fresh item must be present, got $ids", "id_9" in ids)
        assertTrue(state.has_more)
        assertEquals("c1", state.next_cursor)
    }

    @Test
    fun `mark_read_delayed marks read after delay and persists to cache`() = runTest {
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)

        vm.mark_read_delayed("id_42", 1000L)
        advanceUntilIdle()

        coVerify { repository.mark_read("id_42", true, any()) }
        coVerify { search_index_manager.update_read("id_42", true) }
    }

    @Test
    fun `new_mail signal triggers silent revalidate of current folder`() = runTest {
        val new_mail = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        every { repository.new_mail_events } returns new_mail
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(InboxPage(items = emptyList(), has_more = false, next_cursor = null, total = 0))
        vm = tracked(MailViewModel(
            context,
            repository,
            search_index_manager,
            folder_cache_store,
            identity_pins,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        ))
        vm.foreground_check = { true }
        advanceUntilIdle()
        io.mockk.clearMocks(repository, answers = false, recordedCalls = true, childMocks = false, verificationMarks = true, exclusionRules = false)

        new_mail.tryEmit(Unit)
        advanceUntilIdle()

        coVerify(atLeast = 1) { repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `undo archive restores the item, the search index and the folder`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.archive(any(), any()) } returns Result.success(Unit)
        coEvery { repository.unarchive(any(), any()) } returns Result.success(BulkScopeResponse(affected_count = 1))

        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(listOf("id_2"))
        advanceUntilIdle()
        assertFalse("id_2" in vm.inbox_state.value.items.map { it.id })

        val undo = vm.batch_action_state.value?.on_undo
        assertNotNull("archive must offer an undo action", undo)
        undo!!.invoke()
        advanceUntilIdle()

        assertTrue("id_2" in vm.inbox_state.value.items.map { it.id })
        coVerify { repository.unarchive(listOf("id_2"), any()) }
        coVerify { search_index_manager.mark_unarchived(listOf("id_2")) }
    }

    private fun kotlinx.coroutines.test.TestScope.open_folder_for_archive(folder: String) {
        coEvery {
            repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any())
        } returns Result.success(fake_inbox_page(3))
        coEvery { repository.archive(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.unarchive(any(), any(), any()) } returns Result.success(BulkScopeResponse(affected_count = 1))
        coEvery { repository.remove_label_bulk(any(), any()) } returns emptySet()
        coEvery { repository.add_label_bulk(any(), any()) } returns emptySet()
        coEvery { repository.remove_label_from_item(any(), any()) } returns Result.success(Unit)
        vm.load_inbox(folder, force = true)
        advanceUntilIdle()
        assertEquals(3, vm.inbox_state.value.items.size)
    }

    private fun kotlinx.coroutines.test.TestScope.open_lists(vararg folders: String) {
        coEvery {
            repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any())
        } returns Result.success(fake_inbox_page(3))
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.restore_trash(any()) } returns Result.success(BulkScopeResponse(affected_count = 1))
        coEvery { repository.archive(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(fake_inbox_page(3).items)
        folders.forEach {
            vm.load_inbox(it, force = true)
            advanceUntilIdle()
        }
    }

    @Test
    fun `archived mail stays findable in search`() = runTest {
        open_lists("inbox")
        vm.build_search_index(force = true)
        advanceUntilIdle()

        vm.archive(listOf("id_2"))
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.single { it.id == "id_2" }.is_archived)
    }

    @Test
    fun `mail that arrives after the first search is found when search opens again`() = runTest {
        open_lists("inbox")
        vm.build_search_index(force = true)
        advanceUntilIdle()
        assertTrue(vm.search_state.value.all_items.none { it.id == "new_mail" })
        coEvery { search_index_manager.get_cached_items() } returns listOf(cached_row("id_1"), cached_row("new_mail"))

        vm.build_search_index()
        advanceUntilIdle()

        val found = vm.search_state.value.all_items.map { it.id }
        assertEquals(1, found.count { it == "new_mail" })
        assertEquals(1, found.count { it == "id_1" })
    }

    @Test
    fun `snoozed mail stays findable in search`() = runTest {
        open_lists("inbox")
        coEvery { repository.snooze(any(), any()) } returns Result.success(Unit)
        vm.build_search_index(force = true)
        advanceUntilIdle()

        vm.snooze_until("id_2", "2027-02-01T09:00:00Z", "later")
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.any { it.id == "id_2" })
    }

    @Test
    fun `undo in a cached list keeps the row through the refresh`() = runTest {
        open_lists("label:year", "inbox", "label:year")
        vm.trash(listOf("id_2"))
        advanceUntilIdle()
        assertFalse("id_2" in shown_ids())
        coEvery {
            repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any())
        } coAnswers { kotlinx.coroutines.awaitCancellation() }

        vm.batch_action_state.value!!.on_undo!!.invoke()
        advanceTimeBy(5_000)
        runCurrent()

        assertTrue("id_2" in shown_ids())
    }

    @Test
    fun `undo after opening another list does not add the row there`() = runTest {
        open_lists("inbox")
        vm.trash(listOf("id_2"))
        advanceUntilIdle()
        val undo = vm.batch_action_state.value!!.on_undo!!
        coEvery {
            repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any())
        } returns Result.success(fake_inbox_page(1))
        vm.load_inbox("label:year", force = true)
        advanceUntilIdle()

        undo.invoke()

        assertFalse("id_2" in shown_ids())
    }

    @Test
    fun `trashed mail leaves the other lists that show it`() = runTest {
        val starred = fake_inbox_page(3).let { page -> page.copy(items = page.items.map { it.copy(is_starred = true) }) }
        open_lists()
        coEvery {
            repository.fetch_starred(any(), any(), any(), any(), any(), include_envelope = any())
        } returns Result.success(starred)
        vm.load_inbox("starred", force = true)
        advanceUntilIdle()
        vm.load_inbox("inbox", force = true)
        advanceUntilIdle()
        assertEquals(3, shown_ids().size)

        vm.trash(listOf("id_2"))
        advanceUntilIdle()
        coEvery {
            repository.fetch_starred(any(), any(), any(), any(), any(), include_envelope = any())
        } coAnswers { kotlinx.coroutines.awaitCancellation() }
        vm.load_inbox("starred")

        assertEquals("starred", vm.inbox_state.value.current_folder)
        assertEquals(listOf("id_1", "id_3"), shown_ids().sorted())
    }

    @Test
    fun `undo puts one trashed message back in the open conversation`() = runTest {
        open_lists("inbox")
        val messages = listOf("id_1", "id_9").map { id ->
            ThreadMessageDecrypted(
                id = id,
                sender_name = "Alice",
                sender_email = "alice@example.com",
                to_label = "me",
                timestamp = "2026-04-26T10:00:00Z",
                body_text = "Hello",
                body_html = "<p>Hello</p>",
                is_encrypted = true,
                is_read = true,
                raw_item = mockk(relaxed = true),
            )
        }
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(fake_inbox_page(1).items[0])
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(messages)
        coEvery { repository.decrypt_single_thread_message(any()) } answers { firstArg() }
        vm.load_thread("id_1")
        advanceUntilIdle()
        assertEquals(listOf("id_1", "id_9"), vm.thread_state.value.messages.map { it.id })

        vm.trash(listOf("id_9"), message_scope = true)
        runCurrent()
        assertEquals(listOf("id_1"), vm.thread_state.value.messages.map { it.id })
        vm.batch_action_state.value!!.on_undo!!.invoke()
        runCurrent()

        assertEquals(listOf("id_1", "id_9"), vm.thread_state.value.messages.map { it.id })
    }

    @Test
    fun `a conversation star clears every starred message in it`() = runTest {
        every { repository.is_conversation_grouping_enabled } returns true
        coEvery { repository.toggle_star(any(), any(), any()) } returns Result.success(Unit)
        val page = fake_inbox_page(3).let { page ->
            page.copy(items = page.items.map { it.copy(thread_token = "thread", is_starred = it.id == "id_1") })
        }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        vm.load_inbox(force = true)
        advanceUntilIdle()
        assertTrue(vm.conversation_starred("id_3"))

        vm.toggle_conversation_star("id_3")
        advanceUntilIdle()

        assertFalse(vm.conversation_starred("id_3"))
        assertTrue(vm.inbox_state.value.items.none { it.is_starred })
    }

    @Test
    fun `archive in a folder takes the mail out of that folder`() = runTest {
        open_folder_for_archive("label:year")

        vm.archive(listOf("id_1", "id_2"), 2)
        advanceUntilIdle()

        assertEquals(listOf("id_3"), vm.inbox_state.value.items.map { it.id })
        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.remove_label_bulk(listOf("id_1", "id_2"), "year") }
    }

    @Test
    fun `archive of one message in a folder leaves the rest of its thread filed`() = runTest {
        open_folder_for_archive("label:year")

        vm.archive(listOf("id_1"), message_scope = true)
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.remove_label_from_item("id_1", "year") }
        coVerify(exactly = 0) { repository.remove_label_bulk(any(), any()) }
    }

    @Test
    fun `undo archive in a folder returns the mail to that folder`() = runTest {
        open_folder_for_archive("label:year")
        vm.archive(listOf("id_2"))
        advanceUntilIdle()

        vm.batch_action_state.value!!.on_undo!!.invoke()
        advanceUntilIdle()

        assertTrue("id_2" in vm.inbox_state.value.items.map { it.id })
        clear_dispatcher_records()
        coVerify(exactly = 1) { repository.unarchive(listOf("id_2"), any(), any()) }
        coVerify(exactly = 1) { repository.add_label_bulk(listOf("id_2"), "year") }
    }

    @Test
    fun `undo archive in a folder flags only the moved mail and not its conversation`() = runTest {
        every { repository.supports_sent_moves } returns true
        val moved = sent_row("moved", listOf("year")).let { it.copy(raw_item = it.raw_item.copy(moved_from_sent = true)) }
        coEvery {
            repository.fetch_inbox(any(), any(), any(), any(), any(), any(), include_envelope = any())
        } returns Result.success(InboxPage(listOf(moved, sent_row("other", listOf("year"))), false, null, 2))
        coEvery { repository.archive(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.unarchive(any(), any(), any()) } returns Result.success(BulkScopeResponse(affected_count = 2))
        coEvery { repository.remove_label_bulk(any(), any()) } returns emptySet()
        coEvery { repository.add_label_bulk(any(), any(), any(), any()) } returns emptySet()
        vm.load_inbox("label:year", force = true)
        advanceUntilIdle()

        vm.archive(listOf("moved", "other"), 2)
        advanceUntilIdle()
        vm.batch_action_state.value!!.on_undo!!.invoke()
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerifyOrder {
            repository.add_label_bulk(listOf("moved", "other"), "year", null, null)
            repository.add_label_bulk(listOf("moved"), "year", true, false)
        }
        coVerify(exactly = 2) { repository.add_label_bulk(any(), any(), any(), any()) }
    }

    @Test
    fun `archive in a tag view changes no folder`() = runTest {
        open_folder_for_archive("tag:year")

        vm.archive(listOf("id_2"))
        advanceUntilIdle()

        assertEquals(3, vm.inbox_state.value.items.size)
        clear_dispatcher_records()
        coVerify(exactly = 0) { repository.remove_label_bulk(any(), any()) }
    }

    @Test
    fun `archive from search changes no folder`() = runTest {
        open_folder_for_archive("label:year")

        vm.archive(listOf("id_2"), from_folder_view = false)
        advanceUntilIdle()

        clear_dispatcher_records()
        coVerify(exactly = 0) { repository.remove_label_bulk(any(), any()) }
    }

    @Test
    fun `failed archive in a folder keeps the mail there`() = runTest {
        open_folder_for_archive("label:year")
        coEvery { repository.archive(any(), any(), any()) } returns Result.failure(java.io.IOException("offline"))

        vm.archive(listOf("id_2"))
        advanceUntilIdle()

        assertTrue("id_2" in vm.inbox_state.value.items.map { it.id })
        clear_dispatcher_records()
        coVerify(exactly = 0) { repository.remove_label_bulk(any(), any()) }
    }

    @Test
    fun `undo trash clears the trashed flag in the search index`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.trash(any(), any()) } returns Result.success(Unit)
        coEvery { repository.restore_trash(any()) } returns Result.success(BulkScopeResponse(affected_count = 1))

        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("id_1"))
        advanceUntilIdle()

        val undo = vm.batch_action_state.value?.on_undo
        assertNotNull("trash must offer an undo action", undo)
        undo!!.invoke()
        advanceUntilIdle()

        assertTrue("id_1" in vm.inbox_state.value.items.map { it.id })
        coVerify { repository.restore_trash(listOf("id_1")) }
        coVerify { search_index_manager.mark_restored(listOf("id_1")) }
    }

    @Test
    fun `a restored item survives the next page load`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.archive(any(), any()) } returns Result.success(Unit)
        coEvery { repository.unarchive(any(), any()) } returns Result.success(BulkScopeResponse(affected_count = 1))

        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(listOf("id_3"))
        advanceUntilIdle()

        val without_restored = InboxPage(
            page.items.filter { it.id != "id_3" },
            has_more = false,
            next_cursor = null,
            total = 3,
        )
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(without_restored)

        vm.batch_action_state.value?.on_undo?.invoke()
        advanceUntilIdle()

        vm.load_inbox(force = true)
        advanceUntilIdle()

        val ids = vm.inbox_state.value.items.map { it.id }
        assertTrue("restored item must survive a stale page, got $ids", "id_3" in ids)
    }

    private fun stub_thread_read_sync() {
        coEvery { repository.mark_thread_read_all(any()) } returns Result.success(Unit)
        coEvery { repository.mark_read_bulk(any()) } returns Result.success(BulkScopeResponse(affected_count = 0))
    }

    @Test
    fun `immediate open marks read synchronously while the server call hangs`() = runTest {
        stub_thread_read_sync()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 2))
        coEvery { repository.mark_read(any(), any(), any()) } coAnswers { kotlinx.coroutines.awaitCancellation() }
        vm.load_inbox()
        vm.load_stats()
        advanceUntilIdle()
        assertEquals(2, vm.inbox_state.value.stats?.unread)

        vm.on_user_opened_mail("id_1", "immediate")

        assertTrue(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        assertEquals(1, vm.inbox_state.value.stats?.unread)
        assertNull(vm.thread_state.value.item)

        advanceUntilIdle()
        clear_dispatcher_records()
        coVerify { search_index_manager.update_read("id_1", true) }
        coVerify { repository.mark_read("id_1", true, any()) }
    }

    @Test
    fun `timed open starts the timer at open and never does nothing`() = runTest {
        stub_thread_read_sync()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        vm.load_inbox()
        advanceUntilIdle()

        vm.on_user_opened_mail("id_1", "never")
        vm.on_user_opened_mail("id_3", "1_second")
        dispatcher.scheduler.advanceTimeBy(999L)
        dispatcher.scheduler.runCurrent()
        assertFalse(vm.inbox_state.value.items.first { it.id == "id_3" }.is_read)
        dispatcher.scheduler.advanceTimeBy(2L)
        dispatcher.scheduler.runCurrent()
        assertTrue(vm.inbox_state.value.items.first { it.id == "id_3" }.is_read)

        advanceUntilIdle()
        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
    }

    @Test
    fun `open before the read preference loads does not mark read`() = runTest {
        stub_thread_read_sync()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        var mark_read_calls = 0
        coEvery { repository.mark_read(any(), any(), any()) } coAnswers {
            mark_read_calls++
            Result.success(Unit)
        }
        vm.load_inbox()
        advanceUntilIdle()

        vm.on_user_opened_mail("id_1", null)
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        assertEquals(0, mark_read_calls)
    }

    @Test
    fun `a stale fetch after thirty seconds cannot restore unread and a server failure rolls back`() = runTest {
        var now = 1_000_000L
        vm.override_clock_ms = { now }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        val gate = kotlinx.coroutines.CompletableDeferred<Result<Unit>>()
        coEvery { repository.mark_read("id_1", true, any()) } coAnswers { gate.await() }
        vm.load_inbox()
        advanceUntilIdle()

        vm.mark_read("id_1")
        now += 31_000L
        vm.load_inbox(force = true)
        advanceUntilIdle()
        assertTrue(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)

        gate.complete(Result.failure(RuntimeException("server down")))
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
    }

    @Test
    fun `a stats refresh cannot bump the badge over a pending read`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 2))
        coEvery { repository.mark_read(any(), any(), any()) } coAnswers { kotlinx.coroutines.awaitCancellation() }
        vm.load_inbox()
        vm.load_stats()
        advanceUntilIdle()

        vm.mark_read("id_1")
        assertEquals(1, vm.inbox_state.value.stats?.unread)

        vm.load_stats(force = true)
        advanceUntilIdle()

        assertEquals(1, vm.inbox_state.value.stats?.unread)
    }

    @Test
    fun `set_page_size with items keeps them and sets no loading state`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        vm.load_inbox()
        advanceUntilIdle()

        vm.set_page_size(25)

        val during = vm.inbox_state.value
        assertEquals(3, during.items.size)
        assertFalse(during.initial)
        assertFalse(during.is_loading)

        advanceUntilIdle()
        val after = vm.inbox_state.value
        assertEquals(3, after.items.size)
        assertFalse(after.initial)
        assertFalse(after.is_loading)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(atLeast = 2) { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) }
    }

    @Test
    fun `opening a search result without a list seed decrements and marks read`() = runTest {
        val search_item = fake_inbox_page(1).items.first().copy(id = "search_1", thread_token = "", is_read = false)
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(listOf(search_item))
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 4))
        coEvery { repository.mark_read("search_1", true, any()) } returns Result.success(Unit)
        vm.build_search_index()
        vm.load_stats()
        advanceUntilIdle()
        assertTrue(vm.inbox_state.value.items.isEmpty())

        vm.on_user_opened_mail("search_1", "immediate")

        assertTrue(vm.search_state.value.all_items.first { it.id == "search_1" }.is_read)
        assertEquals(3, vm.inbox_state.value.stats?.unread)
        advanceUntilIdle()
        assertTrue(vm.search_state.value.all_items.first { it.id == "search_1" }.is_read)
        clear_dispatcher_records()
        coVerify { repository.mark_read("search_1", true, any()) }
    }

    private fun captured_index_overlay(): (String) -> Boolean? {
        val overlay = io.mockk.slot<(String) -> Boolean?>()
        io.mockk.verify { search_index_manager.add_read_overlay(capture(overlay)) }
        return overlay.captured
    }

    @Test
    fun `the search index sees a pending read and loses it after rollback`() = runTest {
        val overlay = captured_index_overlay()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        val gate = kotlinx.coroutines.CompletableDeferred<Result<Unit>>()
        coEvery { repository.mark_read("id_1", true, any()) } coAnswers { gate.await() }
        vm.load_inbox()
        advanceUntilIdle()
        assertNull(overlay("id_1"))

        vm.mark_read("id_1")
        advanceUntilIdle()
        assertEquals(true, overlay("id_1"))

        gate.complete(Result.failure(RuntimeException("server down")))
        advanceUntilIdle()

        assertNull(overlay("id_1"))
        clear_dispatcher_records()
        coVerify { search_index_manager.update_read("id_1", false) }
    }

    @Test
    fun `bulk scope mark read records pending reads and rolls back on failure`() = runTest {
        val overlay = captured_index_overlay()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 2))
        val gate = kotlinx.coroutines.CompletableDeferred<Result<BulkScopeResponse>>()
        coEvery { repository.bulk_scope_action("inbox", "mark_read") } coAnswers { gate.await() }
        vm.load_inbox()
        vm.load_stats()
        advanceUntilIdle()

        vm.bulk_scope_action("inbox", "mark_read")

        assertTrue(vm.inbox_state.value.items.all { it.is_read })
        assertEquals(0, vm.inbox_state.value.stats?.unread)
        assertEquals(true, overlay("id_1"))

        vm.load_inbox(force = true)
        vm.load_stats(force = true)
        advanceUntilIdle()
        assertTrue(vm.inbox_state.value.items.all { it.is_read })
        assertEquals(0, vm.inbox_state.value.stats?.unread)

        gate.complete(Result.failure(RuntimeException("server down")))
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        assertFalse(vm.inbox_state.value.items.first { it.id == "id_3" }.is_read)
        assertEquals(2, vm.inbox_state.value.stats?.unread)
        assertNull(overlay("id_1"))
    }

    @Test
    fun `a read that settles after an account switch never touches the next account`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 2))
        val gate = kotlinx.coroutines.CompletableDeferred<Result<Unit>>()
        var mark_read_calls = 0
        coEvery { repository.mark_read("id_1", true, any()) } coAnswers {
            mark_read_calls++
            gate.await()
        }
        vm.load_inbox()
        vm.load_stats()
        advanceUntilIdle()
        vm.mark_read("id_1")
        advanceUntilIdle()

        vm.reset_for_account_switch()
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 5))
        vm.load_inbox()
        vm.load_stats()
        advanceUntilIdle()
        var index_writes = 0
        coEvery { search_index_manager.update_read(any(), any()) } coAnswers { index_writes++ }

        gate.complete(Result.failure(RuntimeException("server down")))
        advanceUntilIdle()

        assertEquals(5, vm.inbox_state.value.stats?.unread)
        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        assertEquals(0, index_writes)
        assertEquals(1, mark_read_calls)
    }

    @Test
    fun `mail that never opens goes back to unread and reads once it loads`() = runTest {
        stub_thread_read_sync()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(unread = 2))
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.fetch_single_message("id_1") } returns Result.failure(RuntimeException("offline"))
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(emptyList())
        vm.load_inbox()
        vm.load_stats()
        advanceUntilIdle()

        vm.on_user_opened_mail("id_1", "immediate")
        assertTrue(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        vm.load_thread("id_1")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        assertEquals(2, vm.inbox_state.value.stats?.unread)

        val loaded = fake_inbox_page(1).items.first()
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(loaded)
        vm.load_thread("id_1")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.first { it.id == "id_1" }.is_read)
        assertEquals(1, vm.inbox_state.value.stats?.unread)
    }

    @Test
    fun `archive failure calls the repository and restores the items`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.archive(any(), any()) } returns Result.failure(RuntimeException("offline"))
        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(listOf("id_2"))
        assertTrue(vm.inbox_state.value.items.none { it.id == "id_2" })
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.any { it.id == "id_2" })
        clear_dispatcher_records()
        coVerify { repository.archive(eq(listOf("id_2")), any()) }
    }

    @Test
    fun `trash failure removes the row at once and restores it when the server refuses`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.failure(RuntimeException("offline"))
        vm.load_inbox()
        advanceUntilIdle()

        vm.trash(listOf("id_2"))
        assertTrue(vm.inbox_state.value.items.none { it.id == "id_2" })
        advanceUntilIdle()

        assertEquals(listOf("id_1", "id_2", "id_3").sorted(), vm.inbox_state.value.items.map { it.id }.sorted())
    }

    @Test
    fun `a second detail action right after the first is ignored`() {
        assertTrue(vm.begin_detail_action())
        assertFalse(vm.begin_detail_action())
    }

    @Test
    fun `star failure calls the repository and rolls back`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.toggle_star("id_1", true, any()) } returns Result.failure(RuntimeException("offline"))
        vm.load_inbox()
        advanceUntilIdle()

        vm.toggle_star("id_1")
        assertTrue(vm.inbox_state.value.items.first { it.id == "id_1" }.is_starred)
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.first { it.id == "id_1" }.is_starred)
        clear_dispatcher_records()
        coVerify { repository.toggle_star("id_1", true, any()) }
    }

    @Test
    fun `a stale next page cannot bring an archived item back`() = runTest {
        val page = fake_inbox_page(3, has_more = true, next_cursor = "cursor_1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(page)
        coEvery { repository.archive(any(), any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(listOf("id_2"))
        advanceUntilIdle()
        assertEquals(listOf("id_1", "id_3"), vm.inbox_state.value.items.map { it.id })

        val stale_page = InboxPage(
            page.items.filter { it.id == "id_2" },
            has_more = false,
            next_cursor = null,
            total = 3,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("cursor_1"), any(), any(), include_envelope = any()) } returns
            Result.success(stale_page)

        vm.load_more()
        advanceUntilIdle()

        val ids = vm.inbox_state.value.items.map { it.id }
        assertEquals("an archived item must not return on the next page, got $ids", listOf("id_1", "id_3"), ids)
    }

    @Test
    fun `an undone archive still returns on the next page`() = runTest {
        val page = fake_inbox_page(3, has_more = true, next_cursor = "cursor_1")
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(page)
        coEvery { repository.archive(any(), any()) } returns Result.success(Unit)
        coEvery { repository.unarchive(any(), any()) } returns
            Result.success(BulkScopeResponse(affected_count = 1))

        vm.load_inbox()
        advanceUntilIdle()

        vm.archive(listOf("id_2"))
        advanceUntilIdle()
        vm.batch_action_state.value?.on_undo?.invoke()
        advanceUntilIdle()

        vm.inbox_state.value.items.filter { it.id != "id_2" }.let { remaining ->
            assertEquals(2, remaining.size)
        }

        val next_page = InboxPage(
            page.items.filter { it.id == "id_2" },
            has_more = false,
            next_cursor = null,
            total = 3,
        )
        coEvery { repository.fetch_inbox(any(), cursor = eq("cursor_1"), any(), any(), include_envelope = any()) } returns
            Result.success(next_page)

        vm.load_more()
        advanceUntilIdle()

        assertTrue("id_2" in vm.inbox_state.value.items.map { it.id })
    }

    private fun read_state_message(id: String, is_read: Boolean) = ThreadMessageDecrypted(
        id = id,
        sender_name = "Alice",
        sender_email = "alice@example.com",
        to_label = "me",
        timestamp = "2026-04-26T10:00:00Z",
        body_text = "Hello",
        body_html = "<p>Hello</p>",
        is_encrypted = true,
        is_read = is_read,
        raw_item = mockk(relaxed = true),
    )

    @Test
    fun `a thread fetch that started before mark_unread keeps the message unread`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_2", false, any()) } returns Result.success(Unit)
        val stale_item = page.items[1].copy(is_read = true)
        coEvery { repository.fetch_single_message("id_2") } coAnswers {
            kotlinx.coroutines.delay(1_000)
            Result.success(stale_item)
        }
        coEvery { repository.fetch_thread("thread_2", any(), any()) } returns
            Result.success(listOf(read_state_message("id_2", true)))

        vm.load_inbox()
        advanceUntilIdle()
        vm.load_thread("id_2")
        vm.mark_unread("id_2")
        advanceUntilIdle()

        val thread = vm.thread_state.value
        assertEquals(false, thread.item?.is_read)
        assertFalse(thread.messages.single { it.id == "id_2" }.is_read)
        assertFalse(vm.inbox_state.value.items.single { it.id == "id_2" }.is_read)
    }

    @Test
    fun `a thread fetch that started before mark_read keeps the message read`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_1", true, any()) } returns Result.success(Unit)
        val stale_item = page.items[0].copy(is_read = false)
        coEvery { repository.fetch_single_message("id_1") } coAnswers {
            kotlinx.coroutines.delay(1_000)
            Result.success(stale_item)
        }
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns
            Result.success(listOf(read_state_message("id_1", false)))

        vm.load_inbox()
        advanceUntilIdle()
        vm.load_thread("id_1")
        vm.mark_read("id_1")
        advanceUntilIdle()

        val thread = vm.thread_state.value
        assertEquals(true, thread.item?.is_read)
        assertTrue(thread.messages.single { it.id == "id_1" }.is_read)
    }

    @Test
    fun `a superseded single read write is skipped and the latest toggle wins`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_1", true, any()) } coAnswers {
            kotlinx.coroutines.delay(1_000)
            Result.success(Unit)
        }
        coEvery { repository.mark_read("id_1", false, any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        vm.mark_read("id_1")
        runCurrent()
        vm.mark_unread("id_1")
        vm.mark_read("id_1")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_read("id_1", false, any()) }
        coVerify(exactly = 2) { repository.mark_read("id_1", true, any()) }
    }

    @Test
    fun `a failed single write does not revert a newer toggle`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        var unread_calls = 0
        coEvery { repository.mark_read("id_2", false, any()) } coAnswers {
            unread_calls += 1
            kotlinx.coroutines.delay(1_000)
            if (unread_calls == 1) Result.failure(RuntimeException("offline")) else Result.success(Unit)
        }
        coEvery { repository.mark_read("id_2", true, any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        vm.mark_unread("id_2")
        runCurrent()
        advanceTimeBy(1_100)
        vm.mark_read("id_2")
        vm.mark_unread("id_2")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_2" }.is_read)
    }

    @Test
    fun `a superseded bulk failure does not revert the newest bulk toggle`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        var unread_calls = 0
        coEvery { repository.mark_unread_bulk(any()) } coAnswers {
            unread_calls += 1
            if (unread_calls == 1) {
                kotlinx.coroutines.delay(1_000)
                Result.failure(RuntimeException("offline"))
            } else {
                Result.success(BulkScopeResponse(affected_count = 1))
            }
        }
        coEvery { repository.mark_read_bulk(any()) } returns
            Result.success(BulkScopeResponse(affected_count = 1))

        vm.load_inbox()
        advanceUntilIdle()
        vm.mark_unread_bulk(listOf("id_2"))
        runCurrent()
        vm.mark_read_bulk(listOf("id_2"))
        vm.mark_unread_bulk(listOf("id_2"))
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_2" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_read_bulk(any()) }
        coVerify(exactly = 2) { repository.mark_unread_bulk(listOf("id_2")) }
    }

    @Test
    fun `a failed bulk write still reverts when nothing newer happened`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_unread_bulk(any()) } returns Result.failure(RuntimeException("offline"))

        vm.load_inbox()
        advanceUntilIdle()
        vm.mark_unread_bulk(listOf("id_2"))
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.single { it.id == "id_2" }.is_read)
    }

    @Test
    fun `bulk mark unread cancels a pending mark as read from opening the message`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_unread_bulk(any()) } returns
            Result.success(BulkScopeResponse(affected_count = 1))

        vm.load_inbox()
        advanceUntilIdle()
        vm.on_user_opened_mail("id_1", "3_seconds")
        vm.mark_unread_bulk(listOf("id_1"))
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_read("id_1", true, any()) }
    }

    @Test
    fun `mark_unread right after opening skips the thread wide read`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        coEvery { repository.mark_read("id_1", true, any()) } coAnswers {
            kotlinx.coroutines.delay(1_000)
            Result.success(Unit)
        }
        coEvery { repository.mark_read("id_1", false, any()) } returns Result.success(Unit)
        coEvery { repository.mark_thread_read_all(any()) } returns Result.success(Unit)

        vm.load_inbox()
        advanceUntilIdle()
        vm.on_user_opened_mail("id_1", "immediate")
        runCurrent()
        vm.mark_unread("id_1")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_thread_read_all(any()) }
        coVerify(exactly = 1) { repository.mark_read("id_1", true, any()) }
        coVerify(exactly = 1) { repository.mark_read("id_1", false, any()) }
    }

    private fun unread_open_message(id: String) = read_state_message(id, false).copy(
        raw_item = ThreadMessageItem(id = id),
    )

    private fun stub_open_flow(page: InboxPage) {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        page.items.forEach { item ->
            coEvery { repository.fetch_single_message(item.id) } returns Result.success(item)
            coEvery { repository.fetch_thread(item.thread_token!!, any(), any()) } returns
                Result.success(listOf(unread_open_message(item.id)))
        }
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.mark_thread_read_all(any()) } returns Result.success(Unit)
        coEvery { repository.mark_thread_message_read(any(), any()) } coAnswers {
            if (secondArg<Boolean>()) sibling_reads += firstArg<ThreadMessageItem>().id
            Result.success(Unit)
        }
        coEvery { repository.mark_read_bulk(any()) } returns Result.success(BulkScopeResponse(affected_count = 1))
    }

    private val sibling_reads = mutableListOf<String>()

    private fun TestScope.open_then_mark_unread_then_open_next(mark_as_read: String) {
        vm.load_inbox()
        advanceUntilIdle()
        vm.on_user_opened_mail("id_1", mark_as_read)
        vm.load_thread("id_1")
        advanceUntilIdle()
        vm.on_opened_thread_known("id_1", emptyList())
        vm.mark_unread("id_1")
        vm.on_opened_thread_known("id_1", listOf("id_1"))
        vm.cancel_opened_mail("id_1")
        advanceUntilIdle()
        vm.on_user_opened_mail("id_3", mark_as_read)
        vm.load_thread("id_3")
        advanceUntilIdle()
        vm.cancel_opened_mail("id_3")
        vm.load_inbox(force = true)
        advanceUntilIdle()
    }

    @Test
    fun `opening another message right after mark_unread keeps the first one unread`() = runTest {
        stub_open_flow(fake_inbox_page(3))

        open_then_mark_unread_then_open_next("immediate")

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        assertTrue(vm.inbox_state.value.items.single { it.id == "id_3" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        assertFalse(sibling_reads.contains("id_1"))
        coVerify(exactly = 1) { repository.mark_read("id_1", true, any()) }
        coVerify(exactly = 1) { repository.mark_read("id_1", false, any()) }
    }

    @Test
    fun `opening another message after mark_unread with a read delay keeps the first one unread`() = runTest {
        stub_open_flow(fake_inbox_page(3))

        open_then_mark_unread_then_open_next("1_second")

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        assertTrue(vm.inbox_state.value.items.single { it.id == "id_3" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        assertFalse(sibling_reads.contains("id_1"))
        coVerify(exactly = 1) { repository.mark_read("id_1", false, any()) }
    }

    @Test
    fun `marking an earlier thread message unread keeps it and its row unread`() = runTest {
        val page = fake_inbox_page(3)
        stub_open_flow(page)
        coEvery { repository.fetch_thread("thread_1", any(), any()) } returns Result.success(
            listOf(
                read_state_message("m_old", true).copy(raw_item = ThreadMessageItem(id = "m_old")),
                unread_open_message("id_1"),
            ),
        )
        val bulk_reads = mutableListOf<String>()
        coEvery { repository.mark_read_bulk(any()) } coAnswers {
            bulk_reads += firstArg<List<String>>()
            Result.success(BulkScopeResponse(affected_count = 1))
        }

        vm.load_inbox()
        advanceUntilIdle()
        vm.on_user_opened_mail("id_1", "immediate")
        vm.load_thread("id_1")
        advanceUntilIdle()
        vm.on_opened_thread_known("id_1", emptyList())
        advanceUntilIdle()
        vm.mark_unread("m_old")
        vm.on_opened_thread_known("id_1", listOf("m_old"))
        vm.cancel_opened_mail("id_1")
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)

        vm.on_user_opened_mail("id_3", "immediate")
        vm.load_thread("id_3")
        advanceUntilIdle()
        vm.cancel_opened_mail("id_3")
        vm.load_inbox(force = true)
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.items.single { it.id == "id_1" }.is_read)
        io.mockk.unmockkStatic(Dispatchers::class)
        assertFalse(bulk_reads.contains("m_old"))
        assertFalse(sibling_reads.contains("m_old"))
        coVerify(exactly = 0) { repository.mark_read("m_old", true, any()) }
        coVerify(exactly = 1) { repository.mark_read("m_old", false, any()) }
    }

    @Test
    fun `mark all unread cancels a pending mark as read and wins over it`() = runTest {
        val page = fake_inbox_page(3)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(page)
        every { repository.folder_supports_bulk_scope(any()) } returns true
        coEvery { repository.mark_all_unread_scope(any()) } returns
            Result.success(BulkScopeResponse(affected_count = 3))

        vm.load_inbox()
        advanceUntilIdle()
        vm.on_user_opened_mail("id_1", "3_seconds")
        vm.mark_all_unread_scope("inbox")
        advanceUntilIdle()

        assertTrue(vm.inbox_state.value.items.none { it.is_read })
        io.mockk.unmockkStatic(Dispatchers::class)
        coVerify(exactly = 0) { repository.mark_read("id_1", true, any()) }
    }
    private fun rows_in_category(
        prefix: String,
        count: Int,
        category: String,
        day: Int,
        has_more: Boolean,
        next_cursor: String?,
    ): InboxPage {
        val base = fake_inbox_page(count)
        return base.copy(
            items = base.items.mapIndexed { i, item ->
                item.copy(
                    id = "${prefix}_$i",
                    thread_token = "${prefix}_thread_$i",
                    category = category,
                    timestamp = "2026-04-%02dT10:%02d:00Z".format(day, 59 - i),
                )
            },
            has_more = has_more,
            next_cursor = next_cursor,
        )
    }

    @Test
    fun `removing custom categories replaces rows still sorted by the old categories`() = runTest {
        val old_rows = rows_in_category("old", 30, "custom:politics", day = 20, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(old_rows)
        vm.load_inbox()
        advanceUntilIdle()
        assertEquals(30, vm.inbox_state.value.items.size)

        val fresh = rows_in_category("fresh", 3, "promotions", day = 26, has_more = true, next_cursor = "c2")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fresh)
        every { repository.set_custom_categories(any()) } returns true
        every { repository.custom_categories_fingerprint } returns 1

        vm.set_custom_categories(emptyList())
        advanceUntilIdle()

        val items = vm.inbox_state.value.items
        assertEquals(fresh.items.map { it.id }, items.map { it.id })
        assertTrue(items.none { it.category.startsWith("custom:") })
        assertEquals("c2", vm.inbox_state.value.next_cursor)
        verify { search_index_manager.expire_inbox_sync() }
        verify { folder_cache_store.set_categories_signature("1") }
    }

    @Test
    fun `a disk cache saved under other category rules is replaced at startup`() = runTest {
        var clears = 0
        coEvery { folder_cache_store.clear_all() } coAnswers { clears++ }
        val old_rows = rows_in_category("old", 30, "custom:politics", day = 20, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(old_rows)
        vm.load_inbox()
        advanceUntilIdle()

        val fresh = rows_in_category("fresh", 3, "updates", day = 26, has_more = true, next_cursor = "c2")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fresh)
        every { repository.set_custom_categories(any()) } returns false
        every { repository.custom_categories_fingerprint } returns 5
        every { folder_cache_store.categories_signature() } returns "9"

        vm.set_custom_categories(emptyList())
        advanceUntilIdle()

        assertEquals(fresh.items.map { it.id }, vm.inbox_state.value.items.map { it.id })
        assertEquals(1, clears)
        verify { search_index_manager.expire_inbox_sync() }
        verify { folder_cache_store.set_categories_signature("5") }
    }

    @Test
    fun `unchanged category rules with a matching disk cache keep the list`() = runTest {
        var clears = 0
        coEvery { folder_cache_store.clear_all() } coAnswers { clears++ }
        var fetches = 0
        val rows = rows_in_category("kept", 30, "primary", day = 20, has_more = true, next_cursor = "c1")
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            fetches++
            Result.success(rows)
        }
        vm.load_inbox()
        advanceUntilIdle()

        every { repository.set_custom_categories(any()) } returns false
        every { repository.custom_categories_fingerprint } returns 5
        every { folder_cache_store.categories_signature() } returns "5"

        vm.set_custom_categories(emptyList())
        advanceUntilIdle()

        assertEquals(30, vm.inbox_state.value.items.size)
        assertEquals(0, clears)
        verify(exactly = 0) { search_index_manager.expire_inbox_sync() }
        assertEquals(1, fetches)
    }

    private fun count_inbox_fetches(): () -> Int {
        var fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            fetches++
            Result.success(fake_inbox_page(3))
        }
        return { fetches }
    }

    @Test
    fun `fallback tick skips the refetch while live sync is connected and the list is fresh`() = runTest {
        var now = 1_000_000L
        vm.override_clock_ms = { now }
        vm.foreground_check = { true }
        val fetches = count_inbox_fetches()
        vm.load_inbox()
        advanceUntilIdle()
        val after_load = fetches()

        now += 60_000L
        vm.foreground_fallback_tick(live_sync_connected = true)
        advanceUntilIdle()

        assertEquals(after_load, fetches())
    }

    @Test
    fun `fallback tick refetches while live sync is connected once the list is older than the bound`() = runTest {
        var now = 1_000_000L
        vm.override_clock_ms = { now }
        vm.foreground_check = { true }
        val fetches = count_inbox_fetches()
        vm.load_inbox()
        advanceUntilIdle()
        val after_load = fetches()

        now += 15 * 60_000L + 1L
        vm.foreground_fallback_tick(live_sync_connected = true)
        advanceUntilIdle()

        assertTrue(fetches() > after_load)
    }

    @Test
    fun `fallback tick refetches when live sync is not connected`() = runTest {
        var now = 1_000_000L
        vm.override_clock_ms = { now }
        vm.foreground_check = { true }
        val fetches = count_inbox_fetches()
        vm.load_inbox()
        advanceUntilIdle()
        val after_load = fetches()

        now += 60_000L
        vm.foreground_fallback_tick(live_sync_connected = false)
        advanceUntilIdle()

        assertTrue(fetches() > after_load)
    }

    @Test
    fun `live event during load more is replayed when loading finishes`() = runTest {
        var now = 1_000_000L
        vm.override_clock_ms = { now }
        vm.foreground_check = { true }
        var fetches = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Result<InboxPage>>()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            fetches++
            if (secondArg<String?>() == "c1") gate.await() else Result.success(fake_inbox_page(3, has_more = true, next_cursor = "c1"))
        }
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        runCurrent()
        assertTrue(vm.inbox_state.value.is_loading_more)

        now += 1_000L
        val before_event = fetches
        vm.on_live_sync_event(LiveSyncEvent.new_mail)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(before_event, fetches)

        gate.complete(Result.success(InboxPage(items = emptyList(), has_more = false, next_cursor = null, total = 3)))
        advanceUntilIdle()

        assertTrue(fetches > before_event)
    }

    @Test
    fun `live event is ignored while the app is locked`() = runTest {
        vm.foreground_check = { true }
        var fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            fetches++
            Result.success(fake_inbox_page(3))
        }
        vm.load_inbox()
        advanceUntilIdle()
        every { repository.session_locked() } returns true
        val before = fetches

        vm.on_live_sync_event(LiveSyncEvent.new_mail)
        vm.on_live_sync_poll()
        advanceUntilIdle()

        assertEquals(before, fetches)
    }

    @Test
    fun `live sync poll revalidates the list when idle`() = runTest {
        vm.foreground_check = { true }
        var fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            fetches++
            Result.success(fake_inbox_page(3))
        }
        vm.load_inbox()
        advanceUntilIdle()
        every { repository.session_locked() } returns false
        val before = fetches

        vm.on_live_sync_poll()
        advanceUntilIdle()

        assertTrue(fetches > before)
    }

    @Test
    fun `fallback tick refetches after a live event whose revalidate failed`() = runTest {
        var now = 1_000_000L
        vm.override_clock_ms = { now }
        vm.foreground_check = { true }
        var fetches = 0
        var fail = false
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            fetches++
            if (fail) Result.failure(RuntimeException("offline")) else Result.success(fake_inbox_page(3))
        }
        vm.load_inbox()
        advanceUntilIdle()

        fail = true
        now += 1_000L
        val before_event = fetches
        vm.on_live_sync_event(LiveSyncEvent.new_mail)
        advanceUntilIdle()
        assertTrue(fetches > before_event)

        fail = false
        val after_failure = fetches
        now += 60_000L
        vm.foreground_fallback_tick(live_sync_connected = true)
        advanceUntilIdle()

        assertTrue(fetches > after_failure)
    }

    private fun record_draft_deletes(): MutableList<String> {
        val deleted = java.util.Collections.synchronizedList(mutableListOf<String>())
        coEvery { repository.delete_draft(any()) } answers {
            deleted.add(firstArg())
            Result.success(Unit)
        }
        return deleted
    }

    private fun defer_durable_work() {
        every { repository.durable_async<Any?>(any()) } answers {
            val block = firstArg<suspend () -> Any?>()
            kotlinx.coroutines.CoroutineScope(dispatcher).async { block() }
        }
    }

    private fun fake_draft_page(count: Int): InboxPage {
        val page = fake_inbox_page(count)
        return page.copy(items = page.items.map { it.copy(raw_item = MailItem(id = it.id, item_type = "draft")) })
    }

    private fun record_trashes(): MutableList<List<String>> {
        val trashed = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
        coEvery { repository.trash(any(), any(), any(), any()) } answers {
            trashed.add(firstArg())
            Result.success(Unit)
        }
        return trashed
    }

    private suspend fun TestScope.search_from_drafts(): MutableList<MailViewModel.ToastEvent> {
        val toasts = open_drafts_with_one_counted()
        val received = fake_inbox_page(1).items.first().copy(
            id = "received_1",
            thread_token = "",
            raw_item = MailItem(id = "received_1", item_type = "received"),
        )
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(listOf(received))
        vm.build_search_index()
        advanceUntilIdle()
        return toasts
    }

    @Test
    fun `deleting a received search result while in drafts trashes it instead of deleting a draft`() = runTest {
        val deleted = record_draft_deletes()
        val trashed = record_trashes()
        val toasts = search_from_drafts()
        val toasts_before = toasts.size

        vm.trash(listOf("received_1"))
        runCurrent()
        toasts.lastOrNull()?.on_timeout?.invoke()
        advanceUntilIdle()

        assertEquals(listOf(listOf("received_1")), trashed)
        assertEquals(emptyList<String>(), deleted)
        assertEquals(toasts_before, toasts.size)
        assertTrue(vm.search_state.value.all_items.single { it.id == "received_1" }.is_trashed)
        assertEquals(2, vm.inbox_state.value.items.size)
    }

    @Test
    fun `saved and local drafts deleted from drafts search are still deleted`() = runTest {
        val deleted = record_draft_deletes()
        val trashed = record_trashes()
        val toasts = search_from_drafts()
        val local_id = "${LOCAL_DRAFT_PREFIX}draft_1"

        vm.trash(listOf("id_1", local_id))
        runCurrent()
        toasts.last().on_timeout!!.invoke()
        advanceUntilIdle()

        assertEquals(emptyList<List<String>>(), trashed)
        assertEquals(listOf("id_1", local_id), deleted)
    }

    @Test
    fun `a mixed selection in drafts search splits drafts from received mail`() = runTest {
        val deleted = record_draft_deletes()
        val trashed = record_trashes()
        val toasts = search_from_drafts()
        val local_id = "${LOCAL_DRAFT_PREFIX}draft_1"

        vm.trash(listOf("id_1", "received_1", local_id), thread_count = 3)
        runCurrent()
        assertEquals(1, vm.batch_action_state.value?.count)
        toasts.last().on_timeout!!.invoke()
        advanceUntilIdle()

        assertEquals(listOf(listOf("received_1")), trashed)
        assertEquals(listOf("id_1", local_id), deleted)
        assertEquals(listOf("id_2"), vm.inbox_state.value.items.map { it.id })
    }

    private suspend fun TestScope.open_drafts_with_one_counted(): MutableList<MailViewModel.ToastEvent> {
        defer_durable_work()
        every { repository.server_draft_id_for(any(), any()) } answers { firstArg() }
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(drafts = 2))
        coEvery { repository.fetch_drafts(any(), any()) } returns Result.success(fake_draft_page(2))
        vm.load_inbox("drafts", force = true)
        vm.load_stats(force = true)
        advanceUntilIdle()
        val toasts = mutableListOf<MailViewModel.ToastEvent>()
        backgroundScope.launch { vm.toast_events.collect { toasts.add(it) } }
        runCurrent()
        return toasts
    }

    private suspend fun TestScope.index_draft_rows() {
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(fake_draft_page(2).items)
        vm.build_search_index()
        advanceUntilIdle()
        assertEquals(listOf("id_1", "id_2"), vm.search_state.value.all_items.map { it.id }.sorted())
    }

    @Test
    fun `discarding a server draft deletes it from drafts and lowers the drafts count`() = runTest {
        val deleted = record_draft_deletes()
        val toasts = open_drafts_with_one_counted()
        index_draft_rows()
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(drafts = 1))
        val trashed = java.util.Collections.synchronizedList(mutableListOf<List<String>>())
        coEvery { repository.trash(any(), any(), any(), any()) } answers {
            trashed.add(firstArg())
            Result.success(Unit)
        }

        vm.trash(listOf("id_1"))
        runCurrent()
        assertEquals(listOf("id_2"), vm.search_state.value.all_items.map { it.id })
        assertEquals(1, vm.inbox_state.value.stats?.drafts)
        toasts.last().on_timeout!!.invoke()
        advanceUntilIdle()

        assertEquals(emptyList<List<String>>(), trashed)
        assertEquals(listOf("id_1"), deleted)
        assertEquals(1, vm.inbox_state.value.items.size)
        assertEquals(listOf("id_2"), vm.search_state.value.all_items.map { it.id }.sorted())
        assertEquals(1, vm.inbox_state.value.stats?.drafts)
    }

    @Test
    fun `undoing a draft discard keeps the draft and its count`() = runTest {
        val deleted = record_draft_deletes()
        val toasts = open_drafts_with_one_counted()
        index_draft_rows()

        vm.trash(listOf("id_1"))
        runCurrent()
        assertEquals(listOf("id_2"), vm.search_state.value.all_items.map { it.id })
        toasts.last().on_undo!!.invoke()
        toasts.last().on_timeout?.invoke()
        advanceUntilIdle()

        assertEquals(emptyList<String>(), deleted)
        assertEquals(2, vm.inbox_state.value.items.size)
        assertEquals(listOf("id_1", "id_2"), vm.search_state.value.all_items.map { it.id }.sorted())
        assertEquals(2, vm.inbox_state.value.stats?.drafts)
    }

    @Test
    fun `a pending draft discard cannot remove or restore drafts after switching accounts`() = runTest {
        val deleted = record_draft_deletes()
        val toasts = open_drafts_with_one_counted()
        index_draft_rows()
        vm.trash(listOf("id_1"))
        runCurrent()
        val event = toasts.last()

        vm.reset_for_account_switch()
        event.on_undo!!.invoke()
        event.on_timeout!!.invoke()
        advanceUntilIdle()

        assertTrue(vm.search_state.value.all_items.isEmpty())
        assertTrue(vm.inbox_state.value.items.isEmpty())
        assertEquals(emptyList<String>(), deleted)
    }

    @Test
    fun `a failed draft discard restores the drafts count`() = runTest {
        val toasts = open_drafts_with_one_counted()
        index_draft_rows()
        coEvery { repository.delete_draft(any()) } returns Result.failure(IllegalStateException("offline"))
        coEvery { repository.get_stats() } returns Result.failure(IllegalStateException("offline"))

        vm.trash(listOf("id_1"))
        runCurrent()
        assertEquals(listOf("id_2"), vm.search_state.value.all_items.map { it.id })
        toasts.last().on_timeout!!.invoke()
        advanceUntilIdle()

        assertEquals(2, vm.inbox_state.value.items.size)
        assertEquals(listOf("id_1", "id_2"), vm.search_state.value.all_items.map { it.id }.sorted())
        assertEquals(2, vm.inbox_state.value.stats?.drafts)
    }

    private suspend fun index_search_results(tags: Map<String, List<String>>) {
        val items = fake_inbox_page(tags.size).items.mapIndexed { index, item ->
            val id = tags.keys.elementAt(index)
            item.copy(id = id, thread_token = "", tag_tokens = tags.getValue(id))
        }
        coEvery { repository.fetch_all_for_search(any()) } returns Result.success(items)
        vm.build_search_index()
    }

    private fun search_tags(id: String): List<String> =
        vm.search_state.value.all_items.first { it.id == id }.tag_tokens

    @Test
    fun `labeling selected search results shows the label on every result`() = runTest {
        index_search_results(mapOf("s1" to emptyList(), "s2" to listOf("tag_b"), "s3" to emptyList()))
        advanceUntilIdle()
        coEvery { repository.add_tag_bulk(any(), "tag_a") } returns emptySet()

        vm.apply_tag_bulk(listOf("s1", "s2"), "tag_a", "Receipts")

        assertEquals(listOf("tag_a"), search_tags("s1"))
        assertEquals(listOf("tag_b", "tag_a"), search_tags("s2"))
        assertEquals(emptyList<String>(), search_tags("s3"))
        advanceUntilIdle()
        assertEquals(listOf("tag_a"), search_tags("s1"))
        coVerify { repository.add_tag_bulk(listOf("s1", "s2"), "tag_a") }
    }

    @Test
    fun `removing a label from selected search results clears it in place`() = runTest {
        index_search_results(mapOf("s1" to listOf("tag_a"), "s2" to listOf("tag_a", "tag_b")))
        advanceUntilIdle()
        coEvery { repository.remove_tag_bulk(any(), "tag_a") } returns emptySet()

        vm.remove_tag_bulk(listOf("s1", "s2"), "tag_a", "Receipts")

        assertEquals(emptyList<String>(), search_tags("s1"))
        assertEquals(listOf("tag_b"), search_tags("s2"))
        advanceUntilIdle()
        assertEquals(listOf("tag_b"), search_tags("s2"))
    }

    @Test
    fun `a failed search result label reverts only the failed results`() = runTest {
        index_search_results(mapOf("s1" to emptyList(), "s2" to listOf("tag_a")))
        advanceUntilIdle()
        coEvery { repository.add_tag_bulk(any(), "tag_a") } returns setOf("s1", "s2")

        vm.apply_tag_bulk(listOf("s1", "s2"), "tag_a", "Receipts")
        advanceUntilIdle()

        assertEquals(emptyList<String>(), search_tags("s1"))
        assertEquals(listOf("tag_a"), search_tags("s2"))
    }

    @Test
    fun `a failed label keeps the other labels picked in the same sheet`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(2))
        vm.load_inbox("inbox")
        advanceUntilIdle()
        val ids = vm.inbox_state.value.items.map { it.id }
        index_search_results(ids.associateWith { emptyList() })
        advanceUntilIdle()
        coEvery { repository.add_tag_bulk(any(), "tag_a") } returns ids.toSet()
        coEvery { repository.add_tag_bulk(any(), "tag_b") } returns emptySet()

        vm.apply_tag_bulk(ids, "tag_a", "Receipts")
        vm.apply_tag_bulk(ids, "tag_b", "Travel")
        advanceUntilIdle()

        ids.forEach { id ->
            assertEquals(listOf("tag_b"), vm.inbox_state.value.items.first { it.id == id }.tag_tokens)
            assertEquals(listOf("tag_b"), search_tags(id))
        }
    }

    @Test
    fun `a failed removal keeps the other changes made in the same sheet`() = runTest {
        val session = org.astermail.android.labels.bulk_label_session { deliver -> deliver(listOf("s1", "s2")) }
        index_search_results(mapOf("s1" to listOf("tag_a"), "s2" to listOf("tag_a")))
        advanceUntilIdle()
        coEvery { repository.remove_tag_bulk(any(), "tag_a") } returns setOf("s1", "s2")
        coEvery { repository.add_tag_bulk(any(), "tag_b") } returns emptySet()

        listOf("tag_a", "tag_b").forEach { token ->
            session.toggle(
                tag_token = token,
                applied = setOf("tag_a"),
                on_apply = { ids -> vm.apply_tag_bulk(ids, token, token) },
                on_remove = { ids -> vm.remove_tag_bulk(ids, token, token) },
            )
        }
        advanceUntilIdle()

        listOf("s1", "s2").forEach { id ->
            assertEquals(setOf("tag_a", "tag_b"), search_tags(id).toSet())
        }
    }

    @Test
    fun `labeling one search result updates it in place`() = runTest {
        index_search_results(mapOf("s1" to emptyList()))
        advanceUntilIdle()
        coEvery { repository.add_tag_to_item("s1", "tag_a") } returns Result.success(Unit)

        vm.apply_tag("s1", "tag_a", "Receipts")

        assertEquals(listOf("tag_a"), search_tags("s1"))
    }

    @Test
    fun `returning after a long background fetches the unread count without waiting`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        var list_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            list_fetches += 1
            Result.success(fake_inbox_page(3))
        }
        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 3, unread = 7, starred = 0),
        )
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()
        assertEquals(7, vm.inbox_state.value.stats?.unread)

        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 3, unread = 1, starred = 0),
        )
        clock += 10 * 60_000L
        vm.refresh_on_resume("inbox")
        runCurrent()

        assertEquals(1, vm.inbox_state.value.stats?.unread)
    }

    @Test
    fun `a short app switch keeps the list on screen and fetches it once`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        var list_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            list_fetches += 1
            Result.success(fake_inbox_page(3))
        }
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        clock += 5_000L
        vm.refresh_on_resume("inbox")
        runCurrent()

        assertEquals(3, vm.inbox_state.value.items.size)
        assertFalse(vm.inbox_state.value.is_loading)
        advanceUntilIdle()
        assertEquals(1, list_fetches)
    }

    @Test
    fun `process start after a long background refreshes count and list once`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        var list_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            list_fetches += 1
            Result.success(fake_inbox_page(3))
        }
        var stats_fetches = 0
        coEvery { repository.get_stats() } answers {
            stats_fetches += 1
            Result.success(MailUserStatsResponse(total_items = 3, unread = 7, starred = 0))
        }
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        val stats_gate = kotlinx.coroutines.CompletableDeferred<Result<MailUserStatsResponse>>()
        coEvery { repository.get_stats() } coAnswers {
            stats_fetches += 1
            stats_gate.await()
        }
        vm.on_process_background()
        clock += 31 * 60_000L
        vm.on_process_foreground()
        runCurrent()

        assertTrue(vm.inbox_state.value.stats_refreshing)
        assertEquals(2, stats_fetches)
        assertEquals(2, list_fetches)

        vm.refresh_on_resume("inbox")
        vm.refresh_after_background()
        vm.load_stats(force = false)
        runCurrent()
        stats_gate.complete(Result.success(MailUserStatsResponse(total_items = 3, unread = 1, starred = 0)))
        advanceUntilIdle()

        assertEquals(1, vm.inbox_state.value.stats?.unread)
        assertFalse(vm.inbox_state.value.stats_refreshing)
        assertEquals(3, vm.inbox_state.value.items.size)
        assertEquals(2, stats_fetches)
        assertEquals(2, list_fetches)
    }

    @Test
    fun `process start after a short switch leaves the screen alone`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        var list_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            list_fetches += 1
            Result.success(fake_inbox_page(3))
        }
        var stats_fetches = 0
        coEvery { repository.get_stats() } answers {
            stats_fetches += 1
            Result.success(MailUserStatsResponse(total_items = 3, unread = 7, starred = 0))
        }
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        vm.on_process_background()
        clock += 5_000L
        vm.on_process_foreground()
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.stats_refreshing)
        assertEquals(1, stats_fetches)
        assertEquals(1, list_fetches)
    }

    @Test
    fun `a failed count refresh clears the refreshing state`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        var list_fetches = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            list_fetches += 1
            Result.success(fake_inbox_page(3))
        }
        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 3, unread = 7, starred = 0),
        )
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        coEvery { repository.get_stats() } returns Result.failure(java.io.IOException("offline"))
        vm.on_process_background()
        clock += 10 * 60_000L
        vm.on_process_foreground()
        advanceUntilIdle()

        assertFalse(vm.inbox_state.value.stats_refreshing)
        assertEquals(7, vm.inbox_state.value.stats?.unread)
    }

    @Test
    fun `process start after a long background marks the list count stale until the list lands`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 3, unread = 7, starred = 0),
        )
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()
        assertFalse(list_count_refreshing(vm.inbox_state.value))

        val list_gate = kotlinx.coroutines.CompletableDeferred<Result<InboxPage>>()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers { list_gate.await() }
        vm.on_process_background()
        clock += 31 * 60_000L
        vm.on_process_foreground()
        runCurrent()

        assertTrue(list_count_refreshing(vm.inbox_state.value))

        clock += 2_500L
        list_gate.complete(Result.success(fake_inbox_page(3)))
        advanceUntilIdle()

        assertFalse(list_count_refreshing(vm.inbox_state.value))
        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `a failed list refresh after a long background stops marking the count stale`() = runTest {
        var clock = 1_000_000L
        vm.override_clock_ms = { clock }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        coEvery { repository.get_stats() } returns Result.success(
            MailUserStatsResponse(total_items = 3, unread = 7, starred = 0),
        )
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.failure(java.io.IOException("offline"))
        vm.on_process_background()
        clock += 31 * 60_000L
        vm.on_process_foreground()
        advanceUntilIdle()

        assertFalse(list_count_refreshing(vm.inbox_state.value))
        assertEquals(3, vm.inbox_state.value.items.size)
    }

    @Test
    fun `opening a message that decrypts replaces its failed list row`() = runTest {
        val good = fake_inbox_page(1).items[0]
        val failed = good.copy(
            sender_name = "Encrypted",
            sender_email = "",
            subject = "Could not decrypt",
            preview = "",
            is_read = true,
            labels = listOf("work_token"),
            is_undecryptable = true,
        )
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(InboxPage(listOf(failed), false, null, 1))
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(good.copy(is_read = false))
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(emptyList())

        vm.load_inbox()
        advanceUntilIdle()
        assertTrue(vm.inbox_state.value.items.single().is_undecryptable)

        vm.load_thread("id_1")
        advanceUntilIdle()

        val row = vm.inbox_state.value.items.single()
        assertFalse(row.is_undecryptable)
        assertEquals("sender1@example.com", row.sender_email)
        assertEquals("Subject 1", row.subject)
        assertTrue(row.is_read)
        assertEquals(listOf("work_token"), row.labels)
    }

    @Test
    fun `opening a message that still fails keeps the existing row`() = runTest {
        val good = fake_inbox_page(1).items[0]
        val failed = good.copy(sender_email = "", subject = "", preview = "", is_undecryptable = true)
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(InboxPage(listOf(good), false, null, 1))
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(failed)
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(emptyList())

        vm.load_inbox()
        advanceUntilIdle()
        vm.load_thread("id_1")
        advanceUntilIdle()

        val row = vm.inbox_state.value.items.single()
        assertFalse(row.is_undecryptable)
        assertEquals("Subject 1", row.subject)
    }

    private fun TestScope.refresh_failure_toasts(announce: Boolean): List<String> {
        every { context.getString(org.astermail.android.R.string.error_server_unreachable) } returns "not reached"
        every { context.getString(org.astermail.android.R.string.error_no_connection) } returns "not reached"
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(2))
        vm.load_inbox()
        advanceUntilIdle()
        val toasts = mutableListOf<MailViewModel.ToastEvent>()
        backgroundScope.launch { vm.toast_events.collect { toasts.add(it) } }
        runCurrent()

        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.failure(java.io.IOException("offline"))
        if (announce) vm.refresh(announce_failure = true) else vm.refresh()
        advanceUntilIdle()
        runCurrent()
        return toasts.map { it.message }
    }

    @Test
    fun `a pull to refresh that fails says so once and keeps the rows`() = runTest {
        assertEquals(listOf("not reached"), refresh_failure_toasts(announce = true))
        assertEquals(2, vm.inbox_state.value.items.size)
        assertFalse(vm.inbox_state.value.is_refreshing)
    }

    @Test
    fun `a background refresh that fails stays quiet and keeps the rows`() = runTest {
        assertEquals(emptyList<String>(), refresh_failure_toasts(announce = false))
        assertEquals(2, vm.inbox_state.value.items.size)
    }

    @Test
    fun `a pull to refresh on an empty list leaves the reason to the error screen`() = runTest {
        every { context.getString(org.astermail.android.R.string.error_server_unreachable) } returns "not reached"
        every { context.getString(org.astermail.android.R.string.error_no_connection) } returns "not reached"
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.failure(java.io.IOException("offline"))
        val toasts = mutableListOf<MailViewModel.ToastEvent>()
        backgroundScope.launch { vm.toast_events.collect { toasts.add(it) } }
        runCurrent()

        vm.refresh(announce_failure = true)
        advanceUntilIdle()
        runCurrent()

        assertTrue(toasts.isEmpty())
        assertEquals("not reached", vm.inbox_state.value.error)
    }

    @Test
    fun `pull to refresh forgets remembered decrypt failures`() = runTest {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(1))

        vm.load_inbox()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        io.mockk.verify { repository.forget_decrypt_failures() }
    }

    private fun server_row(n: Int, pinned: Boolean = false): InboxItem {
        val raw = mockk<org.astermail.android.api.mail.MailItem>(relaxed = true)
        every { raw.metadata } returns org.astermail.android.api.mail.MailItemMetadata(is_pinned = pinned)
        return fake_inbox_page(1).items[0].copy(
            id = "row_$n",
            thread_token = "row_thread_$n",
            timestamp = java.time.Instant.ofEpochSecond(1_770_000_000L - n * 60L).toString(),
            raw_item = raw,
        )
    }

    private fun serve_inbox(server: MutableList<InboxItem>, failing_cursor: () -> Boolean = { false }) {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            val size = firstArg<Int>()
            val cursor = secondArg<String?>()
            if (cursor != null && failing_cursor()) {
                Result.failure(java.io.IOException("offline"))
            } else {
                val start = cursor?.toInt() ?: 0
                val slice = server.drop(start).take(size)
                val more = start + size < server.size
                Result.success(
                    InboxPage(
                        items = slice,
                        has_more = more,
                        next_cursor = if (more) (start + size).toString() else null,
                        total = server.size,
                        raw_ids = slice.mapTo(HashSet()) { it.id },
                    ),
                )
            }
        }
    }

    private fun shown_ids() = vm.inbox_state.value.items.map { it.id }

    @Test
    fun `pull to refresh drops rows removed elsewhere beyond the first page`() = runTest {
        val server = (0 until 150).map { server_row(it) }.toMutableList()
        serve_inbox(server)
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()
        assertEquals(150, shown_ids().size)

        server.removeAll { it.id.removePrefix("row_").toInt() in 60..139 }
        vm.refresh()
        advanceUntilIdle()

        assertEquals(server.map { it.id }, shown_ids())
        assertFalse(vm.inbox_state.value.has_more)
    }

    @Test
    fun `reload drops rows removed elsewhere beyond the first page`() = runTest {
        val server = (0 until 150).map { server_row(it) }.toMutableList()
        serve_inbox(server)
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()

        server.removeAll { it.id.removePrefix("row_").toInt() >= 55 }
        vm.load_inbox(force = true)
        advanceUntilIdle()

        assertEquals(server.map { it.id }, shown_ids())
    }

    @Test
    fun `live sync drops rows removed elsewhere beyond the first page`() = runTest {
        val new_mail = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        every { repository.new_mail_events } returns new_mail
        vm = new_view_model()
        val server = (0 until 100).map { server_row(it) }.toMutableList()
        serve_inbox(server)
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()

        server.removeAll { it.id == "row_75" || it.id == "row_99" }
        new_mail.emit(Unit)
        advanceUntilIdle()

        assertEquals(server.map { it.id }, shown_ids())
    }

    @Test
    fun `an old pinned row does not hide removals below the first page`() = runTest {
        val server = (listOf(server_row(5000, pinned = true)) + (0 until 100).map { server_row(it) }).toMutableList()
        serve_inbox(server)
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()

        server.removeAll { it.id == "row_70" }
        vm.refresh()
        advanceUntilIdle()

        assertFalse("row_70" in shown_ids())
        assertEquals(server.map { it.id }.toSet(), shown_ids().toSet())
    }

    @Test
    fun `refresh keeps rows that could not be checked when a deeper page fails`() = runTest {
        val server = (0 until 150).map { server_row(it) }.toMutableList()
        var offline = false
        serve_inbox(server) { offline }
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()

        offline = true
        vm.refresh()
        advanceUntilIdle()

        assertEquals(150, shown_ids().size)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.label_count_signals(action: () -> Unit): Int {
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(3))
        vm.load_inbox()
        advanceUntilIdle()
        var signals = 0
        val watcher = launch { TagCountEvents.changed.collect { signals++ } }
        testScheduler.runCurrent()
        action()
        advanceUntilIdle()
        watcher.cancel()
        return signals
    }

    @Test
    fun `reading a message refreshes label unread counts`() = runTest {
        coEvery { repository.mark_read("id_1", true, any()) } returns Result.success(Unit)
        assertTrue(label_count_signals { vm.mark_read("id_1") } > 0)
    }

    @Test
    fun `a refused read does not refresh label unread counts`() = runTest {
        coEvery { repository.mark_read("id_1", true, any()) } returns Result.failure(RuntimeException("refused"))
        assertEquals(0, label_count_signals { vm.mark_read("id_1") })
    }

    @Test
    fun `marking a message unread refreshes label unread counts`() = runTest {
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        vm.load_inbox()
        assertTrue(label_count_signals {
            vm.mark_read("id_1")
            vm.mark_unread("id_1")
        } > 0)
    }

    @Test
    fun `trashing a message refreshes label unread counts`() = runTest {
        coEvery { repository.trash(any(), any(), any(), any()) } returns Result.success(Unit)
        assertTrue(label_count_signals { vm.trash(listOf("id_3")) } > 0)
    }

    @Test
    fun `archiving a message refreshes label unread counts`() = runTest {
        coEvery { repository.archive(any(), any(), any()) } returns Result.success(Unit)
        assertTrue(label_count_signals { vm.archive(listOf("id_2")) } > 0)
    }

    @Test
    fun `adding a label refreshes label unread counts`() = runTest {
        coEvery { repository.add_tag_to_item("id_1", "work") } returns Result.success(Unit)
        assertTrue(label_count_signals { vm.apply_tag("id_1", "work", "Work") } > 0)
    }

    @Test
    fun `removing a label refreshes label unread counts`() = runTest {
        coEvery { repository.remove_tag_from_item("id_1", "work") } returns Result.success(Unit)
        assertTrue(label_count_signals { vm.remove_tag("id_1", "work", "Work") } > 0)
    }

    @Test
    fun `new mail in the stats refreshes label unread counts`() = runTest {
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(inbox = 3, unread = 3))
        vm.load_stats(force = true)
        advanceUntilIdle()
        assertTrue(label_count_signals {
            coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(inbox = 4, unread = 4))
            vm.load_stats(force = true)
        } > 0)
    }

    @Test
    fun `pulling to refresh refreshes label unread counts`() = runTest {
        assertTrue(label_count_signals { vm.refresh() } > 0)
    }

    @Test
    fun `a change from another device refreshes label unread counts`() = runTest {
        assertTrue(label_count_signals { vm.on_live_sync_event(LiveSyncEvent.mail_changed) } > 0)
    }

    @Test
    fun `marking a message as spam refreshes label unread counts`() = runTest {
        coEvery { repository.mark_spam(any(), any(), any()) } returns Result.success(Unit)
        assertTrue(label_count_signals { vm.mark_spam(listOf("id_2")) } > 0)
    }

    private fun label_unread_settings(
        tags_api: org.astermail.android.api.tags.TagsApi,
        enabled: Boolean,
    ): org.astermail.android.settings.SettingsViewModel {
        val session_key_store = mockk<org.astermail.android.storage.SessionKeyStore>(relaxed = true)
        every { session_key_store.get_user_id() } returns "user_1"
        every { session_key_store.get_data_kek() } answers { ByteArray(32) { 1 } }
        every { session_key_store.keys_settled() } returns true
        val auth_repository = mockk<org.astermail.android.auth.AuthRepository>(relaxed = true)
        every { auth_repository.is_signed_in } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        val preferences_api = mockk<org.astermail.android.api.preferences.PreferencesApi>(relaxed = true)
        coEvery { preferences_api.get_encrypted_preferences() } throws RuntimeException("offline")
        val preferences_cache = mockk<org.astermail.android.storage.PreferencesCacheStore>(relaxed = true)
        every { preferences_cache.read("user_1") } returns """{"sidebar_label_unread_count":$enabled}"""
        val theme_store = mockk<org.astermail.android.storage.ThemeStore>(relaxed = true)
        every { theme_store.theme_mode } returns
            kotlinx.coroutines.flow.MutableStateFlow(org.astermail.android.storage.ThemeMode.system)
        every { theme_store.text_size } returns
            kotlinx.coroutines.flow.MutableStateFlow(org.astermail.android.storage.TextSize.default_size)
        every { theme_store.color_theme } returns kotlinx.coroutines.flow.MutableStateFlow("aster")
        every { theme_store.custom_theme_seed } returns kotlinx.coroutines.flow.MutableStateFlow("")
        every { theme_store.custom_theme_overrides } returns kotlinx.coroutines.flow.MutableStateFlow(emptyMap())
        every { theme_store.font_choice } returns kotlinx.coroutines.flow.MutableStateFlow("default")
        every { theme_store.high_contrast } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.reduce_transparency } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.reduce_motion } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.compact_mode } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.text_spacing } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.underline_links } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.hide_scrollbars } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.dyslexia_font } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { theme_store.haptic_enabled } returns kotlinx.coroutines.flow.MutableStateFlow(true)
        return org.astermail.android.settings.SettingsViewModel(
            auth_api = mockk(relaxed = true),
            user_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            family_api = mockk(relaxed = true),
            tags_api = tags_api,
            preferences_api = preferences_api,
            signatures_api = mockk(relaxed = true),
            ghost_alias_api = mockk(relaxed = true),
            developer_api = mockk(relaxed = true),
            subscriptions_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            security_api = mockk(relaxed = true),
            encryption_api = mockk(relaxed = true),
            alias_detail_api = mockk(relaxed = true),
            recovery_api = mockk(relaxed = true),
            mail_rules_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            auth_repository = auth_repository,
            session_key_store = session_key_store,
            token_store = mockk(relaxed = true),
            account_store = mockk(relaxed = true),
            preferences_cache = preferences_cache,
            theme_store = theme_store,
            context = context,
        ).also {
            it.default_dispatcher = dispatcher
            it.io_dispatcher = dispatcher
            it.await_session_ready = {}
        }
    }

    private fun kotlinx.coroutines.test.TestScope.label_count_requests_after_drain(enabled: Boolean): Int {
        var requests = 0
        val tags_api = mockk<org.astermail.android.api.tags.TagsApi>(relaxed = true)
        coEvery { tags_api.get_tag_counts() } coAnswers {
            requests++
            org.astermail.android.api.tags.TagCountsResponse()
        }
        val queued = PendingMailAction(
            id = 1L,
            account_id = "user_1",
            kind = PendingActionKind.mark_read,
            payload = PendingActionPayload(ids = listOf("id_1")),
            created_at_ms = 1L,
            attempts = 0,
        )
        val actions = kotlinx.coroutines.flow.MutableStateFlow(listOf(queued))
        every { repository.current_account_id() } returns "user_1"
        every { repository.pending_actions } returns actions
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(fake_inbox_page(3))
        val settings = label_unread_settings(tags_api, enabled)
        try {
            new_view_model()
            advanceUntilIdle()
            assertEquals(enabled, settings.state.value.preferences?.sidebar_label_unread_count)
            val before = requests
            actions.value = emptyList()
            advanceUntilIdle()
            return requests - before
        } finally {
            settings.viewModelScope.cancel()
        }
    }

    @Test
    fun `sending queued offline actions refreshes label unread counts once`() = runTest {
        assertEquals(1, label_count_requests_after_drain(enabled = true))
    }

    @Test
    fun `sending queued offline actions requests no label unread counts while the setting is off`() = runTest {
        assertEquals(0, label_count_requests_after_drain(enabled = false))
    }

    private fun limit_sending() =
        org.astermail.android.api.SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)

    private fun assert_limited(result: Result<*>) {
        assertTrue(org.astermail.android.is_sending_limited(result.exceptionOrNull()))
        assertTrue(org.astermail.android.api.SendingLimitBus.take_notice())
        org.astermail.android.api.SendingLimitBus.reset()
    }

    @Test
    fun `an undo send makes no call while sending is limited`() = runTest {
        limit_sending()
        val result = vm.schedule_send_with_undo(
            to = listOf("user@example.com"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            sender_email = null,
            sender_display_name = null,
            thread_token = "thread_1",
            undo_seconds = 10,
        )

        assert_limited(result)
        coVerify(exactly = 0) {
            repository.schedule_send_with_undo(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `a scheduled send makes no call while sending is limited`() = runTest {
        limit_sending()
        val result = vm.schedule_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
            scheduled_at = "2030-01-01T00:00:00Z",
        )

        assert_limited(result)
        coVerify(exactly = 0) {
            repository.schedule_email(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `a direct send makes no call while sending is limited`() = runTest {
        limit_sending()
        val result = vm.send_email(
            to = listOf("user@example.com"),
            subject = "Hello",
            body_html = "<p>Hi</p>",
        )

        assert_limited(result)
    }

    @Test
    fun `sending a scheduled message now makes no call while sending is limited`() = runTest {
        limit_sending()
        vm.send_scheduled_now("sched_1")
        advanceUntilIdle()

        assertTrue(org.astermail.android.api.SendingLimitBus.take_notice())
        org.astermail.android.api.SendingLimitBus.reset()
        coVerify(exactly = 0) { repository.send_scheduled_now(any()) }
    }

    @Test
    fun `an accepted address change sends the message again`() = runTest {
        org.astermail.android.api.SendingLimitBus.reset()
        coEvery { repository.accept_external_routes(listOf("friend@example.com")) } returns true

        vm.accept_external_routes_and_retry("pend_1", listOf("friend@example.com"))
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.retry_failed_send("pend_1", false) }
    }

    @Test
    fun `an address change that cannot be saved does not send the message again`() = runTest {
        org.astermail.android.api.SendingLimitBus.reset()
        coEvery { repository.accept_external_routes(any()) } returns false
        vm.accept_external_routes_and_retry("pend_1", listOf("friend@example.com"))
        advanceUntilIdle()

        coEvery { repository.accept_external_routes(any()) } throws IllegalStateException("not saved")
        vm.accept_external_routes_and_retry("pend_1", listOf("friend@example.com"))
        advanceUntilIdle()

        coVerify(exactly = 2) { repository.accept_external_routes(any()) }
        coVerify(exactly = 0) { repository.retry_failed_send(any(), any()) }
    }

    @Test
    fun `an address change that cannot be saved shows an error`() = runTest {
        org.astermail.android.api.SendingLimitBus.reset()
        every { context.getString(org.astermail.android.R.string.send_key_check_failed) } returns "not sent"
        val toasts = mutableListOf<MailViewModel.ToastEvent>()
        backgroundScope.launch { vm.toast_events.collect { toasts.add(it) } }
        runCurrent()

        coEvery { repository.accept_external_routes(any()) } returns false
        vm.accept_external_routes_and_retry("pend_1", listOf("friend@example.com"))
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf("not sent"), toasts.map { it.message })

        coEvery { repository.accept_external_routes(any()) } throws IllegalStateException("not saved")
        vm.accept_external_routes_and_retry("pend_1", listOf("friend@example.com"))
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf("not sent", "not sent"), toasts.map { it.message })
        coVerify(exactly = 0) { repository.retry_failed_send(any(), any()) }
    }

    @Test
    fun `a canceled address change stays canceled and shows no error`() = runTest {
        org.astermail.android.api.SendingLimitBus.reset()
        every { context.getString(org.astermail.android.R.string.send_key_check_failed) } returns "not sent"
        val toasts = mutableListOf<MailViewModel.ToastEvent>()
        backgroundScope.launch { vm.toast_events.collect { toasts.add(it) } }
        runCurrent()
        coEvery { repository.accept_external_routes(any()) } throws
            kotlinx.coroutines.CancellationException("scope closed")
        val parent = checkNotNull(vm.viewModelScope.coroutineContext[kotlinx.coroutines.Job])
        val earlier = parent.children.toSet()

        vm.accept_external_routes_and_retry("pend_1", listOf("friend@example.com"))
        val change = parent.children.first { it !in earlier }
        advanceUntilIdle()
        runCurrent()

        coVerify(exactly = 1) { repository.accept_external_routes(any()) }
        assertTrue(change.isCancelled)
        assertTrue(toasts.isEmpty())
        coVerify(exactly = 0) { repository.retry_failed_send(any(), any()) }
    }

    @Test
    fun `retrying a failed send keeps it and makes no call while sending is limited`() = runTest {
        limit_sending()
        vm.retry_failed_send("pend_1")
        vm.retry_failed_sends()
        advanceUntilIdle()

        assertTrue(org.astermail.android.api.SendingLimitBus.take_notice())
        org.astermail.android.api.SendingLimitBus.reset()
        coVerify(exactly = 0) { repository.retry_failed_send(any(), any()) }
        coVerify(exactly = 0) { repository.retry_failed_sends() }
        coVerify(exactly = 0) { repository.discard_failed_sends() }
    }

    @Test
    fun `a reaction makes no call and shows no chip while sending is limited`() = runTest {
        val inbox_item = fake_inbox_page(1).items[0]
        val message = ThreadMessageDecrypted(
            id = "id_1",
            sender_name = "Friend",
            sender_email = "friend@astermail.org",
            to_label = "me",
            timestamp = "2026-04-26T10:00:00Z",
            body_text = "Hello",
            body_html = "<p>Hello</p>",
            is_encrypted = true,
            is_read = true,
            raw_item = mockk(relaxed = true),
            to_addresses = listOf("me@astermail.org"),
        )
        coEvery { repository.fetch_single_message("id_1") } returns Result.success(inbox_item)
        every { repository.get_user_email() } returns "me@astermail.org"
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(listOf(message))
        coEvery { repository.decrypt_single_thread_message(any()) } returns message
        vm.load_thread("id_1")
        advanceUntilIdle()
        limit_sending()

        var outcome: String? = "unset"
        vm.send_reaction(
            message_id = "id_1",
            emoji = "x",
            sender_email = "me@astermail.org",
            sender_resolved = true,
        ) { outcome = it }
        advanceUntilIdle()

        assertNull(outcome)
        assertTrue(org.astermail.android.api.SendingLimitBus.take_notice())
        org.astermail.android.api.SendingLimitBus.reset()
        assertTrue(vm.message_reactions.value["id_1"].isNullOrEmpty())
        coVerify(exactly = 0) {
            repository.send_reaction(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `inbox rows are saved under the account that loaded them`() = runTest {
        every { repository.current_account_id() } returns "account_a"
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns Result.success(fake_inbox_page(3))
        vm.load_inbox("inbox", force = true)
        advanceUntilIdle()
        coVerify(atLeast = 1) { folder_cache_store.save("inbox", any(), any(), "account_a") }
    }

    @Test
    fun `inbox rows loaded for one account are not saved after another becomes current`() = runTest {
        var current = "account_a"
        every { repository.current_account_id() } answers { current }
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            current = "account_b"
            Result.success(fake_inbox_page(3))
        }
        vm.load_inbox("inbox", force = true)
        advanceUntilIdle()
        assertEquals("account_b", current)
        coVerify(exactly = 0) { folder_cache_store.save(any(), any(), any(), any()) }
    }

    @Test
    fun `a verdict on mail from inside Aster sends no link details`() = runTest {
        vm.mark_not_phishing("item_1", "friend@astermail.org", "<a href=\"https://example.test\">x</a>", false)
        advanceUntilIdle()

        coVerify(exactly = 0) { repository.send_phishing_verdict(any(), any(), any()) }
    }

    @Test
    fun `a verdict on outside mail is sent`() = runTest {
        vm.mark_not_phishing("item_1", "friend@example.test", "<a href=\"https://example.test\">x</a>", true)
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.send_phishing_verdict("not_phishing", any(), "friend@example.test") }
    }
}
