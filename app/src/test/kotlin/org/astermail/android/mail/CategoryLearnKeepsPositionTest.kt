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

package org.astermail.android.mail

import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.mail.MailUserStatsResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CategoryLearnKeepsPositionTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: MailRepository
    private lateinit var vm: MailViewModel
    private val tracked_models = mutableListOf<MailViewModel>()
    private val scope_key = "newest|inbox|primary"

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        io.mockk.mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
        io.mockk.mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        val context = mockk<android.content.Context>(relaxed = true)
        repository = mockk(relaxed = true)
        every { repository.is_conversation_grouping_enabled } returns true
        val folder_cache_store = mockk<FolderCacheStore>(relaxed = true)
        every { folder_cache_store.cached_stats(any()) } returns null
        every { repository.send_result_events } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.new_mail_events } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.pending_undo_send } returns kotlinx.coroutines.flow.MutableStateFlow(null)
        every { repository.optimistic_sends } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        every { repository.reaction_holds } returns
            ReactionHoldQueue(kotlinx.coroutines.CoroutineScope(dispatcher)) { null }
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse())
        val identity_pins = mockk<org.astermail.android.mail.ratchet.RatchetIdentityPinStore>(relaxed = true)
        every { identity_pins.unacknowledged_changes } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        vm = MailViewModel(
            context,
            repository,
            mockk(relaxed = true),
            folder_cache_store,
            identity_pins,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        ).also { tracked_models.add(it) }
    }

    @After
    fun teardown() {
        tracked_models.forEach(live_sync_hub::unregister)
        tracked_models.forEach { it.viewModelScope.cancel() }
        tracked_models.clear()
        io.mockk.unmockkStatic(android.util.Log::class)
        io.mockk.unmockkStatic(Dispatchers::class)
        Dispatchers.resetMain()
    }

    private fun row(index: Int) = InboxItem(
        id = "id_$index",
        thread_token = "thread_$index",
        thread_message_count = 1,
        sender_name = "Sender $index",
        sender_email = "sender$index@example.test",
        subject = "Subject $index",
        preview = "Preview $index",
        timestamp = "2026-11-%02dT10:00:00Z".format(30 - index),
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        category = "primary",
        raw_item = mockk(relaxed = true),
    )

    private val first_page = (1..3).map { row(it) }
    private val second_page = (4..6).map { row(it) }

    private fun kotlinx.coroutines.test.TestScope.load_two_pages() {
        coEvery { repository.fetch_inbox(any(), cursor = isNull(), any(), any(), include_envelope = any()) } returns
            Result.success(InboxPage(first_page, has_more = true, next_cursor = "page_2", total = 6))
        coEvery { repository.fetch_inbox(any(), cursor = eq("page_2"), any(), any(), include_envelope = any()) } returns
            Result.success(InboxPage(second_page, has_more = false, next_cursor = null, total = 6))
        vm.load_inbox()
        advanceUntilIdle()
        vm.load_more()
        advanceUntilIdle()
        assertEquals((1..6).map { "id_$it" }, vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `learning a sender from a move keeps every loaded row and the saved position`() = runTest {
        load_two_pages()
        vm.list_scroll_anchors[scope_key] = ListScrollAnchor("thread_5", 24)
        every { repository.set_custom_categories(any()) } returns false
        every { repository.set_learned_categories(any(), any()) } returns true

        vm.set_category_preferences(emptyList(), true, emptyList())
        advanceUntilIdle()

        assertEquals((1..6).map { "id_$it" }, vm.inbox_state.value.items.map { it.id })
        assertEquals(ListScrollAnchor("thread_5", 24), vm.list_scroll_anchors[scope_key])
    }

    @Test
    fun `changing category rules still starts the list over`() = runTest {
        load_two_pages()
        vm.list_scroll_anchors[scope_key] = ListScrollAnchor("thread_5", 24)
        every { repository.set_custom_categories(any()) } returns true
        every { repository.set_learned_categories(any(), any()) } returns false

        vm.set_category_preferences(emptyList(), true, emptyList())
        advanceUntilIdle()

        assertEquals((1..3).map { "id_$it" }, vm.inbox_state.value.items.map { it.id })
        assertNull(vm.list_scroll_anchors[scope_key])
    }
}
