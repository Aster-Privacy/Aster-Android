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

import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListRevalidationTest {
    private fun row(n: Int) = InboxItem(
        id = "id_$n",
        thread_token = "thread_$n",
        thread_message_count = 1,
        sender_name = "Sender $n",
        sender_email = "s$n@example.com",
        subject = "Subject $n",
        preview = "Preview $n",
        timestamp = java.time.Instant.ofEpochSecond(1_770_000_000L - n * 60L).toString(),
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = mockk(relaxed = true),
    )

    private fun page_of(rows: List<InboxItem>, start: Int, size: Int): InboxPage {
        val slice = rows.drop(start).take(size)
        val more = start + size < rows.size
        return InboxPage(
            items = slice,
            has_more = more,
            next_cursor = if (more) (start + size).toString() else null,
            total = rows.size,
            raw_ids = slice.mapTo(HashSet()) { it.id },
        )
    }

    @Test
    fun `walk stops once the loaded rows are covered`() = runTest {
        val server = (0 until 400).map { row(it) }
        val shown = server.take(120)
        val requested = mutableListOf<String>()

        val result = collect_revalidation_pages(page_of(server, 0, 50), shown, ascending = false) { cursor ->
            requested.add(cursor)
            Result.success(page_of(server, cursor.toInt(), 100))
        }

        assertEquals(listOf("50"), requested)
        assertEquals(150, result.items.size)
        assertTrue(result.has_more)
        assertEquals("150", result.next_cursor)
        assertFalse(result.drop_unverified)
    }

    @Test
    fun `walk asks for nothing when the first page covers the loaded rows`() = runTest {
        val server = (0 until 400).map { row(it) }
        var calls = 0

        collect_revalidation_pages(page_of(server, 0, 50), server.take(50), ascending = false) { cursor ->
            calls++
            Result.success(page_of(server, cursor.toInt(), 100))
        }

        assertEquals(0, calls)
    }

    @Test
    fun `a failed deeper page keeps what was collected and keeps unchecked rows`() = runTest {
        val server = (0 until 400).map { row(it) }

        val result = collect_revalidation_pages(page_of(server, 0, 50), server.take(300), ascending = false) { cursor ->
            if (cursor == "50") {
                Result.success(page_of(server, 50, 100))
            } else {
                Result.failure(java.io.IOException("offline"))
            }
        }

        assertEquals(150, result.items.size)
        assertEquals("150", result.next_cursor)
        assertFalse(result.drop_unverified)
    }

    @Test
    fun `walk is bounded and marks the remaining rows as unchecked`() = runTest {
        val server = (0 until 3000).map { row(it) }
        var calls = 0

        val result = collect_revalidation_pages(page_of(server, 0, 50), server.take(2000), ascending = false) { cursor ->
            calls++
            Result.success(page_of(server, cursor.toInt(), 100))
        }

        assertEquals(REVALIDATION_MAX_EXTRA_PAGES, calls)
        assertTrue(result.drop_unverified)
        assertTrue(result.has_more)
    }

    @Test
    fun `a cursor that does not move ends the walk`() = runTest {
        val server = (0 until 400).map { row(it) }
        var calls = 0

        collect_revalidation_pages(page_of(server, 0, 50), server.take(300), ascending = false) { _ ->
            calls++
            Result.success(page_of(server, 0, 50))
        }

        assertEquals(1, calls)
    }
}
