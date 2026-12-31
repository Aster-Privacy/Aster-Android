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

package org.astermail.android.ui.compose

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.mail.ThreadMessageDecrypted
import org.astermail.android.mail.ThreadUiState
import org.astermail.android.ui.mail.MessageAttachment
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class forward_files_test {

    private fun message(files: Int): ThreadMessageDecrypted {
        val raw = mockk<ThreadMessageItem>(relaxed = true)
        every { raw.attachment_count } returns files
        every { raw.has_attachments } returns (files > 0)
        return ThreadMessageDecrypted(
            id = "m1",
            sender_name = "Friend",
            sender_email = "friend@example.com",
            to_label = "me",
            timestamp = "2026-12-01T10:00:00Z",
            body_text = "text",
            body_html = null,
            is_encrypted = true,
            is_read = true,
            raw_item = raw,
            has_attachments = files > 0,
        )
    }

    @Test
    fun a_forward_waits_while_its_files_are_being_listed() {
        val source = message(files = 2)
        assertEquals(
            forward_files_state.listing,
            forward_files_state_for(source, ThreadUiState(messages = listOf(source), attachments_loading = setOf("m1"))),
        )
        assertEquals(forward_files_state.listing, forward_files_state_for(null, ThreadUiState(is_loading = true)))
    }

    @Test
    fun a_forward_reports_files_that_could_not_be_listed() {
        val source = message(files = 2)
        assertEquals(
            forward_files_state.failed,
            forward_files_state_for(source, ThreadUiState(messages = listOf(source), attachments_failed = true)),
        )
        val plain = message(files = 0)
        assertEquals(
            forward_files_state.ready,
            forward_files_state_for(plain, ThreadUiState(messages = listOf(plain), attachments_failed = true)),
        )
    }

    @Test
    fun a_forward_is_ready_once_its_files_are_listed() {
        val source = message(files = 1)
        val listed = mapOf("m1" to listOf(MessageAttachment("a1", "notes.pdf", "application/pdf", 10)))
        assertEquals(
            forward_files_state.ready,
            forward_files_state_for(source, ThreadUiState(messages = listOf(source), attachments = listed)),
        )
    }

    @Test
    fun sending_waits_for_every_forwarded_file() = runTest {
        val pending = PendingImageInserts()
        val second = CompletableDeferred<Boolean>()
        val events = mutableListOf<String>()
        pending.start(this) {
            carry_forward_files(listOf("a", "b"), { true }) { name ->
                if (name == "b") second.await()
                events += name
                true
            } == null
        }
        pending.then(this) { events += "send" }
        runCurrent()
        assertEquals(listOf("a"), events)

        second.complete(true)
        runCurrent()
        assertEquals(listOf("a", "b", "send"), events)
    }

    @Test
    fun a_file_that_fails_stops_the_waiting_send_but_not_the_other_files() = runTest {
        val pending = PendingImageInserts()
        val carried = mutableListOf<String>()
        var sends = 0
        pending.start(this) {
            carry_forward_files(listOf("a", "b"), { true }) { name ->
                carried += name
                name != "a"
            } == null
        }
        pending.then(this) { sends += 1 }
        runCurrent()
        assertEquals(listOf("a", "b"), carried)
        assertEquals(0, sends)
    }

    @Test
    fun going_back_drops_the_waiting_send() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        var sends = 0
        pending.start(this) { loaded.await() }
        pending.then(this) { sends += 1 }
        pending.stop_waiting()
        loaded.complete(true)
        runCurrent()
        assertEquals(0, sends)
    }

    @Test
    fun leaving_a_forward_drops_the_waiting_send_and_the_remaining_files() = runTest {
        val pending = PendingImageInserts()
        val first = CompletableDeferred<Unit>()
        val carried = mutableListOf<String>()
        var current_run = 1
        var sends = 0
        pending.start(this) {
            carry_forward_files(listOf("a", "b"), { current_run == 1 }) { name ->
                carried += name
                first.await()
                true
            } == null
        }
        pending.then(this) { sends += 1 }
        runCurrent()

        pending.stop_waiting()
        current_run += 1
        first.complete(Unit)
        runCurrent()
        assertEquals(listOf("a"), carried)
        assertEquals(0, sends)

        pending.then(this) { sends += 1 }
        assertEquals(1, sends)
    }

    @Test
    fun files_that_are_no_longer_wanted_are_not_loaded() = runTest {
        val carried = mutableListOf<String>()
        val failed = carry_forward_files(listOf("a", "b"), { carried.isEmpty() }) { name ->
            carried += name
            true
        }
        assertEquals(null, failed)
        assertEquals(listOf("a"), carried)
    }
}
