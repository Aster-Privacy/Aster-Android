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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.ThreadMessageItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadProgressiveDecryptTest {

    private data class Sealed(val id: String, val has_envelope: Boolean = true)

    private data class Opened(val id: String, val readable: Boolean = true)

    private val thread = (1..12).map { Sealed("m%02d".format(it)) }

    @Test
    fun every_other_message_shows_before_the_slow_one_finishes() = runTest {
        val slow = CompletableDeferred<Opened>()
        val partials = mutableListOf<ThreadDecryptProgress<Opened>>()

        val result = async {
            decrypt_thread_progressively(
                messages = thread,
                needs_refill = { !it.has_envelope },
                refill = { it },
                decrypt = { msg -> if (msg.id == "m01") slow.await() else Opened(msg.id) },
                shows_early = { it.readable },
                on_partial = { partials.add(it) },
            )
        }
        advanceTimeBy(THREAD_PARTIAL_REPORT_MS)
        runCurrent()

        assertFalse(result.isCompleted)
        val latest = partials.last()
        assertEquals(thread.drop(1).map { it.id }, latest.messages.map { it.id })
        assertEquals(1, latest.pending)

        slow.complete(Opened("m01"))
        assertEquals(thread.map { it.id }, result.await().map { it.id })
    }

    @Test
    fun a_missing_envelope_does_not_hold_back_the_others() = runTest {
        val refilled = CompletableDeferred<List<Sealed>>()
        val gapped = thread.map { if (it.id == "m03") it.copy(has_envelope = false) else it }
        val partials = mutableListOf<ThreadDecryptProgress<Opened>>()

        val result = async {
            decrypt_thread_progressively(
                messages = gapped,
                needs_refill = { !it.has_envelope },
                refill = { refilled.await() },
                decrypt = { msg -> Opened(msg.id) },
                shows_early = { it.readable },
                on_partial = { partials.add(it) },
            )
        }
        advanceTimeBy(THREAD_PARTIAL_REPORT_MS)
        runCurrent()

        assertEquals(11, partials.last().messages.size)
        assertFalse("m03" in partials.last().messages.map { it.id })

        refilled.complete(listOf(Sealed("m03")))
        assertEquals(thread.map { it.id }, result.await().map { it.id })
    }

    @Test
    fun a_message_that_fails_early_is_not_shown_as_a_failure() = runTest {
        val slow = CompletableDeferred<Opened>()
        val partials = mutableListOf<ThreadDecryptProgress<Opened>>()

        val result = async {
            decrypt_thread_progressively(
                messages = thread,
                needs_refill = { !it.has_envelope },
                refill = { it },
                decrypt = { msg ->
                    when (msg.id) {
                        "m12" -> slow.await()
                        "m05" -> Opened(msg.id, readable = false)
                        else -> Opened(msg.id)
                    }
                },
                shows_early = { it.readable },
                on_partial = { partials.add(it) },
            )
        }
        advanceTimeBy(THREAD_PARTIAL_REPORT_MS)
        runCurrent()

        assertTrue(partials.all { progress -> progress.messages.none { it.id == "m05" } })
        assertEquals(2, partials.last().pending)

        slow.complete(Opened("m12"))
        val final = result.await()
        assertEquals(12, final.size)
        assertFalse(final.first { it.id == "m05" }.readable)
    }

    @Test
    fun a_message_that_never_decrypts_is_shown_as_pending_after_the_deadline() = runTest {
        val stuck = CompletableDeferred<Opened>()

        val result = async {
            decrypt_thread_progressively(
                messages = thread,
                needs_refill = { !it.has_envelope },
                refill = { it },
                decrypt = { msg -> if (msg.id == "m07") stuck.await() else Opened(msg.id) },
                decrypt_context = StandardTestDispatcher(testScheduler),
                shows_early = { it.readable },
                decrypt_deadline_ms = 12_000L,
                on_late = { msg -> Opened(msg.id, readable = false) },
            )
        }
        advanceTimeBy(12_001L)
        runCurrent()

        assertTrue(result.isCompleted)
        val final = result.await()
        assertEquals(thread.map { it.id }, final.map { it.id })
        assertFalse(final.first { it.id == "m07" }.readable)
        assertTrue(final.filter { it.id != "m07" }.all { it.readable })
    }

    @Test
    fun a_late_thread_message_waits_for_a_retry_instead_of_failing() {
        val late = late_thread_message(ThreadMessageItem(id = "m07", encrypted_envelope = "sealed", created_at = "2026-12-01T07:00:00Z"))

        assertTrue(late.is_body_pending)
        assertFalse(late.is_undecryptable)
        assertFalse(late.e2e_verified)
        assertEquals("", late.body_text)
        assertEquals("2026-12-01T07:00:00Z", late.timestamp)
    }

    @Test
    fun messages_arriving_one_after_another_do_not_redraw_the_thread_each_time() = runTest {
        val partials = mutableListOf<ThreadDecryptProgress<Opened>>()

        val result = decrypt_thread_progressively(
            messages = thread,
            needs_refill = { !it.has_envelope },
            refill = { it },
            decrypt = { msg ->
                delay(msg.id.drop(1).toInt() * 5L)
                Opened(msg.id)
            },
            shows_early = { it.readable },
            on_partial = { partials.add(it) },
        )

        assertEquals(thread.size, result.size)
        assertTrue(partials.isEmpty())
    }

    private fun row(id: String, timestamp: String, pending: Boolean = false) = ThreadMessageDecrypted(
        id = id,
        sender_name = "Sender",
        sender_email = "sender@example.com",
        to_label = "me",
        timestamp = timestamp,
        body_text = if (pending) "" else "Body $id",
        body_html = null,
        is_encrypted = true,
        is_read = true,
        raw_item = ThreadMessageItem(id = id),
        is_body_pending = pending,
    )

    @Test
    fun a_partial_thread_keeps_the_opened_row_and_counts_what_is_left() {
        val opened = row("m12", "2026-12-01T12:00:00Z", pending = true)
        val arrived = (2..11).map { row("m%02d".format(it), "2026-12-01T%02d:00:00Z".format(it)) }

        val partial = show_partial_thread(
            listOf(opened),
            ThreadDecryptProgress(arrived, pending = 2),
        )!!

        assertEquals(arrived.map { it.id } + "m12", partial.messages.map { it.id })
        assertEquals(1, partial.pending)
    }
}
