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

import org.astermail.android.api.ApiError
import org.astermail.android.storage.search.BodyBackfillRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BodyBackfillMemoryTest {

    @Test
    fun out_of_memory_on_a_thread_fetch_stores_placeholders_so_the_next_launch_skips_it() {
        val rows = body_rows_after_fetch_failure(listOf("a", "b", "a"), OutOfMemoryError(), 42L)
        requireNotNull(rows)
        assertEquals(listOf("a", "b"), rows.map { it.message_id })
        assertTrue(rows.all { it.body.isEmpty() && it.indexed_at == 42L })
    }

    @Test
    fun network_failure_on_a_thread_fetch_is_left_for_a_retry() {
        assertNull(body_rows_after_fetch_failure(listOf("a"), IOException("reset"), 42L))
    }

    @Test
    fun missing_thread_on_a_fetch_stores_placeholders_so_it_is_not_fetched_again() {
        val rows = body_rows_after_fetch_failure(listOf("a", "b"), ApiError.NotFoundError, 42L)
        requireNotNull(rows)
        assertEquals(listOf("a", "b"), rows.map { it.message_id })
        assertTrue(rows.all { it.body.isEmpty() && it.indexed_at == 42L })
    }

    @Test
    fun server_or_network_errors_on_a_thread_fetch_are_left_for_a_retry() {
        assertNull(body_rows_after_fetch_failure(listOf("a"), ApiError.NetworkError, 42L))
        assertNull(body_rows_after_fetch_failure(listOf("a"), ApiError.ServerError(503), 42L))
    }

    @Test
    fun heap_guard_blocks_body_fetches_when_headroom_is_short() {
        val mb = 1024L * 1024L
        assertTrue(body_backfill_heap_allows(max_bytes = 512 * mb, used_bytes = 200 * mb))
        assertFalse(body_backfill_heap_allows(max_bytes = 512 * mb, used_bytes = 400 * mb))
    }

    @Test
    fun large_mailbox_with_null_thread_tokens_groups_without_failing() {
        val rows = (0 until 5575).map { i ->
            val token = when {
                i % 232 == 231 -> null
                i % 500 == 1 -> " "
                else -> "t${i / 3}"
            }
            BodyBackfillRow(id = "m$i", thread_token = token, timestamp = "2026-12-0${1 + i % 7}")
        }
        val started = System.nanoTime()
        val groups = body_backfill_groups(rows, failed_ids = setOf("m5"))
        val elapsed_ms = (System.nanoTime() - started) / 1_000_000
        val grouped = groups.values.flatten().toSet()
        val tokenless = rows.filter { it.thread_token.isNullOrBlank() }.map { it.id }
        assertEquals(24, rows.count { it.thread_token == null })
        assertTrue(tokenless.none { it in grouped })
        assertFalse("m5" in grouped)
        assertEquals(rows.size - tokenless.size - 1, grouped.size)
        assertTrue(elapsed_ms < 500)
    }
}
