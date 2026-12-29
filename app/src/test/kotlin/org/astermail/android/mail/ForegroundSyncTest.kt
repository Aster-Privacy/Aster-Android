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
class ForegroundSyncTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: MailRepository
    private lateinit var vm: MailViewModel
    private var clock = 1_000_000L
    private var foreground = true
    private var disk_rows: List<InboxItem> = emptyList()
    private val envelope_requests = mutableListOf<Boolean?>()
    private val new_mail = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    private var stored_layout: String? = null
    private var stored_categories: String? = null
    private var cache_clears = 0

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
        repository = mockk(relaxed = true)
        every { repository.is_conversation_grouping_enabled } returns true
        every { repository.visible_order } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        every { repository.session_locked() } returns false
        every { repository.durable_async<Any?>(any()) } answers {
            CompletableDeferred(kotlinx.coroutines.runBlocking { firstArg<suspend () -> Any?>().invoke() })
        }
        every { repository.send_result_events } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { repository.new_mail_events } returns new_mail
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
        vm = build_vm()
    }

    private val view_context = mockk<android.content.Context>(relaxed = true)

    private val built_models = mutableListOf<MailViewModel>()

    private fun build_vm(): MailViewModel {
        val context = view_context
        val folder_cache_store = mockk<FolderCacheStore>(relaxed = true)
        every { folder_cache_store.cached_stats(any()) } returns null
        coEvery { folder_cache_store.rows(any(), any(), any()) } answers { disk_rows }
        every { folder_cache_store.layout_signature() } answers { stored_layout }
        every { folder_cache_store.categories_signature() } answers { stored_categories }
        coEvery { folder_cache_store.clear_all() } coAnswers { cache_clears += 1 }
        val identity_pins = mockk<org.astermail.android.mail.ratchet.RatchetIdentityPinStore>(relaxed = true)
        every { identity_pins.unacknowledged_changes } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        val built = MailViewModel(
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
        built.override_clock_ms = { clock }
        built.foreground_check = { foreground }
        built_models += built
        return built
    }

    @After
    fun teardown() {
        built_models.forEach(live_sync_hub::unregister)
        built_models.forEach { it.viewModelScope.cancel() }
        built_models.clear()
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
        envelope_requests.clear()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), order = any(), include_spam = any(), include_trash = any(), include_envelope = captureNullable(envelope_requests)) } answers {
            val next = pages[calls.coerceAtMost(pages.size - 1)]
            calls += 1
            next()
        }
        return { calls }
    }

    private fun start_with_disk_rows(vararg ids: String) {
        live_sync_hub.unregister(vm)
        disk_rows = ids.map(::row)
        vm = build_vm()
    }

    @Test
    fun `cold start with rows on disk shows them and still fetches the list`() = runTest {
        start_with_disk_rows("a", "b")
        val calls = serve({ Result.success(page("new", "a", "b")) })
        runCurrent()
        assertEquals(listOf("a", "b"), vm.inbox_state.value.items.map { it.id })

        vm.load_inbox("inbox")
        runCurrent()

        assertEquals(1, calls())
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertFalse(vm.inbox_state.value.is_loading)
        assertTrue(vm.inbox_state.value.list_loaded_at > 0L)
    }

    @Test
    fun `cold start with rows on disk retries the list when the first fetch fails`() = runTest {
        start_with_disk_rows("a", "b")
        val calls = serve(
            { Result.failure(java.io.IOException("offline")) },
            { Result.success(page("new", "a", "b")) },
        )
        runCurrent()

        vm.load_inbox("inbox")
        runCurrent()
        assertEquals(1, calls())
        assertEquals(listOf("a", "b"), vm.inbox_state.value.items.map { it.id })

        clock += 3_000L
        advanceTimeBy(3_100L)
        runCurrent()

        assertEquals(2, calls())
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertTrue(vm.inbox_state.value.list_loaded_at > 0L)
    }

    @Test
    fun `cold start keeps retrying when the first sync started before the list call`() = runTest {
        start_with_disk_rows("a", "b")
        val calls = serve(
            { Result.failure(java.io.IOException("offline")) },
            { Result.success(page("new", "a", "b")) },
        )
        runCurrent()

        vm.set_page_size(25)
        vm.load_inbox("inbox")
        runCurrent()
        assertEquals(1, calls())

        clock += 3_000L
        advanceTimeBy(3_100L)
        runCurrent()

        assertEquals(2, calls())
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `a synced cold start list does not retry`() = runTest {
        start_with_disk_rows("a")
        val calls = serve({ Result.success(page("new", "a")) })
        runCurrent()
        vm.load_inbox("inbox")
        runCurrent()

        clock += 60_000L
        advanceTimeBy(60_000L)
        runCurrent()

        assertEquals(1, calls())
    }

    @Test
    fun `a second load of a synced list does not fetch again`() = runTest {
        start_with_disk_rows("a")
        val calls = serve({ Result.success(page("new", "a")) })
        runCurrent()
        vm.load_inbox("inbox")
        advanceUntilIdle()
        vm.load_inbox("inbox")
        advanceUntilIdle()

        assertEquals(1, calls())
    }

    @Test
    fun `pull to refresh of a shown list asks for the list without envelopes`() = runTest {
        serve({ Result.success(page("a", "b")) }, { Result.success(page("new", "a", "b")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()
        assertEquals(listOf<Boolean?>(null), envelope_requests.toList())

        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf<Boolean?>(null, false), envelope_requests.toList())
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertFalse(vm.inbox_state.value.is_refreshing)
    }

    @Test
    fun `cold start revalidation of disk rows asks for the list without envelopes`() = runTest {
        start_with_disk_rows("a", "b")
        serve({ Result.success(page("new", "a", "b")) })
        runCurrent()
        vm.load_inbox("inbox")
        advanceUntilIdle()

        assertEquals(listOf<Boolean?>(false), envelope_requests.toList())
    }

    @Test
    fun `envelopes are skipped only when the shown list has readable rows`() {
        assertEquals(null, list_refresh_include_envelope(emptyList()))
        assertEquals(false, list_refresh_include_envelope(listOf(row("a"))))
        val loading = row("b").copy(is_envelope_missing = true, is_decrypt_pending = true)
        assertEquals(null, list_refresh_include_envelope(listOf(loading)))
    }

    @Test
    fun `first sync is due only for a shown list that never loaded and has nothing running`() {
        assertTrue(shown_list_needs_first_sync(0L, is_refreshing = false, load_active = false, revalidate_active = false))
        assertFalse(shown_list_needs_first_sync(5L, is_refreshing = false, load_active = false, revalidate_active = false))
        assertFalse(shown_list_needs_first_sync(0L, is_refreshing = true, load_active = false, revalidate_active = false))
        assertFalse(shown_list_needs_first_sync(0L, is_refreshing = false, load_active = true, revalidate_active = false))
        assertFalse(shown_list_needs_first_sync(0L, is_refreshing = false, load_active = false, revalidate_active = true))
    }

    @Test
    fun `returning after hours replaces a list load that stalled before the app left`() = runTest {
        val stalled = CompletableDeferred<Result<InboxPage>>()
        var calls = 0
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), include_envelope = any()) } coAnswers {
            calls += 1
            if (calls == 1) stalled.await() else Result.success(page("new", "a", "b"))
        }
        vm.load_inbox("inbox")
        runCurrent()
        assertTrue(vm.inbox_state.value.is_loading)

        vm.on_process_background()
        clock += 3 * 60 * 60_000L
        vm.on_process_foreground()
        runCurrent()

        assertEquals(2, calls)
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertFalse(vm.inbox_state.value.is_loading)
    }

    @Test
    fun `returning after hours puts new mail on top without a spinner`() = runTest {
        val calls = serve(
            { Result.success(page("a", "b")) },
            { Result.success(page("new", "a", "b")) },
        )
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 3 * 60 * 60_000L
        vm.on_process_foreground()
        assertFalse(vm.inbox_state.value.is_loading)
        assertFalse(vm.inbox_state.value.is_refreshing)
        assertEquals(listOf("a", "b"), vm.inbox_state.value.items.map { it.id })
        runCurrent()

        assertEquals(2, calls())
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertFalse(vm.inbox_state.value.is_refreshing)
    }

    @Test
    fun `a refresh that fails while the network wakes is retried`() = runTest {
        val calls = serve(
            { Result.success(page("a")) },
            { Result.failure(java.io.IOException("offline")) },
            { Result.success(page("new", "a")) },
        )
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 3 * 60 * 60_000L
        vm.on_process_foreground()
        runCurrent()
        assertEquals(2, calls())
        assertEquals(listOf("a"), vm.inbox_state.value.items.map { it.id })

        clock += 3_000L
        advanceTimeBy(3_100L)
        runCurrent()
        assertEquals(3, calls())
        assertEquals(listOf("new", "a"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `network coming back refreshes the open folder at most once per 30 seconds`() = runTest {
        val calls = serve(
            { Result.success(page("a")) },
            { Result.success(page("new", "a")) },
            { Result.success(page("newer", "new", "a")) },
        )
        vm.load_inbox("inbox")
        advanceUntilIdle()
        assertEquals(1, calls())

        clock += 10_000L
        vm.on_network_regained()
        advanceUntilIdle()
        assertEquals(1, calls())

        clock += 30_000L
        vm.on_network_regained()
        advanceUntilIdle()
        assertEquals(2, calls())
        assertEquals("new", vm.inbox_state.value.items.first().id)

        clock += 5_000L
        vm.on_network_regained()
        advanceUntilIdle()
        assertEquals(2, calls())

        clock += 30_000L
        vm.on_network_regained()
        advanceUntilIdle()
        assertEquals(3, calls())
        assertEquals("newer", vm.inbox_state.value.items.first().id)
    }

    @Test
    fun `network coming back while the app is in the background waits for the return`() = runTest {
        val calls = serve({ Result.success(page("a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        foreground = false
        clock += 10 * 60_000L
        vm.on_network_regained()
        advanceUntilIdle()

        assertEquals(1, calls())
    }

    @Test
    fun `a short switch right after a sync does not fetch again`() = runTest {
        val calls = serve({ Result.success(page("a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 8_000L
        vm.on_process_foreground()
        advanceUntilIdle()

        assertEquals(1, calls())
    }

    @Test
    fun `a return to a list older than 30 seconds fetches it once even when the counts match`() = runTest {
        val calls = serve({ Result.success(page("a")) }, { Result.success(page("new")) })
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(inbox = 1, unread = 1))
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        vm.on_process_background()
        clock += 5 * 60_000L
        vm.on_process_foreground()
        assertFalse(vm.inbox_state.value.is_loading)
        assertFalse(vm.inbox_state.value.is_refreshing)
        assertEquals(listOf("a"), vm.inbox_state.value.items.map { it.id })
        vm.refresh_on_resume("inbox")
        vm.refresh_after_background()
        vm.on_live_sync_event(LiveSyncEvent.connected)
        advanceUntilIdle()

        assertEquals(2, calls())
        assertEquals("new", vm.inbox_state.value.items.first().id)
    }

    @Test
    fun `a glance at another app fetches a list that was already older than 30 seconds`() = runTest {
        val calls = serve({ Result.success(page("a")) }, { Result.success(page("new", "a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        clock += 5 * 60_000L
        vm.on_process_background()
        clock += 8_000L
        vm.on_process_foreground()
        vm.refresh_on_resume("inbox")
        vm.refresh_after_background()
        advanceUntilIdle()

        assertEquals(2, calls())
        assertEquals("new", vm.inbox_state.value.items.first().id)
    }

    @Test
    fun `a return behind the app lock waits for the unlock to fetch the list`() = runTest {
        val calls = serve({ Result.success(page("a")) }, { Result.success(page("new", "a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 5 * 60_000L
        every { repository.session_locked() } returns true
        vm.on_process_foreground()
        vm.refresh_on_resume("inbox")
        vm.refresh_after_background()
        advanceUntilIdle()
        assertEquals(1, calls())

        every { repository.session_locked() } returns false
        vm.on_live_sync_event(LiveSyncEvent.connected)
        advanceUntilIdle()
        assertEquals(2, calls())
        assertEquals("new", vm.inbox_state.value.items.first().id)

        clock += 60_000L
        vm.on_live_sync_event(LiveSyncEvent.connected)
        advanceUntilIdle()
        assertEquals(2, calls())
    }

    @Test
    fun `time spent on the lock screen counts toward the check after unlocking`() = runTest {
        val calls = serve({ Result.success(page("a")) }, { Result.success(page("new", "a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 20_000L
        every { repository.session_locked() } returns true
        vm.on_process_foreground()
        advanceUntilIdle()
        clock += 10 * 60_000L
        every { repository.session_locked() } returns false
        vm.on_live_sync_event(LiveSyncEvent.connected)
        advanceUntilIdle()

        assertEquals(2, calls())
    }

    @Test
    fun `a failed check after unlocking is tried again`() = runTest {
        val calls = serve(
            { Result.success(page("a")) },
            { Result.failure(java.io.IOException("offline")) },
            { Result.success(page("new", "a")) },
        )
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 5 * 60_000L
        every { repository.session_locked() } returns true
        vm.on_process_foreground()
        advanceUntilIdle()
        every { repository.session_locked() } returns false
        vm.on_live_sync_event(LiveSyncEvent.connected)
        advanceUntilIdle()

        assertEquals(3, calls())
        assertEquals("new", vm.inbox_state.value.items.first().id)
    }

    @Test
    fun `a dropped connection does not fetch the list each time it comes back`() = runTest {
        val calls = serve({ Result.success(page("a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        repeat(5) {
            clock += 60_000L
            vm.on_live_sync_event(LiveSyncEvent.connected)
            advanceUntilIdle()
        }

        assertEquals(1, calls())
    }

    @Test
    fun `a glance at another app leaves a long scrolled list alone`() = runTest {
        val ids = Array(301) { "row_$it" }
        val calls = serve({ Result.success(page(*ids)) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        clock += 60_000L
        vm.on_process_background()
        clock += 8_000L
        vm.on_process_foreground()
        vm.refresh_on_resume("inbox")
        vm.refresh_after_background()
        advanceUntilIdle()

        assertEquals(1, calls())
        assertEquals(301, vm.inbox_state.value.items.size)
    }

    @Test
    fun `a failed pull to refresh after a return does not leave the count refreshing`() = runTest {
        serve({ Result.success(page("a")) }, { Result.failure(java.io.IOException("offline")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        clock += 5 * 60_000L
        vm.on_process_foreground()
        assertTrue(list_count_refreshing(vm.inbox_state.value))
        vm.refresh()
        runCurrent()

        assertFalse(vm.inbox_state.value.is_refreshing)
        assertFalse(list_count_refreshing(vm.inbox_state.value))
    }

    @Test
    fun `mail announced while away is fetched on return right after a sync`() = runTest {
        val calls = serve({ Result.success(page("a")) }, { Result.success(page("new", "a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()

        vm.on_process_background()
        foreground = false
        clock += 8_000L
        new_mail.emit(Unit)
        advanceUntilIdle()
        assertEquals(1, calls())

        foreground = true
        vm.on_process_foreground()
        advanceUntilIdle()

        assertEquals(2, calls())
        assertEquals("new", vm.inbox_state.value.items.first().id)
    }

    @Test
    fun `changed counts on return fetch the list once`() = runTest {
        val calls = serve({ Result.success(page("a", "b")) }, { Result.success(page("b")) })
        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(inbox = 2, unread = 2))
        vm.load_inbox("inbox")
        vm.load_stats(force = true)
        advanceUntilIdle()

        coEvery { repository.get_stats() } returns Result.success(MailUserStatsResponse(inbox = 1, unread = 1))
        vm.on_process_background()
        clock += 10 * 60_000L
        vm.on_process_foreground()
        advanceUntilIdle()

        assertEquals(2, calls())
        assertEquals(listOf("b"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `cold start with saved sorting and categories keeps the cached list in place`() = runTest {
        var fingerprint = 1
        var rules_known = false
        every { repository.custom_categories_fingerprint } answers { fingerprint }
        every { repository.ensure_custom_categories_loaded() } answers {
            rules_known = true
            fingerprint = 9
        }
        every { repository.set_custom_categories(any()) } answers {
            val changed = !rules_known
            rules_known = true
            fingerprint = 9
            changed
        }
        stored_layout = folder_cache_layout_signature(grouping = true, list_order = "asc", custom_categories = 9)
        stored_categories = "9"
        start_with_disk_rows("a", "b")
        val calls = serve({ Result.success(page("a", "b", "new")) })
        val shown = mutableListOf<InboxUiState>()
        backgroundScope.launch { vm.inbox_state.collect { shown += it } }
        runCurrent()

        vm.load_inbox("inbox")
        runCurrent()
        vm.set_custom_categories(emptyList())
        vm.set_list_order("asc")
        advanceUntilIdle()

        val first = shown.indexOfFirst { it.items.isNotEmpty() }
        assertTrue(shown.drop(first).all { state -> state.items.map { it.id }.containsAll(listOf("a", "b")) })
        assertFalse(shown.any { it.is_refreshing })
        assertEquals(0, cache_clears)
        assertEquals(1, calls())
    }

    @Test
    fun `changed categories at cold start refresh the cached list without a spinner`() = runTest {
        every { repository.custom_categories_fingerprint } returns 9
        every { repository.set_custom_categories(any()) } returns true
        stored_categories = "5"
        start_with_disk_rows("a", "b")
        serve({ Result.success(page("new", "a", "b")) })
        runCurrent()
        val shown = mutableListOf<InboxUiState>()
        backgroundScope.launch { vm.inbox_state.collect { shown += it } }
        runCurrent()

        vm.set_custom_categories(emptyList())
        advanceUntilIdle()

        assertFalse(shown.any { it.is_refreshing || it.items.isEmpty() })
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `switching to a folder saved on disk keeps its rows while it syncs`() = runTest {
        serve({ Result.success(page("a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()
        disk_rows = listOf(row("a"), row("b"))
        val pending = CompletableDeferred<Result<InboxPage>>()
        coEvery { repository.fetch_inbox(any(), any(), any(), any(), order = any(), include_spam = any(), include_trash = any(), include_envelope = any()) } coAnswers { pending.await() }

        vm.load_inbox("all")
        runCurrent()
        assertEquals(listOf("a", "b"), vm.inbox_state.value.items.map { it.id })
        assertFalse(vm.inbox_state.value.initial)

        pending.complete(Result.success(page("new", "a", "b")))
        advanceUntilIdle()
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
    }

    @Test
    fun `new mail from a quiet sync appears readable instead of as a placeholder`() = runTest {
        start_with_disk_rows("a")
        val unread_body = row("new").copy(sender_name = "Placeholder", is_envelope_missing = true, is_decrypt_pending = true)
        serve({ Result.success(InboxPage(listOf(unread_body, row("a")), false, null, 2)) })
        coEvery { repository.refill_missing_envelopes(any(), any()) } coAnswers {
            kotlinx.coroutines.delay(400L)
            mapOf("new" to row("new"))
        }
        val shown = mutableListOf<InboxUiState>()
        backgroundScope.launch { vm.inbox_state.collect { shown += it } }
        runCurrent()
        vm.load_inbox("inbox")
        advanceUntilIdle()

        assertEquals(listOf("new", "a"), vm.inbox_state.value.items.map { it.id })
        assertFalse(shown.any { state -> state.items.any { it.sender_name == "Placeholder" } })
    }

    @Test
    fun `new mail is shown before older rows finish checking and the check skips envelopes`() = runTest {
        start_with_disk_rows("a", "b")
        val second = CompletableDeferred<Result<InboxPage>>()
        var calls = 0
        envelope_requests.clear()
        coEvery {
            repository.fetch_inbox(any(), any(), any(), any(), order = any(), include_spam = any(), include_trash = any(), include_envelope = captureNullable(envelope_requests))
        } coAnswers {
            calls += 1
            if (calls == 1) Result.success(InboxPage(listOf(row("new"), row("a")), true, "next", 3)) else second.await()
        }
        runCurrent()
        vm.load_inbox("inbox")
        runCurrent()

        assertEquals(2, calls)
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })

        second.complete(Result.success(page("b")))
        advanceUntilIdle()
        assertEquals(listOf("new", "a", "b"), vm.inbox_state.value.items.map { it.id })
        assertEquals(listOf<Boolean?>(false, false), envelope_requests.toList())
    }

    @Test
    fun `an opened message is readable before the rest of its thread arrives`() = runTest {
        serve({ Result.success(page("a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()
        val rest = CompletableDeferred<Result<List<ThreadMessageDecrypted>>>()
        coEvery { repository.fetch_thread(any(), any(), any()) } coAnswers { rest.await() }
        coEvery { repository.fetch_single_message("a") } returns Result.success(row("a"))
        coEvery { repository.decrypt_single_thread_message(any()) } returns opened_message("a")

        vm.load_thread("a")
        runCurrent()

        assertEquals("Body a", vm.thread_state.value.messages.single().body_text)
        assertTrue(vm.thread_state.value.is_partial)

        rest.complete(Result.success(listOf(opened_message("a"))))
        advanceUntilIdle()
        assertEquals(listOf("a"), vm.thread_state.value.messages.map { it.id })
        assertFalse(vm.thread_state.value.is_loading)
    }

    private fun tap_notification(vararg results: () -> Result<InboxItem>): () -> Int {
        var fetches = 0
        coEvery { repository.fetch_single_message("tapped") } answers {
            results[fetches.coerceAtMost(results.lastIndex)]().also { fetches += 1 }
        }
        coEvery { repository.decrypt_single_thread_message(any()) } returns opened_message("tapped")
        coEvery { repository.fetch_thread(any(), any(), any()) } returns
            Result.success(listOf(opened_message("tapped")))
        org.astermail.android.notifications.notification_open_marker.note("tapped")
        vm.load_thread("tapped")
        return { fetches }
    }

    private val not_found = Result.failure<InboxItem>(org.astermail.android.api.ApiError.NotFoundError)

    @Test
    fun `a tapped notification syncs and retries once before it reports missing mail`() = runTest {
        val lists = serve({ Result.success(page("a")) })
        vm.load_inbox("inbox")
        advanceUntilIdle()
        val lists_before = lists()

        val fetches = tap_notification({ not_found }, { Result.success(row("tapped")) })
        advanceUntilIdle()

        assertEquals(2, fetches())
        assertEquals(lists_before + 1, lists())
        assertEquals(null, vm.thread_state.value.error)
        assertEquals("Body tapped", vm.thread_state.value.messages.single().body_text)
    }

    @Test
    fun `a tapped notification retries missing mail only once`() = runTest {
        serve({ Result.success(page("a")) })

        val fetches = tap_notification({ not_found })
        advanceUntilIdle()

        assertEquals(2, fetches())
        io.mockk.verify { view_context.getString(org.astermail.android.R.string.message_replaced_or_deleted) }
    }

    @Test
    fun `a failed retry after a notification tap is not reported as deleted mail`() = runTest {
        serve({ Result.success(page("a")) })

        val fetches = tap_notification({ not_found }, { Result.failure(java.io.IOException("offline")) })
        advanceUntilIdle()

        assertEquals(2, fetches())
        io.mockk.verify(exactly = 0) {
            view_context.getString(org.astermail.android.R.string.message_replaced_or_deleted)
        }
    }

    @Test
    fun `a tapped notification for mail in a locked folder shows nothing`() = runTest {
        val store = org.astermail.android.folders.folder_lock_store
        store.reset()
        store.set_folders(
            listOf(
                org.astermail.android.api.labels.LabelItem(
                    id = "label_protected",
                    label_token = "token_protected",
                    encrypted_name = "Private",
                    is_password_protected = true,
                    password_set = true,
                ),
            ),
        )
        try {
            var closed = 0
            val collector = launch { vm.thread_locked_away.collect { closed += 1 } }
            runCurrent()

            tap_notification({ Result.success(row("tapped").copy(labels = listOf("token_protected"))) })
            advanceUntilIdle()

            assertEquals(1, closed)
            assertEquals(null, vm.thread_state.value.item)
            assertTrue(vm.thread_state.value.messages.isEmpty())
            collector.cancel()
        } finally {
            store.reset()
        }
    }

    private fun opened_message(id: String) = ThreadMessageDecrypted(
        id = id,
        sender_name = "Sender $id",
        sender_email = "$id@example.com",
        to_label = "me",
        timestamp = "2026-04-26T10:00:00Z",
        body_text = "Body $id",
        body_html = "<p>Body $id</p>",
        is_encrypted = true,
        is_read = true,
        raw_item = mockk(relaxed = true),
    )

    @Test
    fun `returning to an open message merges the thread without reloading its body`() = runTest {
        serve({ Result.success(page("a")) }, { Result.success(page("new", "a")) })
        var thread_fetches = 0
        coEvery { repository.fetch_thread("thread_a") } answers {
            thread_fetches += 1
            Result.success(listOf(opened_message("a")))
        }
        coEvery { repository.decrypt_single_thread_message(any()) } returns opened_message("a")
        vm.load_inbox("inbox")
        advanceUntilIdle()
        vm.load_thread("a")
        advanceUntilIdle()
        val shown = vm.thread_state.value.messages
        val fetches_before = thread_fetches
        assertEquals(listOf("a"), shown.map { it.id })

        val seen_blank = mutableListOf<Boolean>()
        val watcher = backgroundScope.launch {
            vm.thread_state.collect { seen_blank += it.is_loading || it.messages.isEmpty() }
        }
        runCurrent()

        vm.on_process_background()
        clock += 60_000L
        vm.on_process_foreground()
        advanceUntilIdle()
        watcher.cancel()

        assertTrue(thread_fetches > fetches_before)
        assertFalse(seen_blank.any { it })
        assertEquals(listOf("a"), vm.thread_state.value.messages.map { it.id })
    }

    @Test
    fun `resume merges a grouped thread and keeps a readable single message`() {
        val readable = listOf(opened_message("a"))
        val pending = listOf(opened_message("a").copy(body_text = "", body_html = null, is_body_pending = true))
        assertEquals(resume_thread_action.merge, resume_thread_action_for(false, readable, can_merge = true))
        assertEquals(resume_thread_action.keep, resume_thread_action_for(false, readable, can_merge = false))
        assertEquals(resume_thread_action.reload, resume_thread_action_for(false, pending, can_merge = false))
        assertEquals(resume_thread_action.keep, resume_thread_action_for(true, pending, can_merge = true))
    }

    @Test
    fun `wake sync waits 30 seconds after the last list load`() {
        assertTrue(wake_sync_due(list_loaded_at = 0L, last_wake_at = 0L, now = 100_000L))
        assertFalse(wake_sync_due(list_loaded_at = 90_000L, last_wake_at = 0L, now = 100_000L))
        assertTrue(wake_sync_due(list_loaded_at = 60_000L, last_wake_at = 0L, now = 100_000L))
        assertFalse(wake_sync_due(list_loaded_at = 60_000L, last_wake_at = 98_000L, now = 100_000L))
    }
}
