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
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailUserStatsResponse
import org.astermail.android.api.mail.ThreadMessageItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CopiedCodeReadTest {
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

    private fun row(id: String, is_read: Boolean = false, unread: Int = 1) = InboxItem(
        id = id,
        thread_token = "conversation",
        thread_message_count = 2,
        sender_name = "Service",
        sender_email = "no-reply@service.example",
        subject = "Your sign-in code",
        preview = "",
        timestamp = "2026-04-26T10:00:00Z",
        is_read = is_read,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = id, item_type = "received", thread_unread_count = unread),
    )

    private fun message(id: String, is_read: Boolean) = ThreadMessageDecrypted(
        id = id,
        sender_name = "Service",
        sender_email = "no-reply@service.example",
        to_label = "me",
        timestamp = "2026-04-26T10:00:00Z",
        body_text = "Use 482913 to finish signing in.",
        body_html = null,
        is_encrypted = true,
        is_read = is_read,
        raw_item = ThreadMessageItem(id = id, item_type = "received"),
    )

    private fun kotlinx.coroutines.test.TestScope.open(
        row: InboxItem,
        vararg messages: ThreadMessageDecrypted,
    ) {
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(inbox = 1, unread = 1))
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } returns
            Result.success(InboxPage(listOf(row), false, null, 1))
        coEvery { repository.fetch_single_message(row.id) } returns Result.success(row)
        coEvery { repository.resolve_missing_envelope(any()) } answers { firstArg() }
        coEvery { repository.decrypt_single_thread_message(any()) } answers {
            messages.first { it.id == firstArg<ThreadMessageItem>().id }
        }
        coEvery { repository.fetch_thread(any(), any(), any()) } returns Result.success(messages.toList())
        coEvery { repository.mark_read(any(), any(), any()) } returns Result.success(Unit)
        coEvery { repository.mark_thread_message_read(any(), any()) } returns Result.success(Unit)
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()
        vm.load_thread(row.id)
        vm.on_user_opened_mail(row.id, "never")
        advanceUntilIdle()
        assertEquals(messages.map { it.id to it.is_read }, shown())
    }

    private fun shown() = vm.thread_state.value.messages.map { it.id to it.is_read }

    private fun row_is_read() = vm.inbox_state.value.items.single().is_read

    private fun unread() = vm.inbox_state.value.stats?.unread

    private fun verify_no_writes() {
        coVerify(exactly = 0) { repository.mark_read(any(), any(), any()) }
        coVerify(exactly = 0) { repository.mark_thread_message_read(any(), any()) }
        coVerify(exactly = 0) { repository.mark_thread_read_all(any()) }
        coVerify(exactly = 0) { repository.mark_read_bulk(any()) }
    }

    @Test
    fun `copying marks the message read even when opening never does`() = runTest {
        open(row("a"), message("a", false))

        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.mark_read("a", true, any()) }
        assertEquals(listOf("a" to true), shown())
        assertTrue(row_is_read())
        assertEquals(0, unread())
    }

    @Test
    fun `an already read message sends nothing`() = runTest {
        open(row("a", is_read = true, unread = 0), message("a", true))

        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        verify_no_writes()
        assertEquals(1, unread())
    }

    @Test
    fun `a second copy sends nothing more`() = runTest {
        open(row("a"), message("a", false))

        vm.mark_copied_code_read("a")
        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.mark_read("a", true, any()) }
        assertEquals(0, unread())
    }

    @Test
    fun `other unread messages keep the conversation unread`() = runTest {
        open(row("a", unread = 2), message("b", false), message("a", false))

        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.mark_thread_message_read(match { it.id == "a" }, true) }
        coVerify(exactly = 0) { repository.mark_read(any(), any(), any()) }
        coVerify(exactly = 0) { repository.mark_thread_read_all(any()) }
        assertEquals(listOf("b" to false, "a" to true), shown())
        assertFalse(row_is_read())
        assertEquals(1, unread())
    }

    @Test
    fun `a failed save of one message in a conversation leaves it unread`() = runTest {
        open(row("a", unread = 2), message("b", false), message("a", false))
        coEvery { repository.mark_thread_message_read(any(), any()) } returns
            Result.failure(IllegalStateException("refused"))

        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        assertEquals(listOf("b" to false, "a" to false), shown())
        assertFalse(row_is_read())
        assertEquals(1, unread())
    }

    @Test
    fun `the last unread message of a conversation clears its row`() = runTest {
        open(row("a"), message("b", false), message("a", true))

        vm.mark_copied_code_read("b")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.mark_read("b", true, any()) }
        assertEquals(listOf("b" to true, "a" to true), shown())
        assertTrue(row_is_read())
        assertEquals(0, unread())
    }

    @Test
    fun `a failed save restores the row and the count`() = runTest {
        open(row("a"), message("b", false), message("a", true))
        coEvery { repository.mark_read(any(), any(), any()) } returns
            Result.failure(IllegalStateException("refused"))

        vm.mark_copied_code_read("b")
        advanceUntilIdle()

        assertEquals("b" to false, shown().first())
        assertFalse(row_is_read())
        assertEquals(1, unread())
    }

    @Test
    fun `messages that are not loaded yet keep the row unread`() {
        val state = ThreadUiState(
            messages = listOf(message("a", false)),
            item = row("a", unread = 2),
            has_more_messages = true,
        )

        assertTrue(has_other_unread(state, "a"))
        assertFalse(
            has_other_unread(
                state.copy(has_more_messages = false, messages = listOf(message("a", false), message("b", true))),
                "a",
            ),
        )
    }

    @Test
    fun `a conversation that failed to load offline keeps its row unread`() = runTest {
        open(row("a", unread = 2), message("a", false))

        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.mark_thread_message_read(match { it.id == "a" }, true) }
        coVerify(exactly = 0) { repository.mark_read(any(), any(), any()) }
        assertEquals(listOf("a" to true), shown())
        assertFalse(row_is_read())
        assertEquals(1, unread())
    }

    @Test
    fun `a failed load is unknown unless the row says otherwise`() {
        val state = ThreadUiState(
            messages = listOf(message("a", false)),
            item = row("a").copy(thread_message_count = 1, raw_item = MailItem(id = "a", item_type = "received")),
            error = "offline",
        )
        val conversation = row("a").copy(raw_item = MailItem(id = "a", item_type = "received"))

        assertTrue(has_other_unread(state, "a"))
        assertTrue(has_other_unread(state, "a", conversation))
        assertFalse(has_other_unread(state, "a", conversation.copy(thread_message_count = 1)))
    }

    @Test
    fun `a single message still clears its row and the count`() = runTest {
        open(row("a").copy(thread_message_count = 1), message("a", false))

        vm.mark_copied_code_read("a")
        advanceUntilIdle()

        assertTrue(row_is_read())
        assertEquals(0, unread())
    }
}
