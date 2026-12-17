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

package org.astermail.android.imports

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExternalAccountRemovalTest {

    private class Recorder(statuses: List<Any> = emptyList()) {
        val events = mutableListOf<String>()
        private val pending = ArrayDeque(statuses)

        suspend fun run(delete_messages: Boolean, purge: suspend () -> Int): Int =
            external_account_removal.run(
                delete_messages = delete_messages,
                purge = { events += "purge"; purge() },
                purge_status = {
                    events += "status"
                    when (val next = pending.removeFirstOrNull() ?: "completed") {
                        is Throwable -> throw next
                        else -> next as String
                    }
                },
                delete_account = { events += "delete" },
                pause = { events += "pause" },
            )
    }

    @Test
    fun remove_without_messages_only_deletes_the_account() = runTest {
        val r = Recorder()
        val deleted = r.run(delete_messages = false) { error("purge must not run") }
        assertEquals(0, deleted)
        assertEquals(listOf("delete"), r.events)
    }

    @Test
    fun remove_with_messages_waits_for_the_purge_before_deleting() = runTest {
        val r = Recorder(listOf("purging", "purging", "completed"))
        val deleted = r.run(delete_messages = true) { 1200 }
        assertEquals(1200, deleted)
        assertEquals(
            listOf("purge", "status", "pause", "status", "pause", "status", "delete"),
            r.events,
        )
    }

    @Test
    fun an_idle_account_is_deleted_after_one_status_check() = runTest {
        val r = Recorder()
        r.run(delete_messages = true) { 0 }
        assertEquals(listOf("purge", "status", "delete"), r.events)
    }

    @Test
    fun a_retry_during_a_running_purge_waits_before_deleting() = runTest {
        val r = Recorder(listOf("purging", "purging", "completed"))
        val deleted = r.run(delete_messages = true) { 0 }
        assertEquals(0, deleted)
        assertEquals(
            listOf("purge", "status", "pause", "status", "pause", "status", "delete"),
            r.events,
        )
    }

    @Test
    fun failed_purge_keeps_the_account() = runTest {
        val r = Recorder()
        try {
            r.run(delete_messages = true) { throw IllegalStateException("server") }
            fail("expected purge failure")
        } catch (_: ExternalAccountPurgeFailed) {
        }
        assertTrue("delete" !in r.events)
    }

    @Test
    fun status_errors_stop_waiting_and_still_delete() = runTest {
        val boom = IllegalStateException("offline")
        val r = Recorder(List(external_account_removal.max_status_errors) { boom })
        r.run(delete_messages = true) { 5 }
        assertEquals(external_account_removal.max_status_errors, r.events.count { it == "status" })
        assertEquals("delete", r.events.last())
    }
}
