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
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.mail.MailUserStatsResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InboxCountFollowTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: MailRepository
    private lateinit var vm: MailViewModel
    private var clock = 1_000_000L
    private var foreground = true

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
        val context = mockk<android.content.Context>(relaxed = true)
        repository = mockk(relaxed = true)
        every { repository.is_conversation_grouping_enabled } returns true
        every { repository.visible_order } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        every { repository.session_locked() } returns false
        every { repository.durable_async<Any?>(any()) } answers {
            CompletableDeferred(kotlinx.coroutines.runBlocking { firstArg<suspend () -> Any?>().invoke() })
        }
        every { repository.send_result_events } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.new_mail_events } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.pending_undo_send } returns kotlinx.coroutines.flow.MutableStateFlow(null)
        every { repository.optimistic_sends } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        every { repository.reaction_holds } returns
            ReactionHoldQueue(kotlinx.coroutines.CoroutineScope(dispatcher)) { null }
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse())
        coEvery { repository.fetch_attachment_metas_for_messages(any()) } returns Result.success(emptyMap())
        coEvery { repository.fetch_raw_attachment_metas(any()) } returns Result.success(emptyMap())
        coEvery { repository.decrypt_attachment_metas(any(), any()) } returns emptyMap()
        every { repository.cached_attachment_metas(any()) } returns emptyMap()
        every { repository.local_attachment_metas(any()) } returns emptyMap()
        coEvery { repository.fetch_attachments_for_message(any()) } returns Result.success(emptyList())
        val folder_cache_store = mockk<FolderCacheStore>(relaxed = true)
        every { folder_cache_store.cached_stats(any()) } returns null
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
        )
        vm.override_clock_ms = { clock }
        vm.foreground_check = { foreground }
    }

    @After
    fun teardown() {
        live_sync_hub.unregister(vm)
        vm.viewModelScope.cancel()
        io.mockk.unmockkStatic(android.util.Log::class)
        io.mockk.unmockkStatic(Dispatchers::class)
        Dispatchers.resetMain()
    }

    private fun row(id: String) = InboxItem(
        id = id,
        thread_token = "thread_$id",
        thread_message_count = 1,
        sender_name = "Sender $id",
        sender_email = "$id@example.com",
        subject = "Subject $id",
        preview = "Preview $id",
        timestamp = when (id) {
            "newer" -> "2026-04-26T12:00:00Z"
            "new" -> "2026-04-26T11:00:00Z"
            "a" -> "2026-04-26T10:00:00Z"
            else -> "2026-04-26T09:00:00Z"
        },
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

    private fun page(vararg ids: String) = InboxPage(ids.map(::row), false, null, ids.size)

    private fun serve(vararg pages: () -> Result<InboxPage>): () -> Int {
        var calls = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } answers {
            val next = pages[calls.coerceAtMost(pages.size - 1)]
            calls += 1
            next()
        }
        return { calls }
    }

    private fun stats(inbox: Int, unread: Int) = MailUserStatsResponse(inbox = inbox, unread = unread)

    @Test
    fun `a higher inbox count from the server brings the new mail into the open list`() = runTest {
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 2, unread = 1))
        val calls = serve(
            { Result.success(page("a", "b")) },
            { Result.success(page("new", "a", "b")) },
        )
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()
        assertEquals(1, calls())
        assertEquals(listOf("a", "b"), vm.inbox_state.value.items.map { it.id })

        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 3, unread = 2))
        vm.load_stats(force = true)
        advanceUntilIdle()

        assertEquals(2, calls())
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertEquals(2, vm.inbox_state.value.stats?.unread)
    }

    @Test
    fun `an unchanged inbox count does not refetch the list`() = runTest {
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 2, unread = 1))
        val calls = serve({ Result.success(page("a", "b")) })
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()
        assertEquals(1, calls())

        vm.load_stats(force = true)
        advanceUntilIdle()
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 1, unread = 0))
        vm.load_stats(force = true)
        advanceUntilIdle()

        assertEquals(1, calls())
    }

    @Test
    fun `a higher inbox count while the app is in the background waits for the return`() = runTest {
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 2, unread = 1))
        val calls = serve(
            { Result.success(page("a", "b")) },
            { Result.success(page("new", "a", "b")) },
        )
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        foreground = false
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 3, unread = 2))
        vm.load_stats(force = true)
        advanceUntilIdle()

        assertEquals(1, calls())
        assertEquals(listOf("a", "b"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `a locked session does not refetch the list when the count grows`() = runTest {
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 2, unread = 1))
        val calls = serve({ Result.success(page("a", "b")) })
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        every { repository.session_locked() } returns true
        coEvery { repository.get_stats() } returns Result.success(stats(inbox = 3, unread = 2))
        vm.load_stats(force = true)
        advanceUntilIdle()

        assertEquals(1, calls())
    }

    @Test
    fun `inbox count growth needs a prior server reading`() {
        assertFalse(inbox_count_grew(null, InboxCountSignal(inbox = 5, unread = 5)))
        assertTrue(inbox_count_grew(InboxCountSignal(2, 1), InboxCountSignal(3, 1)))
        assertTrue(inbox_count_grew(InboxCountSignal(2, 1), InboxCountSignal(2, 2)))
        assertFalse(inbox_count_grew(InboxCountSignal(2, 1), InboxCountSignal(2, 1)))
        assertFalse(inbox_count_grew(InboxCountSignal(3, 2), InboxCountSignal(2, 1)))
    }
}
